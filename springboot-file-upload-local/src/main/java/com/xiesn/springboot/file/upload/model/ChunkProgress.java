package com.xiesn.springboot.file.upload.model;

import java.util.List;

/**
 * 断点查询结果。客户端用 {@code missingChunks} 决定还要补哪几片，不要自己从 0 重传全部。
 * <p>
 * 合并成功后 {@code status=COMPLETED}，{@code uploadedChunks} 仍是合并前收到的序号，
 * {@code missingChunks} 为空。此时分片文件已经从磁盘删掉，不能再靠目录里有没有 .part 判断进度。
 * </p>
 *
 * @param uploadId       任务号
 * @param status         UPLOADING 或 COMPLETED
 * @param totalChunks    声明的总片数
 * @param uploadedChunks 已收到的序号，升序
 * @param missingChunks  还缺的序号；已完成时为空
 * @param fileId         合并后才有
 */
public record ChunkProgress(
        String uploadId,
        String status,
        int totalChunks,
        List<Integer> uploadedChunks,
        List<Integer> missingChunks,
        String fileId
) {
}
