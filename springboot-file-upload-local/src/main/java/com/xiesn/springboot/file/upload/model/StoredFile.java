package com.xiesn.springboot.file.upload.model;

/**
 * 已经落盘、可以下载的文件。
 *
 * @param fileId      服务端生成的 32 位十六进制，磁盘目录只用它
 * @param filename    通过校验的原始文件名，只用于 Content-Disposition 和展示
 * @param contentType 入库时的类型
 * @param size        字节数
 * @param sha256      内容哈希，秒传的键
 * @param instant     true 表示这次没有再写一份字节，直接命中已有哈希
 */
public record StoredFile(
        String fileId,
        String filename,
        String contentType,
        long size,
        String sha256,
        boolean instant
) {
}
