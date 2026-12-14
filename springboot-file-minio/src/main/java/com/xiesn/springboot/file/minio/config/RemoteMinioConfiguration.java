package com.xiesn.springboot.file.minio.config;

import io.minio.MinioClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 连接外部 MinIO。先 {@code docker compose --profile minio up -d}，再以
 * {@code demo.minio.mode=remote} 启动。客户端构造和 embedded 是同一个 builder。
 */
@Configuration
@ConditionalOnProperty(prefix = "demo.minio", name = "mode", havingValue = "remote")
public class RemoteMinioConfiguration {

    /**
     * @param properties yml 里的 endpoint 和密钥
     * @return 指向外部 MinIO 的客户端
     */
    @Bean
    public MinioClient minioClient(MinioDemoProperties properties) {
        return EmbeddedMinioConfiguration.buildClient(properties.getEndpoint(), properties);
    }

    /**
     * @param properties 端点
     * @return remote 端点描述
     */
    @Bean
    public MinioEndpoint minioEndpoint(MinioDemoProperties properties) {
        return new MinioEndpoint(properties.getEndpoint(), "remote");
    }
}
