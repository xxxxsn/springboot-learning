package com.xiesn.springboot.file.upload;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Servlet 容器的 multipart 上限。MockMvc 不会走这道闸，所以这里起一个真实端口。
 * <p>
 * 业务上限故意放得比这次上传更大。200 字节会先撞上 100B 的容器限制，
 * 文案必须是「未进入业务大小校验」，不能是「65 &gt; 64」那种业务文案。
 * </p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ServletUploadLimitTest {

    @TempDir
    static Path storage;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("demo.file.storage-dir", () -> storage.toAbsolutePath().toString());
        registry.add("demo.file.max-file-bytes", () -> "10000");
        registry.add("spring.servlet.multipart.max-file-size", () -> "100B");
        registry.add("spring.servlet.multipart.max-request-size", () -> "100B");
    }

    @Autowired
    private TestRestTemplate restTemplate;

    /**
     * 容器拒绝时 HTTP 413，业务方法不会执行。
     */
    @Test
    void containerLimit_rejectsBeforeBusinessCheck() {
        byte[] body = "b".repeat(200).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        ByteArrayResource resource = new ByteArrayResource(body) {
            @Override
            public String getFilename() {
                return "big.txt";
            }
        };
        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("file", resource);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<String> response = restTemplate.exchange(
                "/api/files", HttpMethod.POST, new HttpEntity<>(parts, headers), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getBody()).contains("未进入业务大小校验");
        assertThat(response.getBody()).contains("16503");
    }
}
