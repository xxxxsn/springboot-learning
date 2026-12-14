package com.xiesn.springboot.file.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 两个本地平台的上传、下载、删除和切换。云平台只出现在总览的「未启用」列表里。
 */
@SpringBootTest
@AutoConfigureMockMvc
class StorageDemoTest {

    @TempDir
    static Path plusRoot;

    @TempDir
    static Path localRoot;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("demo.storage.plus-root", () -> plusRoot.toAbsolutePath() + "/");
        registry.add("demo.storage.local-root", () -> localRoot.toAbsolutePath() + "/");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    /**
     * 默认平台是 local-plus，local 也启用了。minio 和 aliyun 只是文档里的名字，不在 active 列表。
     */
    @Test
    void overview_listsLocalPlatformsOnly() throws Exception {
        mockMvc.perform(get("/api/storage/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.defaultPlatform").value("local-plus-1"))
                .andExpect(jsonPath("$.data.activePlatforms", hasItem("local-plus-1")))
                .andExpect(jsonPath("$.data.activePlatforms", hasItem("local-1")))
                .andExpect(jsonPath("$.data.documentedButDisabled", hasItem("minio-1")))
                .andExpect(jsonPath("$.data.documentedButDisabled", hasItem("aliyun-oss-1")));
    }

    /**
     * 默认平台上传后，按 URL 下载的字节一致，并且 /file/** 也能直接读到。
     * 生成的保存名不是原始文件名，磁盘文件在 plus 根目录里面。
     */
    @Test
    void defaultPlatform_uploadDownloadHttpAccessAndDelete() throws Exception {
        byte[] body = "plus-body".getBytes(StandardCharsets.UTF_8);
        JsonNode view = upload("note.txt", "text/plain", body, null, null, null);
        assertThat(view.path("platform").asText()).isEqualTo("local-plus-1");
        assertThat(view.path("filename").asText()).doesNotContain("note.txt");
        assertThat(view.path("originalFilename").asText()).isEqualTo("note.txt");
        String url = view.path("url").asText();

        mockMvc.perform(get("/api/storage/download").param("url", url))
                .andExpect(status().isOk())
                .andExpect(content().bytes(body));
        mockMvc.perform(get("/api/storage/exists").param("url", url))
                .andExpect(jsonPath("$.data").value(true));

        String httpPath = URI.create(url).getRawPath();
        mockMvc.perform(get(httpPath))
                .andExpect(status().isOk())
                .andExpect(content().bytes(body));

        assertThat(Files.walk(plusRoot).anyMatch(path -> path.getFileName().toString().equals(view.path("filename").asText())))
                .isTrue();

        mockMvc.perform(delete("/api/storage").param("url", url))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.existedBefore").value(true))
                .andExpect(jsonPath("$.data.deleted").value(true));
        mockMvc.perform(get("/api/storage/exists").param("url", url))
                .andExpect(jsonPath("$.data").value(false));
        mockMvc.perform(get("/api/storage/download").param("url", url))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(16703));
        mockMvc.perform(get(httpPath)).andExpect(status().isNotFound());
    }

    /**
     * 切到 local-1 后内容独立。删掉 plus 上的同名文件，local 上的还在。
     */
    @Test
    void twoPlatforms_areIsolated() throws Exception {
        byte[] plus = "AAA".getBytes(StandardCharsets.UTF_8);
        byte[] local = "BBB".getBytes(StandardCharsets.UTF_8);
        JsonNode plusView = upload("same.txt", "text/plain", plus, "local-plus-1", "demo/", "same.txt");
        JsonNode localView = upload("same.txt", "text/plain", local, "local-1", "demo/", "same.txt");
        assertThat(plusView.path("url").asText()).isNotEqualTo(localView.path("url").asText());

        mockMvc.perform(get("/api/storage/download").param("url", plusView.path("url").asText()))
                .andExpect(content().bytes(plus));
        mockMvc.perform(get("/api/storage/download").param("url", localView.path("url").asText()))
                .andExpect(content().bytes(local));

        mockMvc.perform(delete("/api/storage").param("url", plusView.path("url").asText()))
                .andExpect(jsonPath("$.data.deleted").value(true));
        mockMvc.perform(get("/api/storage/download").param("url", localView.path("url").asText()))
                .andExpect(content().bytes(local));
        assertThat(Files.walk(localRoot).anyMatch(path -> "same.txt".equals(path.getFileName().toString()))).isTrue();
    }

    /**
     * 同一平台、同一个 saveFilename，后一次覆盖前一次。URL 不变。
     */
    @Test
    void sameSaveFilename_overwrites() throws Exception {
        JsonNode first = upload("a.txt", "text/plain", "one".getBytes(StandardCharsets.UTF_8),
                "local-plus-1", "demo/", "fixed.txt");
        JsonNode second = upload("b.txt", "text/plain", "two".getBytes(StandardCharsets.UTF_8),
                "local-plus-1", "demo/", "fixed.txt");
        assertThat(second.path("url").asText()).isEqualTo(first.path("url").asText());
        mockMvc.perform(get("/api/storage/download").param("url", second.path("url").asText()))
                .andExpect(content().bytes("two".getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * 路径和类型。{@code ../} 不能当保存名；.exe 拒绝；未知平台失败；没有 file 字段是 400。
     * 拒绝之后两个根目录里都不会出现越界文件名。
     */
    @Test
    void rejectsPathTypeUnknownPlatformAndMissingPart() throws Exception {
        expectUpload(400, 16701, "../evil.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8), null, null, null);
        expectUpload(400, 16701, "ok.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8),
                null, null, "../x.txt");
        expectUpload(400, 16702, "run.exe", "application/octet-stream", "x".getBytes(StandardCharsets.UTF_8),
                null, null, null);
        expectUpload(400, 16705, "ok.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8),
                null, "../out/", null);
        expectUpload(400, 16704, "ok.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8),
                "no-such-cloud", "demo/", null);
        mockMvc.perform(multipart("/api/storage/upload"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("file")));
        expectUpload(400, 16701, "empty.txt", "text/plain", new byte[0], null, null, null);

        mockMvc.perform(delete("/api/storage").param("url", "http://127.0.0.1:8167/file/missing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.existedBefore").value(false))
                .andExpect(jsonPath("$.data.deleted").value(false));

        assertThat(Files.walk(plusRoot).noneMatch(path -> {
            String name = path.getFileName().toString();
            return "evil.txt".equals(name) || "x.txt".equals(name);
        })).isTrue();
    }

    private JsonNode upload(String filename, String contentType, byte[] body,
                            String platform, String path, String saveFilename) throws Exception {
        var request = multipart("/api/storage/upload")
                .file(new MockMultipartFile("file", filename, contentType, body));
        if (platform != null) {
            request.param("platform", platform);
        }
        if (path != null) {
            request.param("path", path);
        }
        if (saveFilename != null) {
            request.param("saveFilename", saveFilename);
        }
        MvcResult result = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private void expectUpload(int http, int code, String filename, String contentType, byte[] body,
                              String platform, String path, String saveFilename) throws Exception {
        var request = multipart("/api/storage/upload")
                .file(new MockMultipartFile("file", filename, contentType, body));
        if (platform != null) {
            request.param("platform", platform);
        }
        if (path != null) {
            request.param("path", path);
        }
        if (saveFilename != null) {
            request.param("saveFilename", saveFilename);
        }
        mockMvc.perform(request)
                .andExpect(status().is(http))
                .andExpect(jsonPath("$.code").value(code));
    }
}
