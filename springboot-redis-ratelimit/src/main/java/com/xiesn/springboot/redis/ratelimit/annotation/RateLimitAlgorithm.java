package com.xiesn.springboot.redis.ratelimit.annotation;

/**
 * 本模块演示的三种限流算法。
 */
public enum RateLimitAlgorithm {

    /** 固定窗口计数，实现短，窗口交界可能放进两倍流量 */
    FIXED_WINDOW,

    /** 按请求时间滑动的窗口日志，边界比固定窗口平滑 */
    SLIDING_WINDOW,

    /** 令牌桶：桶内可以突发，之后按窗口匀速补充 */
    TOKEN_BUCKET
}
