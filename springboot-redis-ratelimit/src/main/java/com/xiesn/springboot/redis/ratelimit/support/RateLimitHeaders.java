package com.xiesn.springboot.redis.ratelimit.support;

/**
 * 限流相关的请求头和响应头名称。
 */
public final class RateLimitHeaders {

    /** 演示用调用方标识，生产环境应换成登录用户 */
    public static final String USER = "X-User-Id";

    /** 当前规则的额度 */
    public static final String LIMIT = "X-RateLimit-Limit";

    /** 本窗口或桶里还剩多少次 */
    public static final String REMAINING = "X-RateLimit-Remaining";

    /** 距离可以恢复的毫秒数 */
    public static final String RESET_MS = "X-RateLimit-Reset-Ms";

    /** 命中的算法名 */
    public static final String ALGORITHM = "X-RateLimit-Algorithm";

    private RateLimitHeaders() {
    }
}
