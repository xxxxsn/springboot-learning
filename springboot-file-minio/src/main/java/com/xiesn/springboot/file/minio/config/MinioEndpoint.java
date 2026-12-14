package com.xiesn.springboot.file.minio.config;

/**
 * 当前客户端实际连上的地址。embedded 时是 S3Proxy 的随机端口，不是 yml 里的 9000。
 *
 * @param endpoint 形如 http://127.0.0.1:port，预签名 URL 会带上它
 * @param mode     embedded 或 remote
 */
public record MinioEndpoint(String endpoint, String mode) {
}
