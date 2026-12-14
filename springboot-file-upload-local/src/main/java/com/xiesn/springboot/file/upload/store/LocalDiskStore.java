package com.xiesn.springboot.file.upload.store;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiesn.springboot.file.upload.config.LocalUploadProperties;
import com.xiesn.springboot.file.upload.error.FileUploadErrorCode;
import com.xiesn.springboot.file.upload.error.FileUploadException;
import com.xiesn.springboot.file.upload.model.StoredFile;
import com.xiesn.springboot.file.upload.model.UploadTask;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 磁盘布局。所有路径都从存储根目录解析，解析后必须仍在根目录里面。
 * <p>
 * <pre>
 * {storage}/
 *   objects/{fileId}/meta.json   原始文件名、类型、大小、哈希
 *   objects/{fileId}/data.bin    内容。文件名不出现在路径里
 *   hashes/{sha256}              内容是 fileId，秒传的索引
 *   uploads/{uploadId}/task.json 分片任务
 *   uploads/{uploadId}/chunks/{index}.part
 * </pre>
 * 调用方要在同一个监视器上串行化「读任务、改任务、写回」，本类自己不加锁。
 * </p>
 */
@Component
public class LocalDiskStore {

    private final Path root;
    private final ObjectMapper objectMapper;

    /**
     * @param properties   存储根目录
     * @param objectMapper 读写 json 元数据
     */
    public LocalDiskStore(LocalUploadProperties properties, ObjectMapper objectMapper) {
        this.root = properties.getStorageDir().toAbsolutePath().normalize();
        this.objectMapper = objectMapper;
    }

    /**
     * 启动时建好三个子目录。目录建在根里面，不接受外部传入的子路径。
     */
    @PostConstruct
    public void init() {
        try {
            Files.createDirectories(child("objects"));
            Files.createDirectories(child("hashes"));
            Files.createDirectories(child("uploads"));
        } catch (IOException ex) {
            throw new IllegalStateException("无法创建存储目录 " + root, ex);
        }
    }

    /**
     * @return 存储根的绝对路径，仅用于启动日志和教学总览
     */
    public Path root() {
        return root;
    }

    /**
     * 按哈希找已经合并完成的文件。未完成的分片任务不在这个索引里。
     *
     * @param sha256 小写哈希
     * @return 命中的元数据；索引指向的文件丢了则视为未命中
     */
    public Optional<StoredFile> findByHash(String sha256) {
        Path link = child("hashes", sha256);
        if (!Files.isRegularFile(link)) {
            return Optional.empty();
        }
        try {
            String fileId = Files.readString(link).trim();
            StoredFile stored = readMeta(fileId);
            if (stored == null) {
                Files.deleteIfExists(link);
                return Optional.empty();
            }
            return Optional.of(stored);
        } catch (IOException ex) {
            throw new IllegalStateException("读取哈希索引失败", ex);
        }
    }

    /**
     * @param fileId 32 位文件号
     * @return 元数据；目录不存在时返回 null
     */
    public StoredFile readMeta(String fileId) {
        Path meta = child("objects", fileId, "meta.json");
        if (!Files.isRegularFile(meta)) {
            return null;
        }
        try {
            return objectMapper.readValue(meta.toFile(), StoredFile.class);
        } catch (IOException ex) {
            throw new IllegalStateException("读取文件元数据失败", ex);
        }
    }

    /**
     * @param fileId 文件号
     * @return 文件内容
     */
    public byte[] readData(String fileId) {
        Path data = child("objects", fileId, "data.bin");
        if (!Files.isRegularFile(data)) {
            throw new FileUploadException(FileUploadErrorCode.NOT_FOUND, "文件不存在");
        }
        try {
            return Files.readAllBytes(data);
        } catch (IOException ex) {
            throw new IllegalStateException("读取文件内容失败", ex);
        }
    }

    /**
     * 写入一份新文件并登记哈希。调用前应已经确认哈希还没有被占用。
     *
     * @param stored 元数据，instant 会按 false 落盘
     * @param data   完整内容
     */
    public void writeNewFile(StoredFile stored, byte[] data) {
        try {
            Path dir = child("objects", stored.fileId());
            Files.createDirectories(dir);
            Files.write(dir.resolve("data.bin"), data);
            StoredFile persisted = new StoredFile(
                    stored.fileId(), stored.filename(), stored.contentType(),
                    stored.size(), stored.sha256(), false);
            objectMapper.writeValue(dir.resolve("meta.json").toFile(), persisted);
            Files.writeString(child("hashes", stored.sha256()), stored.fileId());
        } catch (IOException ex) {
            throw new IllegalStateException("写入文件失败", ex);
        }
    }

    /**
     * 删除文件和哈希索引。任务 json 故意留着，进度接口仍能看到曾经完成过。
     *
     * @param fileId 文件号
     * @return 删除前是否存在
     */
    public boolean deleteFile(String fileId) {
        StoredFile meta = readMeta(fileId);
        if (meta == null) {
            return false;
        }
        try {
            Files.deleteIfExists(child("hashes", meta.sha256()));
            deleteRecursively(child("objects", fileId));
            return true;
        } catch (IOException ex) {
            throw new IllegalStateException("删除文件失败", ex);
        }
    }

    /**
     * @param task 新任务或覆盖后的任务
     */
    public void writeTask(UploadTask task) {
        try {
            Path dir = child("uploads", task.getUploadId());
            Files.createDirectories(dir);
            objectMapper.writeValue(dir.resolve("task.json").toFile(), task);
        } catch (IOException ex) {
            throw new IllegalStateException("写入上传任务失败", ex);
        }
    }

    /**
     * @param uploadId 任务号
     * @return 任务；没有 json 时返回 null
     */
    public UploadTask readTask(String uploadId) {
        Path json = child("uploads", uploadId, "task.json");
        if (!Files.isRegularFile(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json.toFile(), UploadTask.class);
        } catch (IOException ex) {
            throw new IllegalStateException("读取上传任务失败", ex);
        }
    }

    /**
     * 覆盖写入一片。同一序号再传一次会替换内容，这是断点里「这一片传坏了再补」的前提。
     *
     * @param uploadId 任务号
     * @param index    从 0 开始
     * @param body     这一片的字节
     */
    public void writeChunk(String uploadId, int index, byte[] body) {
        try {
            Path dir = child("uploads", uploadId, "chunks");
            Files.createDirectories(dir);
            Files.write(dir.resolve(index + ".part"), body);
        } catch (IOException ex) {
            throw new IllegalStateException("写入分片失败", ex);
        }
    }

    /**
     * 按序号把分片拼成一个字节数组。调用前要确认每一片都在。
     *
     * @param task 上传中的任务
     * @return 拼接结果，长度应等于 task.size
     */
    public byte[] assemble(UploadTask task) {
        try {
            byte[] all = new byte[Math.toIntExact(task.getSize())];
            int offset = 0;
            for (int i = 0; i < task.getTotalChunks(); i++) {
                Path part = child("uploads", task.getUploadId(), "chunks", i + ".part");
                byte[] chunk = Files.readAllBytes(part);
                System.arraycopy(chunk, 0, all, offset, chunk.length);
                offset += chunk.length;
            }
            if (offset != all.length) {
                throw new FileUploadException(FileUploadErrorCode.CHUNK_INVALID, "分片拼接长度与声明不符");
            }
            return all;
        } catch (IOException ex) {
            throw new IllegalStateException("拼接分片失败", ex);
        }
    }

    /**
     * 合并成功后删掉分片文件，保留 task.json。
     *
     * @param uploadId 任务号
     */
    public void deleteChunks(String uploadId) {
        try {
            deleteRecursively(child("uploads", uploadId, "chunks"));
        } catch (IOException ex) {
            throw new IllegalStateException("清理分片失败", ex);
        }
    }

    private Path child(String... parts) {
        Path path = root;
        for (String part : parts) {
            if (part.indexOf('/') >= 0 || part.indexOf('\\') >= 0 || "..".equals(part)) {
                throw new FileUploadException(FileUploadErrorCode.ILLEGAL_NAME, "存储路径非法");
            }
            path = path.resolve(part).normalize();
        }
        if (!path.startsWith(root)) {
            throw new FileUploadException(FileUploadErrorCode.ILLEGAL_NAME, "存储路径越出根目录");
        }
        return path;
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    /**
     * 合并成功后分片文件会被删掉。测试用它确认「进度以 task.json 为准，而不是目录里还有没有 .part」。
     *
     * @param uploadId 任务号
     * @param index    分片序号
     * @return 分片文件是否还在
     */
    public boolean chunkFileExists(String uploadId, int index) {
        return Files.isRegularFile(child("uploads", uploadId, "chunks", index + ".part"));
    }
}
