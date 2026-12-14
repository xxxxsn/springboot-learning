package com.xiesn.springboot.file.minio.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * MinIO 客户端连接参数。accessKey / secretKey 是教学默认值，对应 S3Proxy 文档里的
 * {@code local-identity / local-credential}，也对应 docker compose 里可以改成 minioadmin。
 * <p>embedded 模式忽略 endpoint，改用进程内随机端口。remote 模式才使用 endpoint。</p>
 */
@ConfigurationProperties(prefix = "demo.minio")
public class MinioDemoProperties {

    /** embedded 或 remote */
    private String mode = "embedded";

    /** 客户端签名用的 access key。不是云厂商的真实密钥。 */
    private String accessKey = "local-identity";

    /** 客户端签名用的 secret。教学默认值，生产用环境变量覆盖。 */
    private String secretKey = "local-credential";

    /** 启动时若不存在会创建。S3 桶名不能带大写。 */
    private String bucket = "learning-demo";

    /**
     * 签 V4 时写进 credential scope 的区域。自定义端点也要显式写上，
     * 否则客户端会先去探测区域，S3Proxy 没有那条探测接口。
     */
    private String region = "us-east-1";

    /** 仅 remote 模式使用，例如 http://127.0.0.1:9000 */
    private String endpoint = "http://127.0.0.1:9000";

    /** 未单独指定时，预签名 URL 的有效秒数 */
    private int presignExpirySeconds = 600;

    /**
     * @return embedded 或 remote
     */
    public String getMode() {
        return mode;
    }

    /**
     * @param mode embedded 或 remote
     */
    public void setMode(String mode) {
        this.mode = mode;
    }

    /**
     * @return access key
     */
    public String getAccessKey() {
        return accessKey;
    }

    /**
     * @param accessKey access key
     */
    public void setAccessKey(String accessKey) {
        this.accessKey = accessKey;
    }

    /**
     * @return secret
     */
    public String getSecretKey() {
        return secretKey;
    }

    /**
     * @param secretKey secret
     */
    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    /**
     * @return 桶名
     */
    public String getBucket() {
        return bucket;
    }

    /**
     * @param bucket 桶名
     */
    public void setBucket(String bucket) {
        this.bucket = bucket;
    }

    /**
     * @return 签名区域
     */
    public String getRegion() {
        return region;
    }

    /**
     * @param region 签名区域
     */
    public void setRegion(String region) {
        this.region = region;
    }

    /**
     * @return remote 端点
     */
    public String getEndpoint() {
        return endpoint;
    }

    /**
     * @param endpoint remote 端点
     */
    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    /**
     * @return 默认预签名秒数
     */
    public int getPresignExpirySeconds() {
        return presignExpirySeconds;
    }

    /**
     * @param presignExpirySeconds 默认预签名秒数
     */
    public void setPresignExpirySeconds(int presignExpirySeconds) {
        this.presignExpirySeconds = presignExpirySeconds;
    }
}
