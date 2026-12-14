package com.xiesn.springboot.file.upload.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 本地上传的三道闸门：存储根目录、单文件上限、单分片上限，以及扩展名白名单。
 * <p>
 * 扩展名白名单只决定「这个后缀允不允许进来」。魔数和 Content-Type 的配对写在
 * {@code UploadGuard} 里，不放进配置，避免只改 yaml 就放行 png 后缀但实际是文本的文件。
 * </p>
 */
@ConfigurationProperties(prefix = "demo.file")
public class LocalUploadProperties {

    /** 存储根目录。其下再分 objects / hashes / uploads，调用方不能自己拼绝对路径。 */
    private Path storageDir = Path.of("data/file-upload");

    /** 整个文件的业务上限，单位字节。超过则 16503，此时请求已经进了业务代码。 */
    private long maxFileBytes = 5L * 1024 * 1024;

    /** 单个分片的业务上限，单位字节。必须小于等于 Servlet 的 multipart 上限。 */
    private int maxChunkBytes = 1024 * 1024;

    /** 允许的扩展名，比较时忽略大小写。不要把 exe、html 加进来。 */
    private List<String> allowedExtensions = new ArrayList<>(List.of(
            "txt", "png", "jpg", "jpeg", "pdf", "zip"));

    /**
     * @return 存储根目录
     */
    public Path getStorageDir() {
        return storageDir;
    }

    /**
     * @param storageDir 存储根目录
     */
    public void setStorageDir(Path storageDir) {
        this.storageDir = storageDir;
    }

    /**
     * @return 单文件上限
     */
    public long getMaxFileBytes() {
        return maxFileBytes;
    }

    /**
     * @param maxFileBytes 单文件上限
     */
    public void setMaxFileBytes(long maxFileBytes) {
        this.maxFileBytes = maxFileBytes;
    }

    /**
     * @return 单分片上限
     */
    public int getMaxChunkBytes() {
        return maxChunkBytes;
    }

    /**
     * @param maxChunkBytes 单分片上限
     */
    public void setMaxChunkBytes(int maxChunkBytes) {
        this.maxChunkBytes = maxChunkBytes;
    }

    /**
     * @return 扩展名白名单
     */
    public List<String> getAllowedExtensions() {
        return allowedExtensions;
    }

    /**
     * @param allowedExtensions 扩展名白名单
     */
    public void setAllowedExtensions(List<String> allowedExtensions) {
        this.allowedExtensions = allowedExtensions;
    }
}
