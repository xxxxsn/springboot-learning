package com.xiesn.springboot.redis.lua.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.redis.lua.domain.CasChange;
import com.xiesn.springboot.redis.lua.domain.ConcurrentStockReport;
import com.xiesn.springboot.redis.lua.domain.ScriptOutcome;
import com.xiesn.springboot.redis.lua.domain.StockChange;
import com.xiesn.springboot.redis.lua.domain.TransferChange;
import com.xiesn.springboot.redis.lua.domain.TransferReport;
import com.xiesn.springboot.redis.lua.error.LuaErrorCode;
import com.xiesn.springboot.redis.lua.script.LuaScriptExecutor;
import com.xiesn.springboot.redis.lua.service.ConcurrentLuaService;
import com.xiesn.springboot.redis.lua.service.LuaOperationService;
import com.xiesn.springboot.redis.lua.support.LuaKeys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lua 演示接口。单次业务失败时 code 非 0，data 仍带当前值。并发报告的 code 为 0，成败看计数字段。
 */
@RestController
@RequestMapping("/api/redis-lua")
public class RedisLuaController {

    private final LuaOperationService operations;
    private final ConcurrentLuaService concurrent;
    private final LuaScriptExecutor executor;
    private final LuaKeys keys;
    private final int port;

    /**
     * @param operations 单次脚本
     * @param concurrent 并发对照
     * @param executor   回退计数和 SCRIPT FLUSH
     * @param keys       前缀展示
     * @param port       端口
     */
    public RedisLuaController(LuaOperationService operations, ConcurrentLuaService concurrent,
                              LuaScriptExecutor executor, LuaKeys keys, @Value("${server.port}") int port) {
        this.operations = operations;
        this.concurrent = concurrent;
        this.executor = executor;
        this.keys = keys;
        this.port = port;
    }

    /**
     * 总览。
     *
     * @return 端口、前缀、回退次数
     */
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("module", "springboot-redis-lua");
        body.put("port", port);
        body.put("keyPrefix", keys.prefix());
        body.put("fallbackCount", executor.fallbackCount());
        body.put("scripts", java.util.List.of("stock-deduct", "compare-and-set", "transfer"));
        body.put("logPrefix", "[redis-lua]");
        body.put("redis", "默认 127.0.0.1:6379，需要本机 redis-server。测试会另起一个临时实例");
        return R.ok(body);
    }

    /**
     * 读取库存。
     *
     * @param sku 商品
     * @return 库存，不存在时 data 为 null 且 code 为 9502
     */
    @GetMapping("/stocks/{sku}")
    public R<Integer> stock(@PathVariable String sku) {
        Integer value = operations.stock(sku);
        if (value == null) {
            return new R<>(LuaErrorCode.MISSING.getCode(), LuaErrorCode.MISSING.getMessage(), null);
        }
        return R.ok(value);
    }

    /**
     * 设置库存。
     *
     * @param sku   商品
     * @param stock 非负库存
     * @return 写入后的值
     */
    @PostMapping("/stocks/{sku}")
    public R<Integer> setStock(@PathVariable String sku, @RequestParam int stock) {
        operations.setStock(sku, stock);
        return R.ok(operations.stock(sku));
    }

    /**
     * 单次扣减。atomic 默认 true。
     *
     * @param sku     商品
     * @param request qty 与是否走 Lua
     * @return 扣减结果
     */
    @PostMapping("/stocks/{sku}/deduct")
    public R<StockChange> deduct(@PathVariable String sku, @RequestBody DeductRequest request) {
        int qty = request.qty() == null ? 1 : request.qty();
        boolean atomic = request.atomic() == null || request.atomic();
        StockChange change = atomic ? operations.atomicDeduct(sku, qty) : operations.unsafeDeduct(sku, qty, null);
        return respond(change);
    }

    /**
     * 并发扣减。会先把库存重置为 initialStock。
     *
     * @param sku     商品
     * @param request 线程数和是否原子
     * @return 报告
     */
    @PostMapping("/stocks/{sku}/concurrent")
    public R<ConcurrentStockReport> concurrent(@PathVariable String sku, @RequestBody ConcurrentRequest request) {
        int threads = request.threads() == null ? 8 : request.threads();
        int initial = request.initialStock() == null ? 8 : request.initialStock();
        boolean atomic = request.atomic() == null || request.atomic();
        return R.ok(concurrent.deduct(sku, threads, initial, atomic));
    }

    /**
     * 准备一个 CAS key。
     *
     * @param name    名字
     * @param request 当前值
     * @return 写入后的值
     */
    @PostMapping("/cas/{name}")
    public R<String> setCas(@PathVariable String name, @RequestBody ValueRequest request) {
        operations.setCas(name, request.value());
        return R.ok(operations.casValue(name));
    }

    /**
     * 比较并设置。
     *
     * @param name    名字
     * @param request 期望值与新值
     * @return 结果
     */
    @PostMapping("/cas/{name}/swap")
    public R<CasChange> swap(@PathVariable String name, @RequestBody CasRequest request) {
        CasChange change = operations.compareAndSet(name, request.expected(), request.updated());
        if (change.success()) {
            return R.ok(change);
        }
        LuaErrorCode code = change.outcome() == ScriptOutcome.MISSING ? LuaErrorCode.MISSING : LuaErrorCode.CAS_CONFLICT;
        return new R<>(code.getCode(), change.reason(), change);
    }

    /**
     * 设置账户余额。
     *
     * @param account 账户
     * @param balance 余额
     * @return 写入后的余额
     */
    @PostMapping("/accounts/{account}")
    public R<Integer> setBalance(@PathVariable String account, @RequestParam int balance) {
        operations.setBalance(account, balance);
        return R.ok(operations.balance(account));
    }

    /**
     * 转账。
     *
     * @param request from、to、amount
     * @return 结果
     */
    @PostMapping("/transfer")
    public R<TransferChange> transfer(@RequestBody TransferRequest request) {
        int amount = request.amount() == null ? 1 : request.amount();
        TransferChange change = operations.transfer(request.from(), request.to(), amount);
        if (change.success()) {
            return R.ok(change);
        }
        LuaErrorCode code = switch (change.outcome()) {
            case MISSING, DEST_MISSING -> LuaErrorCode.MISSING;
            case BAD_VALUE -> LuaErrorCode.BAD_VALUE;
            default -> LuaErrorCode.INSUFFICIENT;
        };
        return new R<>(code.getCode(), change.reason(), change);
    }

    /**
     * 并发转账。会先写两个账户的初始余额。
     *
     * @param request 账户和线程数
     * @return 报告，关注 sumConserved
     */
    @PostMapping("/transfer/concurrent")
    public R<TransferReport> concurrentTransfer(@RequestBody ConcurrentTransferRequest request) {
        int threads = request.threads() == null ? 12 : request.threads();
        int amount = request.amount() == null ? 1 : request.amount();
        int fromBalance = request.fromBalance() == null ? 10 : request.fromBalance();
        int toBalance = request.toBalance() == null ? 0 : request.toBalance();
        return R.ok(concurrent.transfer(request.from(), request.to(), threads, fromBalance, toBalance, amount));
    }

    /**
     * 清掉这台 Redis 的脚本缓存，用来观察下一次扣减走 EVAL。会影响该实例上的全部脚本，不只是本模块。
     *
     * @return 当前回退次数。这一下本身还不增加次数，下一次 EVALSHA 失败才会加
     */
    @PostMapping("/scripts/flush")
    public R<Map<String, Object>> flush() {
        executor.flushServerScripts();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("flushed", true);
        body.put("fallbackCount", executor.fallbackCount());
        body.put("hint", "本地 SHA 还在。下一次扣减会先 EVALSHA，收到 NOSCRIPT 后再 EVAL");
        return R.ok(body);
    }

    /**
     * @param change 扣减结果
     * @return 成功 code=0，否则带业务码和 data
     */
    private static R<StockChange> respond(StockChange change) {
        if (change.success()) {
            return R.ok(change);
        }
        LuaErrorCode code = switch (change.outcome()) {
            case MISSING -> LuaErrorCode.MISSING;
            case BAD_VALUE -> LuaErrorCode.BAD_VALUE;
            default -> LuaErrorCode.INSUFFICIENT;
        };
        return new R<>(code.getCode(), change.reason(), change);
    }

    /**
     * @param qty    数量，缺省 1
     * @param atomic 缺省 true。false 走 GET 再 SET
     */
    public record DeductRequest(Integer qty, Boolean atomic) {
    }

    /**
     * @param threads      线程数
     * @param initialStock 初始库存
     * @param atomic       是否 Lua
     */
    public record ConcurrentRequest(Integer threads, Integer initialStock, Boolean atomic) {
    }

    /**
     * @param value 要写入的原文
     */
    public record ValueRequest(String value) {
    }

    /**
     * @param expected 期望旧值
     * @param updated  新值
     */
    public record CasRequest(String expected, String updated) {
    }

    /**
     * @param from   转出
     * @param to     转入
     * @param amount 金额
     */
    public record TransferRequest(String from, String to, Integer amount) {
    }

    /**
     * @param from        转出
     * @param to          转入
     * @param threads     线程数
     * @param fromBalance 转出初始余额
     * @param toBalance   转入初始余额
     * @param amount      每笔金额
     */
    public record ConcurrentTransferRequest(String from, String to, Integer threads, Integer fromBalance,
                                            Integer toBalance, Integer amount) {
    }
}
