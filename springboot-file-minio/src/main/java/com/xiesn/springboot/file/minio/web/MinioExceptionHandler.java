package com.xiesn.springboot.file.minio.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.file.minio.error.MinioDemoErrorCode;
import com.xiesn.springboot.file.minio.error.MinioDemoException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 本模块的业务失败用真实 HTTP 状态。预签名 URL 打到存储上的 403 不经过这里。
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MinioExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(MinioExceptionHandler.class);

    /**
     * @param ex 演示异常
     * @return 带状态的 R
     */
    @ExceptionHandler(MinioDemoException.class)
    public ResponseEntity<R<Void>> handle(MinioDemoException ex) {
        MinioDemoErrorCode code = (MinioDemoErrorCode) ex.getErrorCode();
        HttpStatus status = code == MinioDemoErrorCode.NOT_FOUND ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST;
        log.warn("[minio] 拒绝 code={} http={} message={}", code.getCode(), status.value(), ex.getMessage());
        return ResponseEntity.status(status).body(R.fail(code, ex.getMessage()));
    }
}
