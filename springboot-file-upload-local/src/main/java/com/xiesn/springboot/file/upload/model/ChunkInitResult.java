package com.xiesn.springboot.file.upload.model;

import java.util.List;

/**
 * 初始化结果。
 * <p>
 * {@code instant=true} 时没有 uploadId，客户端不要再传分片。
 * 这表示哈希索引里已经有一份相同内容，本次没有写新字节。
 * </p>
 *
 * @param instant        是否秒传命中
 * @param uploadId       未命中时用于断点续传；命中时为 null
 * @param fileId         秒传命中或已完成时的文件号
 * @param sha256         规范化后的小写哈希
 * @param uploadedChunks 已有分片。新任务为空列表，不是 null
 */
public record ChunkInitResult(
        boolean instant,
        String uploadId,
        String fileId,
        String sha256,
        List<Integer> uploadedChunks
) {
}
