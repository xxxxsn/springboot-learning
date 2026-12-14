package com.xiesn.springboot.redis.dlock.domain;

/**
 * 一次解锁的结果。NOT_OWNER 和 GONE 都表示本地以为持有的锁已经不归自己，业务可能已经和别人重叠。
 */
public enum UnlockResult {

    /** 重入次数归零，key 已删除 */
    RELEASED,

    /** 重入次数减一，key 还在 */
    REENTERED,

    /** 当前线程的持有表里没有这把锁，因此没有对 Redis 做 DEL */
    NOT_HELD,

    /** Redis 里的令牌不是当前线程的，没有删除 */
    NOT_OWNER,

    /** key 已经过期或被删掉 */
    GONE
}
