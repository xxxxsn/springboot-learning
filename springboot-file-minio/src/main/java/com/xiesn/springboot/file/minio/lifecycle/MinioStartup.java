package com.xiesn.springboot.file.minio.lifecycle;

import com.xiesn.springboot.file.minio.service.MinioDemoService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 应用起来就确认桶在。失败会让启动失败，避免「服务已启动但第一次上传才发现连不上」。
 */
@Component
public class MinioStartup implements ApplicationRunner {

    private final MinioDemoService minioDemoService;

    /**
     * @param minioDemoService 负责建桶和打日志
     */
    public MinioStartup(MinioDemoService minioDemoService) {
        this.minioDemoService = minioDemoService;
    }

    /**
     * @param args 启动参数
     */
    @Override
    public void run(ApplicationArguments args) {
        minioDemoService.ensureBucket();
    }
}
