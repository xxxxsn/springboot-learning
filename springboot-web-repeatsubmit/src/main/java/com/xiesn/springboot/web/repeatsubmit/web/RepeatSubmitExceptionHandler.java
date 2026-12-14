package com.xiesn.springboot.web.repeatsubmit.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.web.repeatsubmit.error.RepeatSubmitException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 把防重异常写成真实 HTTP 状态。优先级高于 common 的默认处理器。
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class RepeatSubmitExceptionHandler {

    /**
     * 处理防重与幂等失败。
     *
     * @param ex 异常
     * @return 带状态码的统一响应
     */
    @ExceptionHandler(RepeatSubmitException.class)
    public ResponseEntity<R<Void>> handle(RepeatSubmitException ex) {
        return ResponseEntity.status(ex.getHttpStatus())
                .body(R.fail(ex.getErrorCode(), ex.getMessage()));
    }
}
