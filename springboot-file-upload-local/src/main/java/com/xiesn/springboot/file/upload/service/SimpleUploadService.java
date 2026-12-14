package com.xiesn.springboot.file.upload.service;

import com.xiesn.springboot.file.upload.config.LocalUploadProperties;
import com.xiesn.springboot.file.upload.error.FileUploadErrorCode;
import com.xiesn.springboot.file.upload.error.FileUploadException;
import com.xiesn.springboot.file.upload.model.StoredFile;
import com.xiesn.springboot.file.upload.model.UploadOverview;
import com.xiesn.springboot.file.upload.store.LocalDiskStore;
import com.xiesn.springboot.file.upload.support.Sha256Hex;
import com.xiesn.springboot.file.upload.support.UploadGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 普通整文件上传、下载、删除，以及按哈希秒传。
 * <p>
 * 和分片共用同一个哈希索引：这里传过的内容，分片 init 时如果哈希和长度都相同，会直接秒传。
 * 第二次简单上传同一份字节也不会再写 data.bin，响应里 {@code instant=true}。
 * </p>
 * <p>
 * 易误解：秒传命中后返回的文件名是第一次入库的名字，不是这次请求的名字。
 * 内容寻址只保证字节相同，不保留后来的文件名。
 * </p>
 */
@Service
public class SimpleUploadService {

    private static final Logger log = LoggerFactory.getLogger(SimpleUploadService.class);

    private final LocalDiskStore store;
    private final UploadGuard guard;
    private final LocalUploadProperties properties;

    /**
     * @param store      磁盘
     * @param guard      文件名和类型
     * @param properties 大小上限
     */
    public SimpleUploadService(LocalDiskStore store, UploadGuard guard, LocalUploadProperties properties) {
        this.store = store;
        this.guard = guard;
        this.properties = properties;
    }

    /**
     * 教学总览：限额、白名单、本模块要对照的场景。
     *
     * @return 总览
     */
    public UploadOverview overview() {
        return new UploadOverview(
                properties.getMaxFileBytes(),
                properties.getMaxChunkBytes(),
                List.copyOf(properties.getAllowedExtensions()),
                store.root().toString(),
                List.of(
                        "普通上传后按 fileId 下载，字节与上传一致",
                        "同一内容再次上传秒传，instant=true 且 fileId 不变",
                        "删除后下载 404，哈希索引一并去掉，不能再秒传",
                        "文件名含 ../、反斜杠、NUL、Windows 保留名时拒绝",
                        "扩展名不在白名单、Content-Type 与扩展名不符、魔数不符时拒绝",
                        "a.exe.txt 只看最后一段，会被当成 txt（白名单缺口）",
                        "image/jpg 不是合法 JPEG 类型",
                        "0 字节拒绝；超过业务上限 413；超过 Servlet 上限也是 413 但文案不同",
                        "分片乱序上传、缺片合并失败、坏片重传、合并后查询进度、合并幂等"
                ));
    }

    /**
     * 接收一个 multipart 文件。
     * <p>
     * 大小检查用的是 {@code MultipartFile.getSize()}，发生在业务层。
     * 如果请求在更早的 Servlet 容器就被丢掉，不会进到这里，见异常处理器里的容器上限文案。
     * </p>
     *
     * @param file 表单字段名 file
     * @return 元数据；秒传时 instant 为 true
     */
    public StoredFile upload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new FileUploadException(FileUploadErrorCode.EMPTY_FILE, "不允许空文件");
        }
        String filename = file.getOriginalFilename();
        guard.checkFilename(filename);
        guard.checkContentType(filename, file.getContentType());
        if (file.getSize() > properties.getMaxFileBytes()) {
            throw new FileUploadException(FileUploadErrorCode.TOO_LARGE,
                    "文件大小超过限制: " + file.getSize() + " > " + properties.getMaxFileBytes());
        }
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("读取上传内容失败", ex);
        }
        guard.checkMagic(filename, data);
        synchronized (store) {
            return saveBytes(filename, file.getContentType(), data);
        }
    }

    /**
     * 供分片合并复用。调用方必须已经持有 {@code store} 监视器，并且做过类型和魔数检查。
     *
     * @param filename    原始文件名
     * @param contentType 类型
     * @param data        完整内容
     * @return 元数据
     */
    public StoredFile saveBytes(String filename, String contentType, byte[] data) {
        if (data.length == 0) {
            throw new FileUploadException(FileUploadErrorCode.EMPTY_FILE, "不允许空文件");
        }
        if (data.length > properties.getMaxFileBytes()) {
            throw new FileUploadException(FileUploadErrorCode.TOO_LARGE,
                    "文件大小超过限制: " + data.length + " > " + properties.getMaxFileBytes());
        }
        String sha256 = Sha256Hex.of(data);
        Optional<StoredFile> existing = store.findByHash(sha256);
        if (existing.isPresent()) {
            StoredFile hit = existing.get();
            if (hit.size() != data.length) {
                throw new FileUploadException(FileUploadErrorCode.HASH_MISMATCH,
                        "哈希已存在但长度不一致，拒绝秒传");
            }
            log.info("[file-upload] 秒传命中 sha256={} fileId={}", sha256, hit.fileId());
            return new StoredFile(hit.fileId(), hit.filename(), hit.contentType(), hit.size(), hit.sha256(), true);
        }
        String fileId = UUID.randomUUID().toString().replace("-", "");
        StoredFile stored = new StoredFile(fileId, filename, contentType, data.length, sha256, false);
        store.writeNewFile(stored, data);
        log.info("[file-upload] 写入 fileId={} bytes={} name={}", fileId, data.length, filename);
        return stored;
    }

    /**
     * @param fileId 路径上的文件号
     * @return 元数据
     */
    public StoredFile meta(String fileId) {
        guard.checkId(fileId, "文件");
        StoredFile stored = store.readMeta(fileId);
        if (stored == null) {
            throw new FileUploadException(FileUploadErrorCode.NOT_FOUND, "文件不存在");
        }
        return stored;
    }

    /**
     * @param fileId 文件号
     * @return 内容字节
     */
    public byte[] download(String fileId) {
        meta(fileId);
        return store.readData(fileId);
    }

    /**
     * 删除文件并摘掉哈希索引。之后相同内容不能再秒传，必须重新上传。
     *
     * @param fileId 文件号
     */
    public void delete(String fileId) {
        guard.checkId(fileId, "文件");
        synchronized (store) {
            if (!store.deleteFile(fileId)) {
                throw new FileUploadException(FileUploadErrorCode.NOT_FOUND, "文件不存在");
            }
        }
        log.info("[file-upload] 删除 fileId={}", fileId);
    }

    /**
     * 只查询能否秒传，不创建上传任务。未完成的分片不会出现在结果里。
     *
     * @param sha256 64 位十六进制
     * @return 已完成文件
     */
    public StoredFile findInstant(String sha256) {
        String normalized;
        try {
            normalized = Sha256Hex.normalize(sha256);
        } catch (IllegalArgumentException ex) {
            throw new FileUploadException(FileUploadErrorCode.HASH_MISMATCH, ex.getMessage());
        }
        return store.findByHash(normalized)
                .map(hit -> new StoredFile(hit.fileId(), hit.filename(), hit.contentType(),
                        hit.size(), hit.sha256(), true))
                .orElseThrow(() -> new FileUploadException(FileUploadErrorCode.NOT_FOUND, "没有可秒传的文件"));
    }
}
