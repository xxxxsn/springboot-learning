package com.xiesn.springboot.file.storage.model;

/**
 * 上传结果里学习时需要看的字段。完整 {@code FileInfo} 还有缩略图、ACL，这里不往外摊。
 *
 * @param url              按 domain + basePath + path + filename 拼出来的访问地址
 * @param platform         实际写入的平台标识
 * @param filename         磁盘上的文件名。没指定 saveFilename 时是框架生成的，不是原始文件名
 * @param originalFilename 客户端原始文件名
 * @param basePath         平台配置里的 base-path
 * @param path             本次 {@code setPath} 的相对目录
 * @param size             字节数
 */
public record StoredView(
        String url,
        String platform,
        String filename,
        String originalFilename,
        String basePath,
        String path,
        long size
) {
}
