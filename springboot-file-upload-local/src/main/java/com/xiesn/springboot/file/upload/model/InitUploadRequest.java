package com.xiesn.springboot.file.upload.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 初始化分片任务。
 * <p>
 * {@code totalChunks} 必须等于 {@code ceil(size / chunkSize)}。
 * 文件长度刚好被片大小整除时，不要多算一片：16 字节、每片 8 字节，是 2 片不是 3 片。
 * </p>
 *
 * @param filename    原始文件名，只做校验和展示，不参与磁盘路径
 * @param size        整文件字节数
 * @param chunkSize   除最后一片外每片的字节数
 * @param totalChunks 分片个数
 * @param sha256      整文件 SHA-256，64 位十六进制，大小写均可
 * @param contentType 与扩展名配对的类型；魔数要等合并后才能验
 */
public record InitUploadRequest(
        @NotBlank String filename,
        @NotNull Long size,
        @NotNull Integer chunkSize,
        @NotNull Integer totalChunks,
        @NotBlank String sha256,
        @NotBlank String contentType
) {
}
