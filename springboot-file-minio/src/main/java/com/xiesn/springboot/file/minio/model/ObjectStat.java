package com.xiesn.springboot.file.minio.model;

/**
 * stat 的结果。etag 可能带引号，这是 S3 的习惯，不要自己去掉后再拿去比较条件请求。
 *
 * @param objectKey   对象键
 * @param size        字节数，0 是合法对象
 * @param contentType 写入时放进 Content-Type 头的值；服务端没存住时可能是默认类型
 * @param etag        服务端返回的 ETag
 */
public record ObjectStat(String objectKey, long size, String contentType, String etag) {
}
