package com.xiesn.springboot.file.upload.error;

/**
 * 本地上传的可预期失败。全局异常处理器也会接住它，
 * 但本模块的 {@code FileUploadExceptionHandler} 优先级更高，会带上真实 HTTP 状态。
 */
public class FileUploadException extends com.xiesn.springboot.common.exception.BusinessException {

    /**
     * @param errorCode 模块错误码
     * @param message   给调用方看的具体原因，不要带磁盘绝对路径
     */
    public FileUploadException(FileUploadErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
