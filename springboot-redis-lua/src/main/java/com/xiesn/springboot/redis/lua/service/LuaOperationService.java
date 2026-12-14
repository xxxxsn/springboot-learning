package com.xiesn.springboot.redis.lua.service;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.redis.lua.domain.CasChange;
import com.xiesn.springboot.redis.lua.domain.ScriptCall;
import com.xiesn.springboot.redis.lua.domain.ScriptOutcome;
import com.xiesn.springboot.redis.lua.domain.StockChange;
import com.xiesn.springboot.redis.lua.domain.TransferChange;
import com.xiesn.springboot.redis.lua.error.LuaErrorCode;
import com.xiesn.springboot.redis.lua.script.LuaScriptCatalog;
import com.xiesn.springboot.redis.lua.script.LuaScriptExecutor;
import com.xiesn.springboot.redis.lua.support.LuaKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 三段脚本和一条故意不原子的扣减。读整数失败时抛业务异常，不把 Redis 里的脏值当成 0 继续扣。
 */
@Service
public class LuaOperationService {

    private static final Logger log = LoggerFactory.getLogger(LuaOperationService.class);

    private final StringRedisTemplate redis;
    private final LuaScriptCatalog scripts;
    private final LuaScriptExecutor executor;
    private final LuaKeys keys;

    /**
     * @param redis     读写普通字符串，和脚本看到的是同一种序列化
     * @param scripts   脚本目录
     * @param executor  EVALSHA / EVAL
     * @param keys      key 拼装
     */
    public LuaOperationService(StringRedisTemplate redis, LuaScriptCatalog scripts, LuaScriptExecutor executor,
                               LuaKeys keys) {
        this.redis = redis;
        this.scripts = scripts;
        this.executor = executor;
        this.keys = keys;
    }

    /**
     * 写入库存。覆盖旧值，给并发演示一个干净起点。
     *
     * @param sku   商品
     * @param stock 非负整数
     */
    public void setStock(String sku, int stock) {
        requireNonNegative(stock);
        redis.opsForValue().set(keys.stock(sku), Integer.toString(stock));
        log.info("[redis-lua] 设置库存 sku={} stock={}", sku, stock);
    }

    /**
     * @param sku 商品
     * @return 库存；key 不存在时为 null
     */
    public Integer stock(String sku) {
        return readInt(keys.stock(sku));
    }

    /**
     * 写入账户余额。
     *
     * @param account 账户
     * @param balance 非负整数
     */
    public void setBalance(String account, int balance) {
        requireNonNegative(balance);
        redis.opsForValue().set(keys.account(account), Integer.toString(balance));
    }

    /**
     * @param account 账户
     * @return 余额；不存在时为 null
     */
    public Integer balance(String account) {
        return readInt(keys.account(account));
    }

    /**
     * 写入 CAS 的当前值。
     *
     * @param name  名字
     * @param value 当前值，按原文保存
     */
    public void setCas(String name, String value) {
        if (value == null) {
            throw new BusinessException(LuaErrorCode.BAD_REQUEST, "value 不能为空");
        }
        redis.opsForValue().set(keys.cas(name), value);
    }

    /**
     * @param name 名字
     * @return 当前值
     */
    public String casValue(String name) {
        return redis.opsForValue().get(keys.cas(name));
    }

    /**
     * Lua 扣库存。
     *
     * @param sku 商品
     * @param qty 正整数
     * @return 扣减结果
     */
    public StockChange atomicDeduct(String sku, int qty) {
        requirePositive(qty);
        ScriptCall call = executor.execute(scripts.stockDeduct(), List.of(keys.stock(sku)), Integer.toString(qty));
        ScriptOutcome outcome = stockOutcome(call.value());
        Integer after = stock(sku);
        log.info("[redis-lua] 原子扣减 sku={} qty={} code={} via={} stock={}", sku, qty, call.value(), call.execution(),
                after);
        return new StockChange(outcome == ScriptOutcome.SUCCESS, true, outcome, sku, qty, after, call.execution(),
                call.fellBackToEval(), stockReason(outcome));
    }

    /**
     * 先 GET 再把算好的绝对值 SET 回去。中间的钩子用来把并发线程对齐，否则本机上经常快到看不出覆盖。
     * 没有事务、也没有脚本，后写入的值会盖掉先写入的扣减。
     *
     * @param sku      商品
     * @param qty      正整数
     * @param afterRead 读完之后、写之前
     * @return 这一次自己以为的结果
     */
    public StockChange unsafeDeduct(String sku, int qty, Runnable afterRead) {
        requirePositive(qty);
        String key = keys.stock(sku);
        Integer current = readInt(key);
        if (current == null) {
            return new StockChange(false, false, ScriptOutcome.MISSING, sku, qty, null, "GET-SET", false,
                    "key 不存在，非原子路径也不会把空值当成 0");
        }
        if (afterRead != null) {
            afterRead.run();
        }
        if (current < qty) {
            return new StockChange(false, false, ScriptOutcome.REJECTED, sku, qty, current, "GET-SET", false,
                    "读到的库存不够。这个判断挡不住别人用同一旧值覆盖");
        }
        int written = current - qty;
        redis.opsForValue().set(key, Integer.toString(written));
        log.info("[redis-lua] 非原子扣减 sku={} read={} write={}", sku, current, written);
        return new StockChange(true, false, ScriptOutcome.SUCCESS, sku, qty, written, "GET-SET", false,
                "按读到的旧值写回。并发时后写覆盖先写");
    }

    /**
     * 比较并设置。
     *
     * @param name     演示名
     * @param expected 期望旧值
     * @param updated  新值
     * @return 结果
     */
    public CasChange compareAndSet(String name, String expected, String updated) {
        if (expected == null || updated == null) {
            throw new BusinessException(LuaErrorCode.BAD_REQUEST, "expected 和 updated 不能为空");
        }
        String key = keys.cas(name);
        ScriptCall call = executor.execute(scripts.compareAndSet(), List.of(key), expected, updated);
        ScriptOutcome outcome = casOutcome(call.value());
        String current = redis.opsForValue().get(key);
        log.info("[redis-lua] CAS name={} code={} via={} current={}", name, call.value(), call.execution(), current);
        return new CasChange(outcome == ScriptOutcome.SUCCESS, outcome, key, expected, updated, current,
                call.execution(), call.fellBackToEval(), casReason(outcome));
    }

    /**
     * 两个账户在一个脚本里增减。调用方要保证两个 key 使用同一个哈希标签，本模块的前缀已经带上 {@code {demo}}。
     *
     * @param from   转出
     * @param to     转入
     * @param amount 正整数
     * @return 结果
     */
    public TransferChange transfer(String from, String to, int amount) {
        requirePositive(amount);
        if (from.equals(to)) {
            throw new BusinessException(LuaErrorCode.BAD_REQUEST, "转出和转入不能是同一个账户");
        }
        ScriptCall call = executor.execute(scripts.transfer(), List.of(keys.account(from), keys.account(to)),
                Integer.toString(amount));
        ScriptOutcome outcome = transferOutcome(call.value());
        log.info("[redis-lua] 转账 {} -> {} amount={} code={} via={}", from, to, amount, call.value(), call.execution());
        return new TransferChange(outcome == ScriptOutcome.SUCCESS, outcome, from, to, amount, balance(from),
                balance(to), call.execution(), call.fellBackToEval(), transferReason(outcome));
    }

    /**
     * 只删除本模块前缀下的 key。用 SCAN，避免在演示里把 KEYS 当成可以随便对生产调用的命令。
     */
    public void deleteOwnedKeys() {
        ScanOptions options = ScanOptions.scanOptions().match(keys.prefix() + "*").count(200).build();
        List<String> found = new ArrayList<>();
        try (Cursor<String> cursor = redis.scan(options)) {
            cursor.forEachRemaining(found::add);
        }
        if (!found.isEmpty()) {
            redis.delete(found);
        }
    }

    /**
     * @param key Redis key
     * @return 整数值；不存在时为 null
     */
    private Integer readInt(String key) {
        String raw = redis.opsForValue().get(key);
        if (raw == null) {
            return null;
        }
        try {
            return Integer.valueOf(raw);
        } catch (NumberFormatException ex) {
            throw new BusinessException(LuaErrorCode.BAD_VALUE, "当前值不是整数");
        }
    }

    /**
     * @param stock 库存或余额
     */
    private static void requireNonNegative(int stock) {
        if (stock < 0) {
            throw new BusinessException(LuaErrorCode.BAD_REQUEST, "数值不能为负");
        }
    }

    /**
     * @param qty 扣减或转账金额
     */
    static void requirePositive(int qty) {
        if (qty <= 0) {
            throw new BusinessException(LuaErrorCode.BAD_REQUEST, "数量必须大于 0");
        }
    }

    /**
     * @param code 扣库存脚本的返回值
     * @return 结局
     */
    private static ScriptOutcome stockOutcome(long code) {
        return switch ((int) code) {
            case 1 -> ScriptOutcome.SUCCESS;
            case 0 -> ScriptOutcome.MISSING;
            case -1 -> ScriptOutcome.REJECTED;
            case -2 -> ScriptOutcome.BAD_VALUE;
            default -> throw new BusinessException(LuaErrorCode.REDIS_UNAVAILABLE, "扣库存脚本返回了未约定的值: " + code);
        };
    }

    /**
     * @param code CAS 脚本返回值
     * @return 结局。-1 是旧值不匹配，不是余额不足，但都归到 REJECTED，文案再分开
     */
    private static ScriptOutcome casOutcome(long code) {
        return switch ((int) code) {
            case 1 -> ScriptOutcome.SUCCESS;
            case 0 -> ScriptOutcome.MISSING;
            case -1 -> ScriptOutcome.REJECTED;
            default -> throw new BusinessException(LuaErrorCode.REDIS_UNAVAILABLE, "CAS 脚本返回了未约定的值: " + code);
        };
    }

    /**
     * @param code 转账脚本返回值
     * @return 结局
     */
    private static ScriptOutcome transferOutcome(long code) {
        return switch ((int) code) {
            case 1 -> ScriptOutcome.SUCCESS;
            case 0 -> ScriptOutcome.MISSING;
            case -1 -> ScriptOutcome.REJECTED;
            case -2 -> ScriptOutcome.BAD_VALUE;
            case -3 -> ScriptOutcome.DEST_MISSING;
            default -> throw new BusinessException(LuaErrorCode.REDIS_UNAVAILABLE, "转账脚本返回了未约定的值: " + code);
        };
    }

    private static String stockReason(ScriptOutcome outcome) {
        return switch (outcome) {
            case SUCCESS -> "判断和 DECRBY 在同一个脚本里完成";
            case MISSING -> "库存 key 不存在，没有按 0 处理";
            case REJECTED -> "脚本看到的库存不够，本次没有扣";
            case BAD_VALUE -> "数量或当前值不是整数";
            case DEST_MISSING -> "扣库存脚本不会返回这个结局";
        };
    }

    private static String casReason(ScriptOutcome outcome) {
        return switch (outcome) {
            case SUCCESS -> "当前值仍等于期望值，已写入新值";
            case MISSING -> "key 不存在。CAS 不会在缺失时创建，避免把空 key 当成空字符串比成功";
            case REJECTED -> "当前值已经变了，本次不写，避免覆盖别人的更新";
            case BAD_VALUE, DEST_MISSING -> "CAS 脚本不会返回这个结局";
        };
    }

    private static String transferReason(ScriptOutcome outcome) {
        return switch (outcome) {
            case SUCCESS -> "扣款和入账在同一个脚本里，外面看不到只扣不加的中间态";
            case MISSING -> "转出账户不存在";
            case REJECTED -> "转出余额不足，两边都没有改";
            case BAD_VALUE -> "金额或余额不是整数";
            case DEST_MISSING -> "转入账户不存在。不使用 INCRBY 自动创建，避免转错账号还显示成功";
        };
    }
}
