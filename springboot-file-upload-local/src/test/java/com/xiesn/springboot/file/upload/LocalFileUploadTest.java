package com.xiesn.springboot.file.upload;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiesn.springboot.file.upload.model.InitUploadRequest;
import com.xiesn.springboot.file.upload.service.ChunkUploadService;
import com.xiesn.springboot.file.upload.support.Sha256Hex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 本地上传的对照用例。限额被收到 64 / 32 字节，这样超限用例不用造大文件。
 * <p>
 * 这里走 MockMvc，触发的是业务上限。Servlet 容器那一道在 {@link ServletUploadLimitTest}，
 * 因为 MockMvc 不会执行 Tomcat 的 multipart 大小检查。
 * </p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class LocalFileUploadTest {

    private static final byte[] PNG = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01};
    private static final byte[] JPEG = new byte[]{
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9, 0x01, 0x02, 0x03, 0x04};
    private static final byte[] PDF = "%PDF-1.4\n".getBytes(StandardCharsets.US_ASCII);

    @TempDir
    static Path storage;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("demo.file.storage-dir", () -> storage.toAbsolutePath().toString());
        registry.add("demo.file.max-file-bytes", () -> "64");
        registry.add("demo.file.max-chunk-bytes", () -> "32");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ChunkUploadService chunkUploadService;

    /**
     * 总览能看到教学限额，而不是 yml 里的 5MB。说明测试配置已经盖住默认值。
     */
    @Test
    void overview_showsLimits() throws Exception {
        mockMvc.perform(get("/api/files/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.maxFileBytes").value(64))
                .andExpect(jsonPath("$.data.maxChunkBytes").value(32))
                .andExpect(jsonPath("$.data.allowedExtensions[0]").value("txt"));
    }

    /**
     * 普通上传再下载，字节必须一致。中文文件名走 filename*，不能丢成问号。
     */
    @Test
    void simpleUpload_thenDownload_keepsBytesAndUtf8Name() throws Exception {
        byte[] body = "你好，本地上传".getBytes(StandardCharsets.UTF_8);
        String fileId = uploadOk("笔记.txt", "text/plain", body);

        mockMvc.perform(get("/api/files/{id}/meta", fileId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.filename").value("笔记.txt"))
                .andExpect(jsonPath("$.data.instant").value(false))
                .andExpect(jsonPath("$.data.sha256").value(Sha256Hex.of(body)));

        mockMvc.perform(get("/api/files/{id}", fileId))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("filename*=")))
                .andExpect(header().string("Content-Disposition", containsString("UTF-8")))
                .andExpect(content().bytes(body));
    }

    /**
     * 同一份字节再传一次应秒传：fileId 不变，instant=true。文件名仍是第一次的。
     */
    @Test
    void sameBytes_secondUpload_isInstant() throws Exception {
        byte[] body = "same-bytes-for-instant".getBytes(StandardCharsets.UTF_8);
        String first = uploadOk("first.txt", "text/plain", body);
        MvcResult second = mockMvc.perform(multipart("/api/files")
                        .file(new MockMultipartFile("file", "second.txt", "text/plain", body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("秒传命中，未再写入磁盘"))
                .andExpect(jsonPath("$.data.instant").value(true))
                .andExpect(jsonPath("$.data.fileId").value(first))
                .andExpect(jsonPath("$.data.filename").value("first.txt"))
                .andReturn();
        assertThat(second).isNotNull();

        mockMvc.perform(get("/api/files/instant").param("sha256", Sha256Hex.of(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fileId").value(first));
    }

    /**
     * 删除后下载是 404，哈希查询也是 404。任务记录不是文件还在的证据，这里没有任务，只验证索引被摘掉。
     */
    @Test
    void delete_removesBytesAndHash() throws Exception {
        byte[] body = "delete-this-body".getBytes(StandardCharsets.UTF_8);
        String fileId = uploadOk("gone.txt", "text/plain", body);
        mockMvc.perform(delete("/api/files/{id}", fileId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(get("/api/files/{id}", fileId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(16504));
        mockMvc.perform(get("/api/files/instant").param("sha256", Sha256Hex.of(body)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(16504));
    }

    /**
     * 路径、保留名、空文件、缺字段。这些都应在写盘前失败，存储根下不会出现客户端给的文件名。
     */
    @Test
    void illegalNames_andEmpty_areRejected() throws Exception {
        expectUploadError("../secret.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8), 400, 16501);
        expectUploadError("C:\\fakepath\\a.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8), 400, 16501);
        expectUploadError("CON.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8), 400, 16501);
        expectUploadError("a\u0000b.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8), 400, 16501);
        expectUploadError("%2e%2e.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8), 400, 16501);
        expectUploadError("note.txt", "text/plain", new byte[0], 400, 16509);
        mockMvc.perform(multipart("/api/files"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("file")));
        mockMvc.perform(get("/api/files/{id}", "not-a-uuid"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(16504));
        assertThat(Files.walk(storage).noneMatch(path -> path.getFileName().toString().equals("secret.txt"))).isTrue();
    }

    /**
     * 类型三道闸：扩展名、Content-Type、魔数。{@code a.exe.txt} 只看 txt，这是白名单缺口，要在用例里写明。
     * {@code image/jpg} 不是标准类型。带 charset 的 text/plain 应该通过。
     */
    @Test
    void typeRules_coverExtensionContentTypeAndMagic() throws Exception {
        expectUploadError("run.exe", "application/octet-stream", "x".getBytes(StandardCharsets.UTF_8), 400, 16502);
        expectUploadError("a.txt", "image/png", "hello".getBytes(StandardCharsets.UTF_8), 400, 16502);
        expectUploadError("photo.jpg", "image/jpg", JPEG, 400, 16502);
        expectUploadError("a.png", "image/png", "not-a-png".getBytes(StandardCharsets.UTF_8), 400, 16502);

        uploadOk("a.exe.txt", "text/plain", "still-text".getBytes(StandardCharsets.UTF_8));
        uploadOk("note.txt", "text/plain;charset=UTF-8", "charset-ok".getBytes(StandardCharsets.UTF_8));
        uploadOk("dot.png", "image/png", PNG);
        uploadOk("dot.jpg", "image/jpeg", JPEG);
        uploadOk("a.pdf", "application/pdf", PDF);
        byte[] zip = new byte[]{'P', 'K', 0x03, 0x04, 0, 0, 0, 0};
        uploadOk("a.zip", "application/zip", zip);
    }

    /**
     * 刚好 64 字节能进，65 字节被业务上限拒绝。文案里有 65 &gt; 64，用来和 Servlet 那道闸区分。
     */
    @Test
    void businessSizeLimit_isInclusiveAtMax() throws Exception {
        uploadOk("max.txt", "text/plain", "a".repeat(64).getBytes(StandardCharsets.US_ASCII));
        mockMvc.perform(multipart("/api/files")
                        .file(new MockMultipartFile("file", "over.txt", "text/plain",
                                "a".repeat(65).getBytes(StandardCharsets.US_ASCII))))
                .andExpect(status().is(413))
                .andExpect(jsonPath("$.code").value(16503))
                .andExpect(jsonPath("$.message", containsString("65 > 64")));
    }

    /**
     * 乱序分片、缺片、坏片重传、合并后进度仍能查到序号，但 .part 已删除。再次合并幂等。
     * 合并完成后再塞一片会被 409 拒绝。
     */
    @Test
    void chunks_resumeOutOfOrder_thenRepairHash_thenIdempotentMerge() throws Exception {
        byte[] body = "0123456789abcdefghij".getBytes(StandardCharsets.US_ASCII);
        assertThat(body).hasSize(20);
        String uploadId = initChunk("part.txt", body, 8, 3);

        putChunk(uploadId, 2, Arrays.copyOfRange(body, 16, 20));
        putChunk(uploadId, 0, Arrays.copyOfRange(body, 0, 8));
        mockMvc.perform(get("/api/files/chunks/{id}", uploadId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.uploadedChunks[0]").value(0))
                .andExpect(jsonPath("$.data.uploadedChunks[1]").value(2))
                .andExpect(jsonPath("$.data.missingChunks[0]").value(1))
                .andExpect(jsonPath("$.data.status").value("UPLOADING"));

        mockMvc.perform(post("/api/files/chunks/{id}/merge", uploadId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(16508))
                .andExpect(jsonPath("$.message", containsString("1")));

        byte[] badFirst = "XXXXXXXX".getBytes(StandardCharsets.US_ASCII);
        putChunk(uploadId, 1, Arrays.copyOfRange(body, 8, 16));
        putChunk(uploadId, 0, badFirst);
        mockMvc.perform(post("/api/files/chunks/{id}/merge", uploadId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(16506));
        assertThat(chunkUploadService.chunkFileExists(uploadId, 0)).isTrue();

        putChunk(uploadId, 0, Arrays.copyOfRange(body, 0, 8));
        String fileId = mergeOk(uploadId);
        mockMvc.perform(get("/api/files/{id}", fileId))
                .andExpect(content().bytes(body));
        assertThat(chunkUploadService.chunkFileExists(uploadId, 0)).isFalse();

        mockMvc.perform(get("/api/files/chunks/{id}", uploadId))
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.fileId").value(fileId))
                .andExpect(jsonPath("$.data.uploadedChunks[2]").value(2))
                .andExpect(jsonPath("$.data.missingChunks").isEmpty());

        mockMvc.perform(post("/api/files/chunks/{id}/merge", uploadId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fileId").value(fileId));

        mockMvc.perform(put("/api/files/chunks/{id}/{index}", uploadId, 0)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content(Arrays.copyOfRange(body, 0, 8)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(16507));
    }

    /**
     * 16 字节、片大小 8，只能是 2 片。多报 1 片会在 init 被拒绝，这是整除时最常见的 off-by-one。
     */
    @Test
    void exactDivision_rejectsExtraChunk() throws Exception {
        byte[] body = "0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
        mockMvc.perform(post("/api/files/chunks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new InitUploadRequest("even.txt", 16L, 8, 3, Sha256Hex.of(body), "text/plain"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(16505))
                .andExpect(jsonPath("$.message", containsString("应为 2")));

        String uploadId = initChunk("even.txt", body, 8, 2);
        putChunk(uploadId, 1, Arrays.copyOfRange(body, 8, 16));
        putChunk(uploadId, 0, Arrays.copyOfRange(body, 0, 8));
        String fileId = mergeOk(uploadId);
        mockMvc.perform(get("/api/files/{id}", fileId)).andExpect(content().bytes(body));
    }

    /**
     * 分片序号越界、非最后一片长度不对、片大小超过上限、声明哈希不是十六进制。
     */
    @Test
    void chunkBoundaries_areRejected() throws Exception {
        byte[] body = "01234567".getBytes(StandardCharsets.US_ASCII);
        String uploadId = initChunk("edge.txt", body, 8, 1);
        mockMvc.perform(put("/api/files/chunks/{id}/{index}", uploadId, 5)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(16505));
        mockMvc.perform(put("/api/files/chunks/{id}/{index}", uploadId, 0)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content("short".getBytes(StandardCharsets.US_ASCII)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(16505));

        mockMvc.perform(post("/api/files/chunks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new InitUploadRequest("big.txt", 40L, 33, 2, Sha256Hex.of(body), "text/plain"))))
                .andExpect(status().is(413))
                .andExpect(jsonPath("$.code").value(16503));

        mockMvc.perform(post("/api/files/chunks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(
                                new InitUploadRequest("bad.txt", 8L, 8, 1, "zzzz", "text/plain"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(16506));

        mockMvc.perform(get("/api/files/chunks/{id}", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(16504));
    }

    /**
     * 简单上传过的内容，分片 init 直接秒传，不再给 uploadId。
     * 哈希相同但长度不同则拒绝，避免把另一份内容挂到这条索引上。
     */
    @Test
    void chunkInit_hitsInstantOrRejectsSizeMismatch() throws Exception {
        byte[] body = "shared-with-chunks".getBytes(StandardCharsets.UTF_8);
        String fileId = uploadOk("shared.txt", "text/plain", body);

        mockMvc.perform(post("/api/files/chunks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(new InitUploadRequest(
                                "later.txt", (long) body.length, 8, 3,
                                Sha256Hex.of(body), "text/plain"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.instant").value(true))
                .andExpect(jsonPath("$.data.fileId").value(fileId))
                .andExpect(jsonPath("$.data.uploadId").doesNotExist());

        mockMvc.perform(post("/api/files/chunks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(new InitUploadRequest(
                                "later.txt", (long) body.length + 1, 8, 3, Sha256Hex.of(body), "text/plain"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(16506))
                .andExpect(jsonPath("$.message", containsString("长度不一致")));
    }

    /**
     * 扩展名是 png，但拼出来的字节不是 png。合并时才验魔数，分片先收下，失败后分片还在。
     */
    @Test
    void merge_rejectsMagicMismatch_andKeepsChunks() throws Exception {
        byte[] body = "notpng!!".getBytes(StandardCharsets.US_ASCII);
        String uploadId = initChunk("fake.png", "image/png", body, 8, 1);
        putChunk(uploadId, 0, body);
        mockMvc.perform(post("/api/files/chunks/{id}/merge", uploadId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(16502));
        assertThat(chunkUploadService.chunkFileExists(uploadId, 0)).isTrue();
    }

    /**
     * 删除已合并文件后，进度接口还能看到 fileId，但再合并会说明文件已经不在。
     * 进度不是存在性证明。
     */
    @Test
    void deleteAfterMerge_progressRemainsButFileIsGone() throws Exception {
        byte[] body = "01234567".getBytes(StandardCharsets.US_ASCII);
        String uploadId = initChunk("keep-task.txt", body, 8, 1);
        putChunk(uploadId, 0, body);
        String fileId = mergeOk(uploadId);
        mockMvc.perform(delete("/api/files/{id}", fileId)).andExpect(status().isOk());
        mockMvc.perform(get("/api/files/chunks/{id}", uploadId))
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.fileId").value(fileId));
        mockMvc.perform(post("/api/files/chunks/{id}/merge", uploadId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(16504));
    }

    private String uploadOk(String filename, String contentType, byte[] body) throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/files")
                        .file(new MockMultipartFile("file", filename, contentType, body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return read(result).path("data").path("fileId").asText();
    }

    private void expectUploadError(String filename, String contentType, byte[] body, int http, int code) throws Exception {
        mockMvc.perform(multipart("/api/files")
                        .file(new MockMultipartFile("file", filename, contentType, body)))
                .andExpect(status().is(http))
                .andExpect(jsonPath("$.code").value(code));
    }

    private String initChunk(String filename, byte[] body, int chunkSize, int totalChunks) throws Exception {
        return initChunk(filename, "text/plain", body, chunkSize, totalChunks);
    }

    private String initChunk(String filename, String contentType, byte[] body, int chunkSize, int totalChunks)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/api/files/chunks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(new InitUploadRequest(
                                filename, (long) body.length, chunkSize, totalChunks, Sha256Hex.of(body), contentType))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.instant").value(false))
                .andReturn();
        return read(result).path("data").path("uploadId").asText();
    }

    private void putChunk(String uploadId, int index, byte[] body) throws Exception {
        mockMvc.perform(put("/api/files/chunks/{id}/{index}", uploadId, index)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    private String mergeOk(String uploadId) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/files/chunks/{id}/merge", uploadId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return read(result).path("data").path("fileId").asText();
    }

    private JsonNode read(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
