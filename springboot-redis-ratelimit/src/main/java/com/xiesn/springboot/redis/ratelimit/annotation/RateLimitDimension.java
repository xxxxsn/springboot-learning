package com.xiesn.springboot.redis.ratelimit.annotation;

/**
 * 限流维度。同一接口按不同身份各算各的额度。
 */
public enum RateLimitDimension {

    /** 使用 {@code request.getRemoteAddr()}，不信任可伪造的转发头 */
    IP,

    /** 使用指定请求头，演示里用 {@code X-User-Id} 区分调用方 */
    HEADER
}
