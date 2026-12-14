package com.xiesn.springboot.redis.dlock.error;

import com.xiesn.springboot.common.result.ErrorCode;

/**
 * 本模块业务码，从 9600 起。
 */
public enum LockErrorCode implements ErrorCode {

    /** 等到超时仍没有拿到锁。调用方应放弃这次业务，而不是无锁继续 */
    TIMEOUT(9601, "获取分布式锁超时"),

    /** 解锁时令牌对不上，通常是租约已经到期并被别人拿走 */
    NOT_OWNER(9602, "锁已不是当前持有者"),

    /** Redis 不可用。抢锁失败必须拒绝业务 */
    REDIS_UNAVAILABLE(9603, "Redis 不可用"),

    /** key、租约或等待时间不合法 */
    BAD_REQUEST(9604, "请求参数错误");

    private final int code;
    private final String message;

    LockErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override
    public int getCode() {
        return code;
    }

    @Override
    public String getMessage() {
        return message;
    }
}
