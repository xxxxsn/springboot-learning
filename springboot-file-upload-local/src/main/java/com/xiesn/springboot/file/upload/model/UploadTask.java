package com.xiesn.springboot.file.upload.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次分片任务的落盘记录。未合并完成之前，内容不进入哈希索引，因此不能被秒传。
 * <p>
 * 易误解：断点续传靠的是 uploadId，不是文件哈希。哈希只在整文件校验通过后才登记。
 * 客户端如果弄丢 uploadId，未完成的分片无法仅凭哈希找回来。
 * </p>
 */
public class UploadTask {

    /** 正在收分片 */
    public static final String UPLOADING = "UPLOADING";

    /** 已合并。此时 uploadedChunks 仍保留，但分片文件已经删掉 */
    public static final String COMPLETED = "COMPLETED";

    private String uploadId;
    private String filename;
    private String contentType;
    private long size;
    private int chunkSize;
    private int totalChunks;
    private String sha256;
    private String status;
    private String fileId;
    private List<Integer> uploadedChunks = new ArrayList<>();

    /**
     * Jackson 反序列化用。
     */
    public UploadTask() {
    }

    /**
     * @return 任务号
     */
    public String getUploadId() {
        return uploadId;
    }

    /**
     * @param uploadId 任务号
     */
    public void setUploadId(String uploadId) {
        this.uploadId = uploadId;
    }

    /**
     * @return 原始文件名
     */
    public String getFilename() {
        return filename;
    }

    /**
     * @param filename 原始文件名
     */
    public void setFilename(String filename) {
        this.filename = filename;
    }

    /**
     * @return Content-Type
     */
    public String getContentType() {
        return contentType;
    }

    /**
     * @param contentType Content-Type
     */
    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    /**
     * @return 声明的总字节数
     */
    public long getSize() {
        return size;
    }

    /**
     * @param size 声明的总字节数
     */
    public void setSize(long size) {
        this.size = size;
    }

    /**
     * @return 除最后一片外，每片应有的字节数
     */
    public int getChunkSize() {
        return chunkSize;
    }

    /**
     * @param chunkSize 分片大小
     */
    public void setChunkSize(int chunkSize) {
        this.chunkSize = chunkSize;
    }

    /**
     * @return 分片总数，含最后一片
     */
    public int getTotalChunks() {
        return totalChunks;
    }

    /**
     * @param totalChunks 分片总数
     */
    public void setTotalChunks(int totalChunks) {
        this.totalChunks = totalChunks;
    }

    /**
     * @return 客户端声明的整文件哈希
     */
    public String getSha256() {
        return sha256;
    }

    /**
     * @param sha256 客户端声明的整文件哈希
     */
    public void setSha256(String sha256) {
        this.sha256 = sha256;
    }

    /**
     * @return {@link #UPLOADING} 或 {@link #COMPLETED}
     */
    public String getStatus() {
        return status;
    }

    /**
     * @param status 任务状态
     */
    public void setStatus(String status) {
        this.status = status;
    }

    /**
     * @return 合并成功后的 fileId；未完成时为 null
     */
    public String getFileId() {
        return fileId;
    }

    /**
     * @param fileId 合并结果
     */
    public void setFileId(String fileId) {
        this.fileId = fileId;
    }

    /**
     * 已收到的分片序号，升序。合并后这个列表还在，不要因为分片文件被删就当成没传过。
     *
     * @return 序号列表
     */
    public List<Integer> getUploadedChunks() {
        return uploadedChunks;
    }

    /**
     * @param uploadedChunks 序号列表
     */
    public void setUploadedChunks(List<Integer> uploadedChunks) {
        this.uploadedChunks = uploadedChunks;
    }
}
