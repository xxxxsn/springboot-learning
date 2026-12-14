package com.xiesn.springboot.file.minio.error;

import com.xiesn.springboot.common.result.ErrorCode;

/**
 * MinIO 演示错误码，从 16600 起。
 * <p>对象不存在是 404。签名、过期、方法不匹配发生在 S3 服务自己的响应里，
 * 那些请求不经过本控制器，HTTP 状态是 S3 的 403，body 是 XML 而不是 R。</p>
 */
public enum MinioDemoErrorCode implements ErrorCode {

    /** 对象键空、以 / 开头、含 .. 或反斜杠 */
    ILLEGAL_KEY(16601, "对象键不合法"),

    /** 预签名秒数不在 1 到 7 天，或方法不是 GET/PUT/DELETE */
    PRESIGN_INVALID(16602, "预签名参数不合法"),

    /** stat 没有这个对象。删除接口本身不报这个错，S3 的删除是幂等的 */
    NOT_FOUND(16604, "对象不存在"),

    /** MinIO SDK 返回的可预期错误，例如桶操作失败 */
    STORAGE_ERROR(16605, "对象存储调用失败");

    private final int code;
    private final String message;

    /**
     * @param code    数字码
     * @param message 默认文案
     */
    MinioDemoErrorCode(int code, String message) {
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
