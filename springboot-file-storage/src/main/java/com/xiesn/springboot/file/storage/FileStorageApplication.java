package com.xiesn.springboot.file.storage;

import org.dromara.x.file.storage.spring.EnableFileStorage;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * x-file-storage 演示。{@link EnableFileStorage} 会按 yml 注册存储平台。
 * <p>
 * 本模块只打开两个能在本机落盘的平台：{@code local-plus-1}（默认，带 HTTP 访问）和 {@code local-1}。
 * 阿里云 OSS、MinIO 的配置写在 yml 注释里，用来对照字段，不创建客户端，也不需要云账号。
 * </p>
 */
@EnableFileStorage
@SpringBootApplication
public class FileStorageApplication {

    /**
     * 端口 8167 = 8000 + 167。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(FileStorageApplication.class, args);
    }
}
