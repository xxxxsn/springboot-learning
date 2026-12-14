package com.xiesn.springboot.file.minio.error;

/**
 * 演示接口上的可预期失败。S3 对预签名 URL 的 403 不走这个异常，那是存储服务直接回给 HTTP 客户端的。
 */
public class MinioDemoException extends com.xiesn.springboot.common.exception.BusinessException {

    /**
     * @param errorCode 模块错误码
     * @param message   具体原因，不要包含 secret 或完整预签名 URL
     */
    public MinioDemoException(MinioDemoErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
