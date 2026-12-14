package com.xiesn.springboot.web.repeatsubmit.error;

import com.xiesn.springboot.common.result.ErrorCode;

/**
 * 防重与幂等的错误码。数字与 HTTP 状态对齐。
 */
public enum RepeatSubmitErrorCode implements ErrorCode {

    /** 间隔内重复点击 */
    DUPLICATE(409, "请勿重复提交"),

    /** 相同幂等键还在执行 */
    IN_PROGRESS(409, "相同幂等键正在处理，请稍后重试"),

    /** 没有带幂等键 */
    MISSING_KEY(400, "缺少幂等键 Idempotency-Key"),

    /** 键太短、太长或含空格等 */
    INVALID_KEY(400, "幂等键须为 8 到 64 位字母、数字、点、下划线、冒号或横线");

    private final int code;
    private final String message;

    /**
     * 构造错误码。
     *
     * @param code    数字码
     * @param message 对外文案
     */
    RepeatSubmitErrorCode(int code, String message) {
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
