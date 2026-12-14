package com.xiesn.springboot.file.upload.error;

import com.xiesn.springboot.common.result.ErrorCode;

/**
 * 本地上传的业务错误码，从 16500 起，避开 common 的 400/404/1000。
 * <p>
 * HTTP 状态由 {@code FileUploadExceptionHandler} 另做映射：同样是「失败」，
 * 下载不存在是 404，超限是 413，任务状态冲突是 409。不要只看 body 里的 code。
 * </p>
 */
public enum FileUploadErrorCode implements ErrorCode {

    /** 文件名含路径、控制字符、保留名，或字符不在允许集内 */
    ILLEGAL_NAME(16501, "文件名不合法"),

    /** 扩展名、Content-Type、魔数三者有一项对不上 */
    TYPE_NOT_ALLOWED(16502, "文件类型不允许"),

    /** 超过 demo.file.max-file-bytes / max-chunk-bytes，或 Servlet 容器上限 */
    TOO_LARGE(16503, "文件超过大小限制"),

    /** fileId、uploadId 或哈希索引不存在 */
    NOT_FOUND(16504, "文件不存在"),

    /** 分片序号、长度和 init 时声明的不一致 */
    CHUNK_INVALID(16505, "分片不合法"),

    /** 合并后算出的 SHA-256 和 init 时声明的不一样，或秒传时长度对不上 */
    HASH_MISMATCH(16506, "文件哈希与声明不一致"),

    /** 任务已经合并完成，还再往里面塞分片 */
    UPLOAD_STATE(16507, "上传任务状态不允许该操作"),

    /** 合并时仍有序号没传到 */
    INCOMPLETE(16508, "仍有分片未上传"),

    /** 0 字节。空文件没有可校验的魔数，也不值得占一条哈希索引 */
    EMPTY_FILE(16509, "不允许空文件");

    private final int code;
    private final String message;

    /**
     * @param code    数字码
     * @param message 默认文案；接口通常会换成更具体的一句
     */
    FileUploadErrorCode(int code, String message) {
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
