package com.xiesn.springboot.file.upload;

import com.xiesn.springboot.file.upload.config.LocalUploadProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * 本地上传演示启动类。
 * <p>
 * 本模块不接对象存储。磁盘上的路径只使用服务端生成的 fileId / uploadId，
 * 客户端传来的原始文件名只写进元数据，避免「文件名即路径」把 {@code ../} 带出存储根目录。
 * </p>
 */
@SpringBootApplication
@EnableConfigurationProperties(LocalUploadProperties.class)
public class FileUploadLocalApplication {

    /**
     * 应用入口。端口 8165 = 8000 + 模块编号 165。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(FileUploadLocalApplication.class, args);
    }
}
