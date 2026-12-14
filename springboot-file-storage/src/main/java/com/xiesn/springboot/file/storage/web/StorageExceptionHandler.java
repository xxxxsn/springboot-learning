package com.xiesn.springboot.file.storage.web;

import com.xiesn.springboot.common.result.CommonErrorCode;
import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.file.storage.error.StorageDemoErrorCode;
import com.xiesn.springboot.file.storage.error.StorageDemoException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 文件名、平台、缺失记录用真实 HTTP 状态。缺 file 字段和「文件名为空」不是同一件事。
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class StorageExceptionHandler {

    /**
     * @param ex 本模块异常
     * @return 404 或 400
     */
    @ExceptionHandler(StorageDemoException.class)
    public ResponseEntity<R<Void>> handle(StorageDemoException ex) {
        StorageDemoErrorCode code = (StorageDemoErrorCode) ex.getErrorCode();
        HttpStatus status = code == StorageDemoErrorCode.NOT_FOUND ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).body(R.fail(code, ex.getMessage()));
    }

    /**
     * local-plus 的 HTTP 访问在文件删掉之后会抛这个异常。
     * <p>
     * 不处理的话，common 的全局处理器会把它收成 HTTP 200，看起来像「删了还能打开」。
     * 这里改回 404。资源本来就不存在和删掉之后，对调用方是同一件事。
     * </p>
     *
     * @param ex 静态资源不存在
     * @return 404
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<R<Void>> missingResource(NoResourceFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(R.fail(StorageDemoErrorCode.NOT_FOUND, "文件已删除或路径不存在"));
    }

    /**
     * 表单里没有 file。
     *
     * @param ex 缺 part
     * @return 400
     */
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<R<Void>> missingPart(MissingServletRequestPartException ex) {
        return ResponseEntity.badRequest()
                .body(R.fail(CommonErrorCode.BAD_REQUEST, "缺少上传字段: " + ex.getRequestPartName()));
    }
}
