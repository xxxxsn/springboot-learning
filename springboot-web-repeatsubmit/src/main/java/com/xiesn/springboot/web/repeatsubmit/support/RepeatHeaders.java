package com.xiesn.springboot.web.repeatsubmit.support;

/**
 * 防重与幂等相关的头。
 */
public final class RepeatHeaders {

    /** 演示用调用方。生产环境应换成登录用户，不要信任客户端随便填的值 */
    public static final String USER = "X-User-Id";

    /** 同一笔业务的幂等键 */
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** 本次响应是不是把第一次的结果原样交还 */
    public static final String REPLAYED = "Idempotent-Replayed";

    private RepeatHeaders() {
    }
}
