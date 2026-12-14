package com.xiesn.springboot.file.upload.service;

import com.xiesn.springboot.file.upload.config.LocalUploadProperties;
import com.xiesn.springboot.file.upload.error.FileUploadErrorCode;
import com.xiesn.springboot.file.upload.error.FileUploadException;
import com.xiesn.springboot.file.upload.model.ChunkInitResult;
import com.xiesn.springboot.file.upload.model.ChunkProgress;
import com.xiesn.springboot.file.upload.model.InitUploadRequest;
import com.xiesn.springboot.file.upload.model.StoredFile;
import com.xiesn.springboot.file.upload.model.UploadTask;
import com.xiesn.springboot.file.upload.store.LocalDiskStore;
import com.xiesn.springboot.file.upload.support.Sha256Hex;
import com.xiesn.springboot.file.upload.support.UploadGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 分片、断点、合并，以及 init 时的秒传。
 * <p>
 * 断点怎么续：客户端保存 init 返回的 uploadId，用进度接口看 {@code missingChunks}，
 * 只补缺的序号。同一序号再传会覆盖，不会报「重复分片」。乱序也可以，合并时按序号而不是到达顺序拼接。
 * </p>
 * <p>
 * 易误解：
 * </p>
 * <ul>
 *   <li>秒传只认已经合并成功的整文件。传到一半的任务不进哈希索引。</li>
 *   <li>哈希对不上时分片还留着，把传坏的那一片重传后可以再合并。</li>
 *   <li>合并成功后再调一次合并是幂等的，返回同一个 fileId，避免超时重试被当成失败。</li>
 *   <li>合并后分片文件会删，但进度接口仍返回当时的序号列表。</li>
 * </ul>
 */
@Service
public class ChunkUploadService {

    private static final Logger log = LoggerFactory.getLogger(ChunkUploadService.class);

    private final LocalDiskStore store;
    private final UploadGuard guard;
    private final LocalUploadProperties properties;
    private final SimpleUploadService simpleUploadService;

    /**
     * @param store               磁盘
     * @param guard               文件名和类型
     * @param properties          上限
     * @param simpleUploadService 合并后的落盘和秒传
     */
    public ChunkUploadService(LocalDiskStore store, UploadGuard guard, LocalUploadProperties properties,
                              SimpleUploadService simpleUploadService) {
        this.store = store;
        this.guard = guard;
        this.properties = properties;
        this.simpleUploadService = simpleUploadService;
    }

    /**
     * 创建任务，或在哈希已经存在且长度一致时直接秒传。
     * <p>长度和已有文件不一致时拒绝，不开启一个可能在合并时把索引写乱的新任务。</p>
     *
     * @param request 文件名、长度、分片规格、声明哈希
     * @return 秒传结果或新任务号
     */
    public ChunkInitResult init(InitUploadRequest request) {
        guard.checkFilename(request.filename());
        guard.checkContentType(request.filename(), request.contentType());
        if (request.size() <= 0) {
            throw new FileUploadException(FileUploadErrorCode.EMPTY_FILE, "不允许空文件");
        }
        if (request.size() > properties.getMaxFileBytes()) {
            throw new FileUploadException(FileUploadErrorCode.TOO_LARGE,
                    "文件大小超过限制: " + request.size() + " > " + properties.getMaxFileBytes());
        }
        if (request.chunkSize() <= 0 || request.chunkSize() > properties.getMaxChunkBytes()) {
            throw new FileUploadException(FileUploadErrorCode.TOO_LARGE,
                    "分片大小超过限制: " + request.chunkSize() + " > " + properties.getMaxChunkBytes());
        }
        int expected = expectedChunks(request.size(), request.chunkSize());
        if (request.totalChunks() != expected) {
            throw new FileUploadException(FileUploadErrorCode.CHUNK_INVALID,
                    "totalChunks 应为 " + expected + "，实际 " + request.totalChunks()
                            + "。长度刚好整除时不要多算一片");
        }
        String sha256;
        try {
            sha256 = Sha256Hex.normalize(request.sha256());
        } catch (IllegalArgumentException ex) {
            throw new FileUploadException(FileUploadErrorCode.HASH_MISMATCH, ex.getMessage());
        }
        synchronized (store) {
            Optional<StoredFile> existing = store.findByHash(sha256);
            if (existing.isPresent()) {
                StoredFile hit = existing.get();
                if (hit.size() != request.size()) {
                    throw new FileUploadException(FileUploadErrorCode.HASH_MISMATCH,
                            "哈希已存在但长度不一致，拒绝秒传");
                }
                log.info("[file-upload] 分片 init 秒传 sha256={} fileId={}", sha256, hit.fileId());
                return new ChunkInitResult(true, null, hit.fileId(), sha256, List.of());
            }
            UploadTask task = new UploadTask();
            task.setUploadId(UUID.randomUUID().toString().replace("-", ""));
            task.setFilename(request.filename());
            task.setContentType(request.contentType());
            task.setSize(request.size());
            task.setChunkSize(request.chunkSize());
            task.setTotalChunks(request.totalChunks());
            task.setSha256(sha256);
            task.setStatus(UploadTask.UPLOADING);
            task.setUploadedChunks(new ArrayList<>());
            store.writeTask(task);
            log.info("[file-upload] 分片任务 uploadId={} chunks={}", task.getUploadId(), task.getTotalChunks());
            return new ChunkInitResult(false, task.getUploadId(), null, sha256, List.of());
        }
    }

    /**
     * 断点查询。未知 uploadId 返回 404，不会新建任务。
     *
     * @param uploadId 任务号
     * @return 已传和缺失的序号
     */
    public ChunkProgress progress(String uploadId) {
        guard.checkId(uploadId, "上传任务");
        UploadTask task = requireTask(uploadId);
        return toProgress(task);
    }

    /**
     * 上传一片。序号可以乱序。同一序号再次上传会覆盖旧内容。
     * <p>任务已经 COMPLETED 时拒绝。合并是终态，不能把新字节写进已经登记哈希的文件。</p>
     *
     * @param uploadId 任务号
     * @param index    从 0 开始，必须小于 totalChunks
     * @param body     这一片的原始字节，Content-Type 应为 application/octet-stream
     * @return 更新后的进度
     */
    public ChunkProgress uploadChunk(String uploadId, int index, byte[] body) {
        guard.checkId(uploadId, "上传任务");
        if (body == null || body.length == 0) {
            throw new FileUploadException(FileUploadErrorCode.CHUNK_INVALID, "分片内容为空");
        }
        synchronized (store) {
            UploadTask task = requireTask(uploadId);
            if (UploadTask.COMPLETED.equals(task.getStatus())) {
                throw new FileUploadException(FileUploadErrorCode.UPLOAD_STATE, "任务已合并，不能再上传分片");
            }
            if (index < 0 || index >= task.getTotalChunks()) {
                throw new FileUploadException(FileUploadErrorCode.CHUNK_INVALID,
                        "分片序号越界: " + index + "，合法范围 0.." + (task.getTotalChunks() - 1));
            }
            int expectedLength = expectedLength(task, index);
            if (body.length != expectedLength) {
                throw new FileUploadException(FileUploadErrorCode.CHUNK_INVALID,
                        "分片 " + index + " 长度应为 " + expectedLength + "，实际 " + body.length);
            }
            if (body.length > properties.getMaxChunkBytes()) {
                throw new FileUploadException(FileUploadErrorCode.TOO_LARGE, "分片超过单片上限");
            }
            store.writeChunk(uploadId, index, body);
            if (!task.getUploadedChunks().contains(index)) {
                task.getUploadedChunks().add(index);
                task.getUploadedChunks().sort(Integer::compareTo);
            }
            store.writeTask(task);
            log.info("[file-upload] 收到分片 uploadId={} index={}/{}", uploadId, index, task.getTotalChunks());
            return toProgress(task);
        }
    }

    /**
     * 按序号拼接、校验哈希和魔数，然后落入与简单上传相同的存储。
     * <p>
     * 哈希不一致时不删除已上传分片，客户端可以只重传坏掉的那一片再合并。
     * 若合并前发现相同哈希已经被别的请求写入（两个任务同时传完），本次不再写第二份字节。
     * </p>
     *
     * @param uploadId 任务号
     * @return 可下载的文件
     */
    public StoredFile merge(String uploadId) {
        guard.checkId(uploadId, "上传任务");
        synchronized (store) {
            UploadTask task = requireTask(uploadId);
            if (UploadTask.COMPLETED.equals(task.getStatus())) {
                StoredFile done = store.readMeta(task.getFileId());
                if (done == null) {
                    throw new FileUploadException(FileUploadErrorCode.NOT_FOUND, "任务已完成但文件已被删除");
                }
                log.info("[file-upload] 重复合并 uploadId={} fileId={}", uploadId, done.fileId());
                return done;
            }
            List<Integer> missing = missing(task);
            if (!missing.isEmpty()) {
                throw new FileUploadException(FileUploadErrorCode.INCOMPLETE, "仍缺分片: " + missing);
            }
            byte[] data = store.assemble(task);
            String actual = Sha256Hex.of(data);
            if (!actual.equals(task.getSha256())) {
                throw new FileUploadException(FileUploadErrorCode.HASH_MISMATCH,
                        "合并结果哈希与声明不符，分片仍保留，可重传后再次合并");
            }
            guard.checkMagic(task.getFilename(), data);
            StoredFile stored = simpleUploadService.saveBytes(task.getFilename(), task.getContentType(), data);
            task.setStatus(UploadTask.COMPLETED);
            task.setFileId(stored.fileId());
            store.writeTask(task);
            store.deleteChunks(uploadId);
            log.info("[file-upload] 合并完成 uploadId={} fileId={} instant={}",
                    uploadId, stored.fileId(), stored.instant());
            return stored;
        }
    }

    /**
     * 给测试确认合并后分片文件已删除，而进度 json 还在。
     *
     * @param uploadId 任务号
     * @param index    序号
     * @return 磁盘上是否还有这一片
     */
    public boolean chunkFileExists(String uploadId, int index) {
        return store.chunkFileExists(uploadId, index);
    }

    /**
     * 整除时结果就是 size/chunkSize，不会多 1。用整数上取整，避免浮点。
     *
     * @param size      总字节
     * @param chunkSize 片大小
     * @return 片数
     */
    static int expectedChunks(long size, int chunkSize) {
        return (int) ((size + chunkSize - 1) / chunkSize);
    }

    private static int expectedLength(UploadTask task, int index) {
        if (index < task.getTotalChunks() - 1) {
            return task.getChunkSize();
        }
        return (int) (task.getSize() - (long) task.getChunkSize() * (task.getTotalChunks() - 1));
    }

    private UploadTask requireTask(String uploadId) {
        UploadTask task = store.readTask(uploadId);
        if (task == null) {
            throw new FileUploadException(FileUploadErrorCode.NOT_FOUND, "上传任务不存在");
        }
        return task;
    }

    private static List<Integer> missing(UploadTask task) {
        List<Integer> missing = new ArrayList<>();
        for (int i = 0; i < task.getTotalChunks(); i++) {
            if (!task.getUploadedChunks().contains(i)) {
                missing.add(i);
            }
        }
        return missing;
    }

    private static ChunkProgress toProgress(UploadTask task) {
        return new ChunkProgress(
                task.getUploadId(),
                task.getStatus(),
                task.getTotalChunks(),
                List.copyOf(task.getUploadedChunks()),
                UploadTask.COMPLETED.equals(task.getStatus()) ? List.of() : missing(task),
                task.getFileId());
    }
}
