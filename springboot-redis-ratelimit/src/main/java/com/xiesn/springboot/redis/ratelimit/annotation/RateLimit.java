package com.xiesn.springboot.redis.ratelimit.annotation;

import com.xiesn.springboot.redis.ratelimit.support.RateLimitHeaders;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.concurrent.TimeUnit;

/**
 * 标记需要限流的接口。方法上的注解覆盖类上的注解。
 * <p>{@code limit} 在窗口算法里是窗口内允许的次数，在令牌桶里是桶容量。
 * 令牌按 {@code limit / window} 匀速补充。</p>
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimit {

    /**
     * 算法。
     *
     * @return 算法
     */
    RateLimitAlgorithm algorithm() default RateLimitAlgorithm.FIXED_WINDOW;

    /**
     * 窗口内允许的次数，或令牌桶容量。
     *
     * @return 正整数
     */
    int limit() default 5;

    /**
     * 窗口长度。令牌桶用它计算补充速度。
     *
     * @return 正数
     */
    long window() default 1;

    /**
     * 窗口单位。
     *
     * @return 时间单位
     */
    TimeUnit unit() default TimeUnit.SECONDS;

    /**
     * 按 IP 还是按请求头分桶。
     *
     * @return 维度
     */
    RateLimitDimension dimension() default RateLimitDimension.IP;

    /**
     * {@link RateLimitDimension#HEADER} 时读取的头名称。
     *
     * @return 头名称
     */
    String header() default RateLimitHeaders.USER;
}
