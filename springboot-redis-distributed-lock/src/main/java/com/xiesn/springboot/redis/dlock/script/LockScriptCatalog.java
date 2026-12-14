package com.xiesn.springboot.redis.dlock.script;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * 三份锁脚本。结果类型用 {@link Long}，因为脚本返回的是整数回复。
 * 执行走 {@code StringRedisTemplate.execute(RedisScript)}：Spring 在 SHA 不在服务端时会自己改走 EVAL。
 * 这条回退在 #95 里拆开看过，锁这边不再复制一份，避免两套 NOSCRIPT 处理各改各的。
 */
@Component
public class LockScriptCatalog {

    private final RedisScript<Long> acquire;
    private final RedisScript<Long> unlock;
    private final RedisScript<Long> renew;

    /**
     * 启动时读入脚本。文件缺失就让创建 Bean 失败，而不是等到第一次加锁。
     */
    public LockScriptCatalog() {
        this.acquire = load("lua/acquire.lua");
        this.unlock = load("lua/unlock.lua");
        this.renew = load("lua/renew.lua");
    }

    /**
     * @return 获取脚本
     */
    public RedisScript<Long> acquire() {
        return acquire;
    }

    /**
     * @return 释放脚本
     */
    public RedisScript<Long> unlock() {
        return unlock;
    }

    /**
     * @return 续期脚本
     */
    public RedisScript<Long> renew() {
        return renew;
    }

    /**
     * @param path classpath 路径
     * @return 脚本
     */
    private static RedisScript<Long> load(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            DefaultRedisScript<Long> script = new DefaultRedisScript<>();
            script.setScriptText(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            script.setResultType(Long.class);
            return script;
        } catch (IOException ex) {
            throw new UncheckedIOException("读取锁脚本失败: " + path, ex);
        }
    }
}
