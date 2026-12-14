package com.xiesn.springboot.redis.ratelimit;

import com.xiesn.springboot.redis.ratelimit.config.RateLimitProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * Redis 窗口与令牌桶限流演示启动类。
 * <p>三种算法都用 Lua 一次提交，保证同一把 key 上的判断和扣减是原子的。</p>
 */
@SpringBootApplication
@EnableConfigurationProperties(RateLimitProperties.class)
public class RedisRateLimitApplication {

    /**
     * 应用入口。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(RedisRateLimitApplication.class, args);
    }
}
