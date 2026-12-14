package com.xiesn.springboot.redis.lua.error;

import com.xiesn.springboot.common.result.ErrorCode;

/**
 * 本模块业务码，从 9500 起。
 */
public enum LuaErrorCode implements ErrorCode {

    /** 库存或余额不够，脚本返回 -1 */
    INSUFFICIENT(9501, "余额或库存不足"),

    /** key 不存在。和「值为 0」分开，避免把没初始化当成可以扣 */
    MISSING(9502, "key 不存在"),

    /** 数量不是正整数，或 key 里的值无法按整数解析 */
    BAD_VALUE(9503, "参数或当前值不是正整数"),

    /** 比较并设置时旧值已经变了 */
    CAS_CONFLICT(9504, "当前值已变化"),

    /** Redis 连不上或脚本执行失败。这种失败不能当成业务成功 */
    REDIS_UNAVAILABLE(9505, "Redis 不可用"),

    /** 入参不合法 */
    BAD_REQUEST(9506, "请求参数错误");

    private final int code;
    private final String message;

    LuaErrorCode(int code, String message) {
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
