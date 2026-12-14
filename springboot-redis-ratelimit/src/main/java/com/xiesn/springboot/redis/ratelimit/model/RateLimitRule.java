package com.xiesn.springboot.redis.ratelimit.model;

import com.xiesn.springboot.redis.ratelimit.annotation.RateLimit;
import com.xiesn.springboot.redis.ratelimit.annotation.RateLimitAlgorithm;
import com.xiesn.springboot.redis.ratelimit.annotation.RateLimitDimension;

import java.util.concurrent.TimeUnit;

/**
 * 从注解抄出来的运行时规则，方便拦截器之外直接调用限流服务。
 *
 * @param algorithm 算法
 * @param limit     次数或桶容量
 * @param window    窗口长度
 * @param unit      窗口单位
 * @param dimension 分桶维度
 * @param header    按头分桶时的头名称
 */
public record RateLimitRule(
        RateLimitAlgorithm algorithm,
        int limit,
        long window,
        TimeUnit unit,
        RateLimitDimension dimension,
        String header) {

    /**
     * 把注解转成规则。
     *
     * @param annotation 方法或类上的注解
     * @return 规则
     */
    public static RateLimitRule from(RateLimit annotation) {
        return new RateLimitRule(
                annotation.algorithm(),
                annotation.limit(),
                annotation.window(),
                annotation.unit(),
                annotation.dimension(),
                annotation.header());
    }

    /**
     * 窗口长度换成毫秒。不足 1 毫秒视为注解写错。
     *
     * @return 毫秒
     */
    public long windowMillis() {
        long millis = unit.toMillis(window);
        if (limit <= 0 || millis <= 0) {
            throw new IllegalArgumentException("limit 与 window 必须为正，且窗口至少 1 毫秒");
        }
        return millis;
    }
}
