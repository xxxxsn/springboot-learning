package com.xiesn.springboot.file.minio.model;

/**
 * 预签名 URL。查询串里有签名，日志不要整段打印。
 * <p>
 * URL 只允许声明的 HTTP 方法和对象键。拿 GET 的 URL 去 PUT，或把路径换成另一个键，签名会对不上。
 * 有效期从生成时起算，最短 1 秒，最长 7 天，再长 SDK 和 S3 都不会接受。
 * </p>
 *
 * @param method        GET、PUT 或 DELETE
 * @param objectKey     签进去的键
 * @param expirySeconds 有效秒数
 * @param url           可直接访问的 URL，不需要再带 Authorization
 */
public record PresignResult(String method, String objectKey, int expirySeconds, String url) {
}
