package com.xiesn.springboot.file.minio.config;

import io.minio.MinioClient;
import org.gaul.s3proxy.BlobStores;
import org.gaul.s3proxy.S3Proxy;
import org.gaul.s3proxy.auth.AuthenticationType;
import org.gaul.s3proxy.blobstore.BlobStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.util.Properties;

/**
 * 进程内 S3 兼容服务。官方嵌入方式见 S3Proxy wiki「Using S3Proxy in Java projects」：
 * {@code BlobStores.create("transient")} 是内存后端，进程退出即丢，适合测试和本地演示。
 * <p>
 * {@code ignoreUnknownHeaders(true)} 是因为 MinIO SDK 会带一些 S3Proxy 不实现的 {@code x-amz-*}，
 * 不忽略的话会直接 501，而不是把对象写进去。
 * </p>
 * <p>
 * 易误解：这里跑起来不代表你在用 MinIO 服务端。桶策略、对象锁这些 S3Proxy 明确不做的能力，
 * 换 remote 模式连真 MinIO 才会有。预签名的签名和过期，S3Proxy 会校验。
 * </p>
 */
@Configuration
@ConditionalOnProperty(prefix = "demo.minio", name = "mode", havingValue = "embedded", matchIfMissing = true)
public class EmbeddedMinioConfiguration {

    /**
     * 监听 127.0.0.1 的随机端口。destroyMethod 在容器关闭时停掉 Jetty。
     *
     * @param properties 教学用的签名密钥
     * @return 已启动的代理
     * @throws Exception 端口绑定失败
     */
    @Bean(destroyMethod = "stop")
    public S3Proxy embeddedS3Proxy(MinioDemoProperties properties) throws Exception {
        BlobStore blobStore = BlobStores.create("transient", new Properties());
        S3Proxy proxy = S3Proxy.builder()
                .blobStore(blobStore)
                .endpoint(URI.create("http://127.0.0.1:0"))
                .awsAuthentication(AuthenticationType.AWS_V4, properties.getAccessKey(), properties.getSecretKey())
                .ignoreUnknownHeaders(true)
                .build();
        proxy.start();
        return proxy;
    }

    /**
     * 客户端指向刚启动的代理。region 必须显式给出，见 {@link MinioDemoProperties#getRegion()}。
     *
     * @param proxy      已启动的代理，getPort 在 start 之后才有值
     * @param properties 密钥和区域
     * @return MinIO 客户端
     */
    @Bean
    public MinioClient minioClient(S3Proxy proxy, MinioDemoProperties properties) {
        String endpoint = "http://127.0.0.1:" + proxy.getPort();
        return buildClient(endpoint, properties);
    }

    /**
     * @param proxy      已启动的代理
     * @return 实际端点，给总览和预签名说明用
     */
    @Bean
    public MinioEndpoint minioEndpoint(S3Proxy proxy) {
        return new MinioEndpoint("http://127.0.0.1:" + proxy.getPort(), "embedded");
    }

    static MinioClient buildClient(String endpoint, MinioDemoProperties properties) {
        return MinioClient.builder()
                .endpoint(endpoint)
                .credentials(properties.getAccessKey(), properties.getSecretKey())
                .region(properties.getRegion())
                .build();
    }
}
