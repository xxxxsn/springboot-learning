package com.xiesn.springboot.redis.ratelimit.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * 启动时读入三段 Lua。脚本返回字符串，避免 {@code StringRedisTemplate} 用字符串序列化去解数字。
 */
@Component
public class RateLimitScripts {

    private final RedisScript<String> fixedWindow;
    private final RedisScript<String> slidingWindow;
    private final RedisScript<String> tokenBucket;

    /**
     * 从 classpath 加载脚本。
     */
    public RateLimitScripts() {
        this.fixedWindow = load("lua/fixed-window.lua");
        this.slidingWindow = load("lua/sliding-window.lua");
        this.tokenBucket = load("lua/token-bucket.lua");
    }

    /**
     * 固定窗口脚本。
     *
     * @return 脚本
     */
    public RedisScript<String> fixedWindow() {
        return fixedWindow;
    }

    /**
     * 滑动窗口脚本。
     *
     * @return 脚本
     */
    public RedisScript<String> slidingWindow() {
        return slidingWindow;
    }

    /**
     * 令牌桶脚本。
     *
     * @return 脚本
     */
    public RedisScript<String> tokenBucket() {
        return tokenBucket;
    }

    /**
     * 读取脚本正文。
     *
     * @param path classpath 相对路径
     * @return 可执行脚本
     */
    private static RedisScript<String> load(String path) {
        ClassPathResource resource = new ClassPathResource(path);
        try (InputStream in = resource.getInputStream()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return RedisScript.of(text, String.class);
        } catch (IOException ex) {
            throw new UncheckedIOException("读取限流脚本失败: " + path, ex);
        }
    }
}
