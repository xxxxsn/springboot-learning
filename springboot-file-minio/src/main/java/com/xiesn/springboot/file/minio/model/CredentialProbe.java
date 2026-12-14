package com.xiesn.springboot.file.minio.model;

/**
 * 用错误 secret 调用一次 put 的结果。演示「密钥不对时服务拒绝」，不是一个登录接口。
 *
 * @param accepted 错误密钥是否被接受。正常必须是 false
 * @param code     S3 错误码，例如 SignatureDoesNotMatch
 */
public record CredentialProbe(boolean accepted, String code) {
}
