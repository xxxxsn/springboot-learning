package com.xiesn.springboot.file.storage.error;

import com.xiesn.springboot.common.result.ErrorCode;

/**
 * x-file-storage 演示的错误码，从 16700 起。
 */
public enum StorageDemoErrorCode implements ErrorCode {

    /** 原始文件名或指定保存名含路径 */
    ILLEGAL_NAME(16701, "文件名不合法"),

    /** 扩展名不在白名单。库本身不校验类型，这是本模块加上的 */
    TYPE_NOT_ALLOWED(16702, "文件类型不允许"),

    /** 记录里没有这个 URL，或文件已经删了 */
    NOT_FOUND(16703, "文件不存在"),

    /** platform 不是 yml 里 enable-storage 的那些 */
    UNKNOWN_PLATFORM(16704, "存储平台不存在"),

    /** 相对路径含 .. 或绝对路径 */
    ILLEGAL_PATH(16705, "保存路径不合法");

    private final int code;
    private final String message;

    /**
     * @param code    数字码
     * @param message 默认文案
     */
    StorageDemoErrorCode(int code, String message) {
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
