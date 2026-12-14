package com.xiesn.springboot.file.upload.web;

import com.xiesn.springboot.common.result.CommonErrorCode;
import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.file.upload.error.FileUploadErrorCode;
import com.xiesn.springboot.file.upload.error.FileUploadException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * 把上传失败映射成真实 HTTP 状态。common 的全局处理器只包一层 R、HTTP 仍是 200，
 * 下载和表单客户端会把它当成成功。本处理器优先级更高，只覆盖本模块抛出的异常。
 * <p>
 * 两道「太大」要分清：
 * </p>
 * <ul>
 *   <li>{@link MaxUploadSizeExceededException}：Servlet 的 multipart 上限，请求还没进业务方法。</li>
 *   <li>{@link FileUploadErrorCode#TOO_LARGE}：已经读到了大小，但超过 demo.file 的业务上限。</li>
 * </ul>
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class FileUploadExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(FileUploadExceptionHandler.class);

    /**
     * 业务失败。404 / 413 / 409 / 400 看错误码，body 仍是统一的 R。
     *
     * @param ex 上传异常
     * @return 带状态的失败响应
     */
    @ExceptionHandler(FileUploadException.class)
    public ResponseEntity<R<Void>> handleFileUpload(FileUploadException ex) {
        FileUploadErrorCode code = (FileUploadErrorCode) ex.getErrorCode();
        HttpStatus status = switch (code) {
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case TOO_LARGE -> HttpStatus.PAYLOAD_TOO_LARGE;
            case UPLOAD_STATE, INCOMPLETE -> HttpStatus.CONFLICT;
            default -> HttpStatus.BAD_REQUEST;
        };
        log.warn("[file-upload] 拒绝 code={} http={} message={}", code.getCode(), status.value(), ex.getMessage());
        return ResponseEntity.status(status).body(R.fail(code, ex.getMessage()));
    }

    /**
     * 容器层拒绝。文案故意和业务超限不同，测试靠这句话区分两道闸门。
     *
     * @param ex 容器抛出的超限
     * @return 413
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<R<Void>> handleContainerLimit(MaxUploadSizeExceededException ex) {
        log.warn("[file-upload] Servlet 上传上限: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(R.fail(FileUploadErrorCode.TOO_LARGE,
                        "超过 Servlet 容器上传限制，请求未进入业务大小校验"));
    }

    /**
     * 没传 file 字段。这和「传了空文件」不是一回事，空文件会进业务层变成 16509。
     *
     * @param ex 缺 part
     * @return 400
     */
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<R<Void>> handleMissingPart(MissingServletRequestPartException ex) {
        return ResponseEntity.badRequest()
                .body(R.fail(CommonErrorCode.BAD_REQUEST, "缺少上传字段: " + ex.getRequestPartName()));
    }

    /**
     * init 的 JSON 字段没填。HTTP 400，而不是全局处理器的 HTTP 200。
     *
     * @param ex 校验异常
     * @return 400
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<R<Void>> handleInvalid(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(error -> error.getField() + " " + error.getDefaultMessage())
                .orElse(CommonErrorCode.BAD_REQUEST.getMessage());
        return ResponseEntity.badRequest().body(R.fail(CommonErrorCode.BAD_REQUEST, message));
    }

    /**
     * JSON 本身不是对象，例如分片 init 的 body 坏了。
     *
     * @param ex 反序列化异常
     * @return 400
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<R<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(R.fail(CommonErrorCode.BAD_REQUEST, "请求体格式错误"));
    }
}
