package com.xiesn.springboot.file.minio;

import com.xiesn.springboot.file.minio.config.MinioDemoProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * MinIO 客户端演示。业务代码只依赖 {@code io.minio.MinioClient}。
 * <p>
 * 默认 {@code demo.minio.mode=embedded} 时，旁边会起一个 S3Proxy（S3 兼容，不是 MinIO 进程）。
 * 这样没有 Docker 也能跑上传、下载、删除和预签名。改成 {@code remote} 后连真 MinIO，客户端代码不用改。
 * </p>
 */
@SpringBootApplication
@EnableConfigurationProperties(MinioDemoProperties.class)
public class FileMinioApplication {

    /**
     * 端口 8166 = 8000 + 166。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(FileMinioApplication.class, args);
    }
}
