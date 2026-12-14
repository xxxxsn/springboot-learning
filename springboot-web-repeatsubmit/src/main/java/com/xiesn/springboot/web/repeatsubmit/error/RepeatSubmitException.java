package com.xiesn.springboot.web.repeatsubmit.error;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.common.result.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 防重或幂等失败。单独的类型是为了把 HTTP 状态写成 409/400，而不是全局异常默认的 200。
 */
public class RepeatSubmitException extends BusinessException {

    private final HttpStatus httpStatus;

    /**
     * 用错误码和对应的 HTTP 状态构造。
     *
     * @param errorCode  错误码
     * @param httpStatus HTTP 状态
     */
    public RepeatSubmitException(ErrorCode errorCode, HttpStatus httpStatus) {
        super(errorCode);
        this.httpStatus = httpStatus;
    }

    /**
     * 获取 HTTP 状态。
     *
     * @return 状态
     */
    public HttpStatus getHttpStatus() {
        return httpStatus;
    }
}
