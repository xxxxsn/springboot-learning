package com.xiesn.springboot.file.minio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 对着进程内 S3Proxy 跑 MinIO SDK。预签名的过期和权限是 HTTP 客户端直接打存储端点，不经过本服务。
 * <p>S3Proxy 不实现 bucket policy，所以没有「桶策略拒绝某个前缀」这种用例。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class MinioDemoTest {

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    /**
     * 总览要标明这是嵌入的 S3Proxy，并且没有把 secret 带出来。
     */
    @Test
    void overview_describesEmbeddedSubstitute() throws Exception {
        mockMvc.perform(get("/api/minio/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mode").value("embedded"))
                .andExpect(jsonPath("$.data.bucket").value("learning-demo"))
                .andExpect(jsonPath("$.data.accessKey").value("local-identity"))
                .andExpect(jsonPath("$.data.substitute", containsString("S3Proxy")))
                .andExpect(jsonPath("$.data.notReproduced[0]", containsString("bucket policy")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("local-credential"))));
    }

    /**
     * 上传、下载、同键覆盖、带前缀的键、中文键。前缀不是本地目录。
     */
    @Test
    void putGet_overwriteAndPrefix() throws Exception {
        byte[] first = "version-one".getBytes(StandardCharsets.UTF_8);
        byte[] second = "version-two".getBytes(StandardCharsets.UTF_8);
        putOk("notes/plain.txt", "text/plain", first);
        mockMvc.perform(get("/api/minio/objects/content").param("key", "notes/plain.txt"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(first));
        putOk("notes/plain.txt", "text/plain", second);
        mockMvc.perform(get("/api/minio/objects/content").param("key", "notes/plain.txt"))
                .andExpect(content().bytes(second));

        byte[] cn = "中文对象".getBytes(StandardCharsets.UTF_8);
        putOk("目录/笔记.txt", "text/plain", cn);
        mockMvc.perform(get("/api/minio/objects/content").param("key", "目录/笔记.txt"))
                .andExpect(content().bytes(cn));
        mockMvc.perform(get("/api/minio/objects/stat").param("key", "目录/笔记.txt"))
                .andExpect(jsonPath("$.data.size").value(cn.length));
    }

    /**
     * 空对象合法。删除缺失键成功且 existedBefore=false；删过一次再删仍成功。
     */
    @Test
    void emptyObject_andIdempotentDelete() throws Exception {
        putOk("empty.bin", "application/octet-stream", new byte[0]);
        mockMvc.perform(get("/api/minio/objects/stat").param("key", "empty.bin"))
                .andExpect(jsonPath("$.data.size").value(0));
        mockMvc.perform(get("/api/minio/objects/content").param("key", "empty.bin"))
                .andExpect(content().bytes(new byte[0]));

        mockMvc.perform(delete("/api/minio/objects").param("key", "empty.bin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.existedBefore").value(true))
                .andExpect(jsonPath("$.data.removed").value(true));
        mockMvc.perform(get("/api/minio/objects/content").param("key", "empty.bin"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(16604));
        mockMvc.perform(delete("/api/minio/objects").param("key", "empty.bin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.existedBefore").value(false))
                .andExpect(jsonPath("$.data.removed").value(true));
    }

    /**
     * 非法对象键：绝对形式、反斜杠、..、空段。
     */
    @Test
    void illegalKeys_areRejected() throws Exception {
        expectPut(400, 16601, "../secret.txt", "x".getBytes(StandardCharsets.UTF_8));
        expectPut(400, 16601, "/abs.txt", "x".getBytes(StandardCharsets.UTF_8));
        expectPut(400, 16601, "a\\b.txt", "x".getBytes(StandardCharsets.UTF_8));
        expectPut(400, 16601, "foo//bar.txt", "x".getBytes(StandardCharsets.UTF_8));
        expectPut(400, 16601, "foo/../bar.txt", "x".getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 预签名 GET 不带 Authorization 就能读到字节。预签名 PUT 写进去之后，SDK 下载得到的是 PUT 的内容。
     * 预签名 DELETE 之后再下载是 404。
     */
    @Test
    void presign_getPutAndDelete() throws Exception {
        byte[] original = "presign-body".getBytes(StandardCharsets.UTF_8);
        putOk("pre/get.txt", "text/plain", original);
        String getUrl = presign("pre/get.txt", "GET", 120);
        HttpResponse<byte[]> got = http.send(HttpRequest.newBuilder(URI.create(getUrl)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(got.statusCode()).isEqualTo(200);
        assertThat(got.body()).isEqualTo(original);

        byte[] uploaded = "from-presigned-put".getBytes(StandardCharsets.UTF_8);
        String putUrl = presign("pre/put.txt", "PUT", 120);
        HttpResponse<String> put = http.send(HttpRequest.newBuilder(URI.create(putUrl))
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(uploaded))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(put.statusCode()).isBetween(200, 299);
        mockMvc.perform(get("/api/minio/objects/content").param("key", "pre/put.txt"))
                .andExpect(content().bytes(uploaded));

        String deleteUrl = presign("pre/put.txt", "DELETE", 120);
        HttpResponse<String> deleted = http.send(HttpRequest.newBuilder(URI.create(deleteUrl)).DELETE().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(deleted.statusCode()).isBetween(200, 299);
        mockMvc.perform(get("/api/minio/objects/content").param("key", "pre/put.txt"))
                .andExpect(status().isNotFound());
    }

    /**
     * 权限和过期都由存储校验签名，不经过本服务。
     * 1 秒有效期睡 2.5 秒后再访问，应看到过期；GET 的 URL 不能拿去 PUT；改签名或改对象键也是 403。
     * 不带查询串直接 GET 同样被拒绝。
     */
    @Test
    void presign_expiryMethodTamperAndAnonymous() throws Exception {
        byte[] body = "guarded".getBytes(StandardCharsets.UTF_8);
        putOk("guard/a.txt", "text/plain", body);
        putOk("guard/b.txt", "text/plain", "other".getBytes(StandardCharsets.UTF_8));

        String shortUrl = presign("guard/a.txt", "GET", 1);
        Thread.sleep(2500);
        HttpResponse<String> expired = http.send(HttpRequest.newBuilder(URI.create(shortUrl)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(expired.statusCode()).isEqualTo(403);
        assertThat(expired.body().toLowerCase()).contains("expir");

        String getUrl = presign("guard/a.txt", "GET", 120);
        HttpResponse<String> wrongMethod = http.send(HttpRequest.newBuilder(URI.create(getUrl))
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(wrongMethod.statusCode()).isEqualTo(403);

        String tampered = tamperSignature(getUrl);
        HttpResponse<String> badSig = http.send(HttpRequest.newBuilder(URI.create(tampered)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(badSig.statusCode()).isEqualTo(403);

        String otherKey = getUrl.replace("/guard/a.txt", "/guard/b.txt");
        HttpResponse<String> wrongKey = http.send(HttpRequest.newBuilder(URI.create(otherKey)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(wrongKey.statusCode()).isEqualTo(403);

        JsonNode overview = read(mockMvc.perform(get("/api/minio/overview")).andReturn());
        String endpoint = overview.path("data").path("endpoint").asText();
        HttpResponse<String> anonymous = http.send(HttpRequest.newBuilder(
                        URI.create(endpoint + "/learning-demo/guard/a.txt")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(anonymous.statusCode()).isEqualTo(403);
    }

    /**
     * 有效期 0 和超过 7 天在本服务就拒绝，不会发出一个必然失败的 URL。方法名不对也一样。
     */
    @Test
    void presign_rejectsOutOfRangeExpiryAndMethod() throws Exception {
        mockMvc.perform(post("/api/minio/presign").param("key", "a.txt").param("method", "GET").param("expirySeconds", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(16602));
        int tooLong = 7 * 24 * 60 * 60 + 1;
        mockMvc.perform(post("/api/minio/presign").param("key", "a.txt").param("method", "GET")
                        .param("expirySeconds", Integer.toString(tooLong)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(16602));
        mockMvc.perform(post("/api/minio/presign").param("key", "a.txt").param("method", "POST").param("expirySeconds", "60"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(16602));
    }

    /**
     * 错误 secret 不能写入。错误码由存储返回，测试只要求被拒绝且不是空原因。
     */
    @Test
    void wrongCredentials_areRejected() throws Exception {
        mockMvc.perform(post("/api/minio/cases/wrong-credentials"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accepted").value(false))
                .andExpect(jsonPath("$.data.code", containsString("Signature")));
    }

    private void putOk(String key, String contentType, byte[] body) throws Exception {
        mockMvc.perform(put("/api/minio/objects")
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-Object-Key", key)
                        .header("X-Object-Content-Type", contentType)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.objectKey").value(key))
                .andExpect(jsonPath("$.data.size").value(body.length));
    }

    private void expectPut(int httpStatus, int code, String key, byte[] body) throws Exception {
        mockMvc.perform(put("/api/minio/objects")
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-Object-Key", key)
                        .content(body))
                .andExpect(status().is(httpStatus))
                .andExpect(jsonPath("$.code").value(code));
    }

    private String presign(String key, String method, int expiry) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/minio/presign")
                        .param("key", key)
                        .param("method", method)
                        .param("expirySeconds", Integer.toString(expiry)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.method").value(method))
                .andReturn();
        return read(result).path("data").path("url").asText();
    }

    private static String tamperSignature(String url) {
        String marker = "X-Amz-Signature=";
        int start = url.indexOf(marker);
        assertThat(start).isGreaterThan(0);
        int valueStart = start + marker.length();
        int valueEnd = url.indexOf('&', valueStart);
        if (valueEnd < 0) {
            valueEnd = url.length();
        }
        char last = url.charAt(valueEnd - 1);
        char flipped = last == 'a' ? 'b' : 'a';
        return url.substring(0, valueEnd - 1) + flipped + url.substring(valueEnd);
    }

    private JsonNode read(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
