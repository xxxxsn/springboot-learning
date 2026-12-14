package com.xiesn.springboot.file.storage.error;

/**
 * 本模块在调用 x-file-storage 之前拦住的失败，例如文件名和平台名。
 */
public class StorageDemoException extends com.xiesn.springboot.common.exception.BusinessException {

    /**
     * @param errorCode 模块错误码
     * @param message   具体原因
     */
    public StorageDemoException(StorageDemoErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
