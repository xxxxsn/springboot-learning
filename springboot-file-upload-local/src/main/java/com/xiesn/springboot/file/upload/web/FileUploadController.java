package com.xiesn.springboot.file.upload.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.file.upload.model.ChunkInitResult;
import com.xiesn.springboot.file.upload.model.ChunkProgress;
import com.xiesn.springboot.file.upload.model.InitUploadRequest;
import com.xiesn.springboot.file.upload.model.StoredFile;
import com.xiesn.springboot.file.upload.model.UploadOverview;
import com.xiesn.springboot.file.upload.service.ChunkUploadService;
import com.xiesn.springboot.file.upload.service.SimpleUploadService;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;

/**
 * 本地上传的 HTTP 入口。JSON 接口走统一 R；下载成功时直接回字节。
 * <p>
 * 下载失败仍然是 JSON（由异常处理器写），所以客户端不要把 Accept 锁死成
 * {@code application/octet-stream}，否则错误体可能写不出去。
 * </p>
 */
@RestController
@RequestMapping("/api/files")
public class FileUploadController {

    private final SimpleUploadService simpleUploadService;
    private final ChunkUploadService chunkUploadService;

    /**
     * @param simpleUploadService 整文件
     * @param chunkUploadService  分片
     */
    public FileUploadController(SimpleUploadService simpleUploadService, ChunkUploadService chunkUploadService) {
        this.simpleUploadService = simpleUploadService;
        this.chunkUploadService = chunkUploadService;
    }

    /**
     * 限额和案例清单。先看这个再点 api.http。
     *
     * @return 总览
     */
    @GetMapping("/overview")
    public R<UploadOverview> overview() {
        return R.ok(simpleUploadService.overview());
    }

    /**
     * 普通上传。字段名必须是 {@code file}。秒传命中时 message 会写明没有再写磁盘。
     *
     * @param file multipart 文件
     * @return 元数据
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<StoredFile> upload(@RequestPart("file") MultipartFile file) {
        StoredFile stored = simpleUploadService.upload(file);
        String message = stored.instant() ? "秒传命中，未再写入磁盘" : "上传完成";
        return R.ok(message, stored);
    }

    /**
     * 按哈希问能不能秒传。没有完成文件时是 404，不会创建分片任务。
     *
     * @param sha256 64 位十六进制
     * @return 已有文件，instant 恒为 true
     */
    @GetMapping("/instant")
    public R<StoredFile> instant(@RequestParam String sha256) {
        return R.ok("秒传命中，未再写入磁盘", simpleUploadService.findInstant(sha256));
    }

    /**
     * 元数据。fileId 不是 32 位十六进制时按不存在处理，避免把路径参数拼进磁盘。
     *
     * @param fileId 文件号
     * @return 元数据
     */
    @GetMapping("/{fileId}/meta")
    public R<StoredFile> meta(@PathVariable String fileId) {
        return R.ok(simpleUploadService.meta(fileId));
    }

    /**
     * 下载。Content-Disposition 使用 RFC 5987，中文文件名不会被变成问号。
     * <p>这里不设 produces。失败时异常处理器要写 JSON，锁死成字节流会冲突。</p>
     *
     * @param fileId 文件号
     * @return 文件字节
     */
    @GetMapping("/{fileId}")
    public ResponseEntity<byte[]> download(@PathVariable String fileId) {
        StoredFile meta = simpleUploadService.meta(fileId);
        byte[] data = simpleUploadService.download(fileId);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(meta.filename(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType(meta.contentType()))
                .contentLength(data.length)
                .body(data);
    }

    /**
     * 删除文件和哈希索引。任务 json 保留，所以进度接口仍可能看到旧 fileId，但下载会 404。
     *
     * @param fileId 文件号
     * @return 空数据
     */
    @DeleteMapping("/{fileId}")
    public R<Void> delete(@PathVariable String fileId) {
        simpleUploadService.delete(fileId);
        return R.ok("已删除", null);
    }

    /**
     * 初始化分片。哈希已存在且长度一致时 instant=true，没有 uploadId。
     *
     * @param request 文件名、长度、分片规格、声明哈希
     * @return 任务或秒传结果
     */
    @PostMapping("/chunks")
    public R<ChunkInitResult> init(@Valid @RequestBody InitUploadRequest request) {
        ChunkInitResult result = chunkUploadService.init(request);
        String message = result.instant() ? "秒传命中，未再写入磁盘" : "分片任务已创建";
        return R.ok(message, result);
    }

    /**
     * 查询已上传分片，供断点续传。看 missingChunks，不要默认从 0 重传。
     *
     * @param uploadId 任务号
     * @return 进度
     */
    @GetMapping("/chunks/{uploadId}")
    public R<ChunkProgress> progress(@PathVariable String uploadId) {
        return R.ok(chunkUploadService.progress(uploadId));
    }

    /**
     * 上传一片原始字节。序号可以乱序；同一序号再传会覆盖。
     *
     * @param uploadId 任务号
     * @param index    从 0 开始
     * @param body     分片正文
     * @return 更新后的进度
     */
    @PutMapping(value = "/chunks/{uploadId}/{index}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public R<ChunkProgress> chunk(@PathVariable String uploadId, @PathVariable int index, @RequestBody byte[] body) {
        return R.ok(chunkUploadService.uploadChunk(uploadId, index, body));
    }

    /**
     * 合并。缺片是 409；哈希不符是 400 且分片仍在；再次合并返回同一个文件。
     *
     * @param uploadId 任务号
     * @return 可下载文件
     */
    @PostMapping("/chunks/{uploadId}/merge")
    public R<StoredFile> merge(@PathVariable String uploadId) {
        StoredFile stored = chunkUploadService.merge(uploadId);
        String message = stored.instant() ? "秒传命中，未再写入磁盘" : "合并完成";
        return R.ok(message, stored);
    }
}
