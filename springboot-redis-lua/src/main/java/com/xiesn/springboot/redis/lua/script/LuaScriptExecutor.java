package com.xiesn.springboot.redis.lua.script;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.redis.lua.domain.ScriptCall;
import com.xiesn.springboot.redis.lua.error.LuaErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 用 EVALSHA 跑脚本，SHA 失效时退回 EVAL 并重新 SCRIPT LOAD。
 * <p>不走 {@code StringRedisTemplate.execute(RedisScript)} 的原因：那个入口会自己消化 NOSCRIPT，
 * 调用方看不出「缓存没了」和「第一次就是 EVAL」的差别。这里把回退留在日志和返回值里。</p>
 */
@Component
public class LuaScriptExecutor {

    private static final Logger log = LoggerFactory.getLogger(LuaScriptExecutor.class);

    private final StringRedisTemplate redis;
    private final Map<String, String> shaByScript = new ConcurrentHashMap<>();
    private final AtomicInteger fallbackCount = new AtomicInteger();

    /**
     * @param redis 字符串模板。参数按字符串送进 ARGV，避免 JDK 序列化把数字写成字节流，脚本里 tonumber 失败
     */
    public LuaScriptExecutor(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * 把脚本装进 Redis，并记下服务端返回的 SHA。以服务端的为准，不自己算一份再对，避免编码差一个字节就永远 NOSCRIPT。
     *
     * @param script 脚本
     * @return 服务端 SHA
     */
    public String load(RedisScript<?> script) {
        String sha = scriptLoad(script.getScriptAsString());
        shaByScript.put(script.getScriptAsString(), sha);
        log.info("[redis-lua] SCRIPT LOAD sha={}", sha);
        return sha;
    }

    /**
     * 先 EVALSHA。本地还没有 SHA 时先 LOAD，再 SHA，这样正常路径不会每次都把整段脚本传上去。
     *
     * @param script 脚本
     * @param keys   KEYS。不允许空：脚本用到的 key 必须出现在这里，Cluster 才能在执行前算槽
     * @param args   ARGV，全部是字符串
     * @return 整数结果以及这次走的是哪条命令
     */
    public ScriptCall execute(RedisScript<Long> script, List<String> keys, String... args) {
        if (keys == null || keys.isEmpty()) {
            throw new BusinessException(LuaErrorCode.BAD_REQUEST, "脚本的 key 必须通过 KEYS 传入");
        }
        String body = script.getScriptAsString();
        String sha = shaByScript.computeIfAbsent(body, this::scriptLoad);
        byte[][] keysAndArgs = encode(keys, args);
        try {
            long value = evalSha(sha, keys.size(), keysAndArgs);
            return new ScriptCall(value, "EVALSHA", false);
        } catch (RuntimeException ex) {
            if (!isNoScript(ex)) {
                throw unavailable(ex);
            }
            // 本地 SHA 先留着也没用了：服务端缓存被清掉或 Redis 重启过。下一次仍然会 NOSCRIPT，所以删掉重载。
            shaByScript.remove(body, sha);
            fallbackCount.incrementAndGet();
            log.warn("[redis-lua] EVALSHA 返回 NOSCRIPT，改用 EVAL 并重新加载。sha={}", sha);
            long value = eval(body, keys.size(), keysAndArgs);
            load(script);
            return new ScriptCall(value, "EVAL", true);
        }
    }

    /**
     * 清掉这台 Redis 上的全部脚本缓存，但故意不删本地 SHA。
     * 下一次执行还会拿着旧 SHA 去 EVALSHA，才能看到 NOSCRIPT 和回退。
     * 如果这里把本地映射一起清了，下次会静默 LOAD，失败路径就被藏起来了。
     * <p>SCRIPT FLUSH 影响的是整个实例，不只是本模块的脚本。只在教学用的 Redis 上调用。</p>
     */
    public void flushServerScripts() {
        redis.execute((RedisCallback<Void>) connection -> {
            connection.scriptingCommands().scriptFlush();
            return null;
        });
        log.warn("[redis-lua] 已 SCRIPT FLUSH。本地 SHA 仍保留，下一次调用会走 NOSCRIPT 回退");
    }

    /**
     * @return 进程启动以来发生过的回退次数
     */
    public int fallbackCount() {
        return fallbackCount.get();
    }

    /**
     * @param body 脚本全文
     * @return 服务端 SHA
     */
    private String scriptLoad(String body) {
        try {
            String sha = redis.execute((RedisCallback<String>) connection ->
                    connection.scriptingCommands().scriptLoad(body.getBytes(StandardCharsets.UTF_8)));
            if (sha == null || sha.isBlank()) {
                throw new BusinessException(LuaErrorCode.REDIS_UNAVAILABLE, "SCRIPT LOAD 没有返回 SHA");
            }
            return sha;
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw unavailable(ex);
        }
    }

    /**
     * @param sha        服务端 SHA
     * @param keyCount   KEYS 个数
     * @param keysAndArgs KEYS 在前，ARGV 在后
     * @return 脚本整数
     */
    private long evalSha(String sha, int keyCount, byte[][] keysAndArgs) {
        Object raw = redis.execute((RedisCallback<Object>) connection ->
                connection.scriptingCommands().evalSha(sha, ReturnType.INTEGER, keyCount, keysAndArgs));
        return asLong(raw);
    }

    /**
     * EVAL 会在服务端执行脚本，但不会替我们更新已经作废的本地 SHA 映射，所以调用方还要再 LOAD 一次。
     *
     * @param body        脚本全文
     * @param keyCount    KEYS 个数
     * @param keysAndArgs KEYS 在前，ARGV 在后
     * @return 脚本整数
     */
    private long eval(String body, int keyCount, byte[][] keysAndArgs) {
        try {
            Object raw = redis.execute((RedisCallback<Object>) connection ->
                    connection.scriptingCommands().eval(body.getBytes(StandardCharsets.UTF_8), ReturnType.INTEGER,
                            keyCount, keysAndArgs));
            return asLong(raw);
        } catch (RuntimeException ex) {
            throw unavailable(ex);
        }
    }

    /**
     * 按字符串序列化。和 {@link StringRedisTemplate} 的 key/value 序列化器一致，GET/SET 才能读到脚本写下的同一个值。
     *
     * @param keys key 列表
     * @param args 参数
     * @return Redis 协议里的字节
     */
    private byte[][] encode(List<String> keys, String... args) {
        RedisSerializer<String> serializer = redis.getStringSerializer();
        byte[][] encoded = new byte[keys.size() + args.length][];
        for (int i = 0; i < keys.size(); i++) {
            encoded[i] = serializer.serialize(keys.get(i));
        }
        for (int i = 0; i < args.length; i++) {
            encoded[keys.size() + i] = serializer.serialize(args[i]);
        }
        return encoded;
    }

    /**
     * 整数回复在不同驱动里可能是 Integer 或 Long。业务只需要数值，不把这个差别漏到外面。
     *
     * @param raw 驱动返回值
     * @return long
     */
    private static long asLong(Object raw) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        throw new BusinessException(LuaErrorCode.REDIS_UNAVAILABLE,
                "脚本应返回整数，实际是 " + (raw == null ? "null" : raw.getClass().getName()));
    }

    /**
     * NOSCRIPT 可能包在 {@link RedisSystemException} 里，文案在 cause 上。只认这个词，避免把普通的脚本报错也当成缓存失效。
     *
     * @param error 执行异常
     * @return 是 SHA 不存在
     */
    static boolean isNoScript(Throwable error) {
        Throwable current = error;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.toUpperCase().contains("NOSCRIPT")) {
                return true;
            }
            Throwable next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
        }
        return false;
    }

    /**
     * 执行失败就拒绝业务。把异常吞掉再返回成功，调用方会以为库存已经扣过。
     *
     * @param error 驱动异常
     * @return 业务异常
     */
    private static BusinessException unavailable(RuntimeException error) {
        if (error instanceof BusinessException business) {
            return business;
        }
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return new BusinessException(LuaErrorCode.REDIS_UNAVAILABLE, "执行 Lua 失败: " + root.getMessage());
    }

}
