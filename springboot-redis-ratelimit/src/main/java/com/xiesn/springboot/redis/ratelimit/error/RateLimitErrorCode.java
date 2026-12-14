package com.xiesn.springboot.redis.ratelimit.error;

import com.xiesn.springboot.common.result.ErrorCode;

/**
 * 限流模块的错误码。数字与 HTTP 状态对齐，响应体和状态码一起给调用方。
 */
public enum RateLimitErrorCode implements ErrorCode {

    /** 超过额度 */
    TOO_MANY_REQUESTS(429, "请求过于频繁，请稍后再试"),

    /** Redis 不可用，限流无法判断，拒绝本次请求 */
    REDIS_UNAVAILABLE(503, "限流组件不可用");

    private final int code;
    private final String message;

    /**
     * 构造错误码。
     *
     * @param code    数字码
     * @param message 对外文案
     */
    RateLimitErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public int getCode() {
        return code;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getMessage() {
        return message;
    }
}
