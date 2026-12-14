package com.xiesn.springboot.file.upload.lifecycle;

import com.xiesn.springboot.file.upload.config.LocalUploadProperties;
import com.xiesn.springboot.file.upload.store.LocalDiskStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动时打出三道大小闸门的实际值，方便对照「请求在哪一层被拒绝」。
 */
@Component
public class UploadStartupLogger implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(UploadStartupLogger.class);

    private final LocalUploadProperties properties;
    private final LocalDiskStore store;

    /**
     * @param properties 配置
     * @param store      已创建的根目录
     */
    public UploadStartupLogger(LocalUploadProperties properties, LocalDiskStore store) {
        this.properties = properties;
        this.store = store;
    }

    /**
     * 应用就绪后打一条。不打印文件内容。
     *
     * @param args 启动参数
     */
    @Override
    public void run(ApplicationArguments args) {
        log.info("[file-upload] 就绪 storage={} maxFileBytes={} maxChunkBytes={} extensions={}",
                store.root(), properties.getMaxFileBytes(), properties.getMaxChunkBytes(),
                properties.getAllowedExtensions());
    }
}
