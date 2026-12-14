package com.xiesn.springboot.file.minio.service;

import com.xiesn.springboot.file.minio.config.MinioDemoProperties;
import com.xiesn.springboot.file.minio.config.MinioEndpoint;
import com.xiesn.springboot.file.minio.error.MinioDemoErrorCode;
import com.xiesn.springboot.file.minio.error.MinioDemoException;
import com.xiesn.springboot.file.minio.model.CredentialProbe;
import com.xiesn.springboot.file.minio.model.DeleteResult;
import com.xiesn.springboot.file.minio.model.MinioOverview;
import com.xiesn.springboot.file.minio.model.ObjectStat;
import com.xiesn.springboot.file.minio.model.PresignResult;
import com.xiesn.springboot.file.minio.support.ObjectKeys;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.Http;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 用 MinIO Java SDK 9.0.4 做上传、下载、删除和预签名。
 * <p>
 * 方法名和参数形状对齐官方 examples：{@code PutObject}、{@code GetObject}、{@code RemoveObject}、
 * {@code GetPresignedObjectUrl}。预签名用 {@code .expiry(秒)}，范围 1 秒到 7 天。
 * </p>
 * <p>
 * 易误解：
 * </p>
 * <ul>
 *   <li>0 字节对象是合法的。这和 #165 拒绝空文件不同，S3 允许空对象。</li>
 *   <li>同名再 put 是覆盖，不是版本。embedded 的 S3Proxy 不做对象版本。</li>
 *   <li>删除不存在的键不会失败。</li>
 *   <li>预签名 URL 自己带着签名，不要再加 Authorization，也不要改查询串。</li>
 * </ul>
 */
@Service
public class MinioDemoService {

    /** 与官方 expiry 上限一致：7 天。再大会被服务端拒绝，即使客户端拼得出 URL。 */
    public static final int MAX_EXPIRY_SECONDS = 7 * 24 * 60 * 60;

    private static final Logger log = LoggerFactory.getLogger(MinioDemoService.class);

    private final MinioClient minioClient;
    private final MinioDemoProperties properties;
    private final MinioEndpoint endpoint;

    /**
     * @param minioClient 已指向 embedded 或 remote 的客户端
     * @param properties  桶和默认有效期
     * @param endpoint    实际端点
     */
    public MinioDemoService(MinioClient minioClient, MinioDemoProperties properties, MinioEndpoint endpoint) {
        this.minioClient = minioClient;
        this.properties = properties;
        this.endpoint = endpoint;
    }

    /**
     * 启动时保证桶存在。官方示例是先 bucketExists 再 makeBucket。
     */
    public void ensureBucket() {
        try {
            String bucket = properties.getBucket();
            boolean found = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!found) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                log.info("[minio] 已创建桶 {}", bucket);
            }
            log.info("[minio] 就绪 mode={} endpoint={} bucket={}", endpoint.mode(), endpoint.endpoint(), bucket);
        } catch (Exception ex) {
            throw storage(ex);
        }
    }

    /**
     * @return 不含 secret 的总览
     */
    public MinioOverview overview() {
        return new MinioOverview(
                endpoint.mode(),
                endpoint.endpoint(),
                properties.getBucket(),
                properties.getRegion(),
                properties.getAccessKey(),
                "embedded".equals(endpoint.mode())
                        ? "进程内 S3Proxy 4.3（transient 内存后端），API 兼容 S3，不是 MinIO 服务端"
                        : "外部 MinIO 或其它 S3 兼容端点",
                List.of("bucket policy（S3Proxy 官方限制不做）", "对象锁 / 合规保留", "多可用区"),
                List.of(
                        "put 后 get，字节一致；再 put 同名键会覆盖",
                        "0 字节对象可以存在",
                        "带前缀的键 docs/a.txt 不是本地目录",
                        "删除不存在的键仍然成功",
                        "预签名 GET / PUT / DELETE 不带 Authorization 就能访问",
                        "过期、篡改签名、用错 HTTP 方法、换一个对象键，都会 403",
                        "不带查询串直接 GET 对象是 403",
                        "错误 secret 的 SDK 调用被拒绝"
                ));
    }

    /**
     * 上传或覆盖。{@code data(bytes, length)} 对应官方 PutObject 示例，长度已知，不走分片流。
     *
     * @param objectKey   对象键
     * @param body        允许 null 或空数组，会写成 0 字节对象
     * @param contentType 为空时按 application/octet-stream
     * @return stat
     */
    public ObjectStat put(String objectKey, byte[] body, String contentType) {
        String key = ObjectKeys.check(objectKey);
        byte[] data = body == null ? new byte[0] : body;
        String type = contentType == null || contentType.isBlank()
                ? "application/octet-stream" : contentType;
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", type);
        try {
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(key)
                    .data(data, data.length)
                    .headers(headers)
                    .build());
            log.info("[minio] put key={} bytes={}", key, data.length);
            return stat(key);
        } catch (MinioDemoException ex) {
            throw ex;
        } catch (Exception ex) {
            throw storage(ex);
        }
    }

    /**
     * 下载。不存在时 404，错误码 NoSuchKey 不会原样抛给调用方。
     *
     * @param objectKey 对象键
     * @return 内容，可能是空数组
     */
    public byte[] get(String objectKey) {
        String key = ObjectKeys.check(objectKey);
        try (InputStream in = minioClient.getObject(GetObjectArgs.builder()
                .bucket(properties.getBucket())
                .object(key)
                .build())) {
            return in.readAllBytes();
        } catch (ErrorResponseException ex) {
            if (isMissing(ex)) {
                throw new MinioDemoException(MinioDemoErrorCode.NOT_FOUND, "对象不存在: " + key);
            }
            throw storage(ex);
        } catch (MinioDemoException ex) {
            throw ex;
        } catch (Exception ex) {
            throw storage(ex);
        }
    }

    /**
     * @param objectKey 对象键
     * @return stat；不存在时 404
     */
    public ObjectStat stat(String objectKey) {
        String key = ObjectKeys.check(objectKey);
        try {
            StatObjectResponse stat = minioClient.statObject(StatObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(key)
                    .build());
            return new ObjectStat(key, stat.size(), stat.contentType(), stat.etag());
        } catch (ErrorResponseException ex) {
            if (isMissing(ex)) {
                throw new MinioDemoException(MinioDemoErrorCode.NOT_FOUND, "对象不存在: " + key);
            }
            throw storage(ex);
        } catch (MinioDemoException ex) {
            throw ex;
        } catch (Exception ex) {
            throw storage(ex);
        }
    }

    /**
     * 先 stat 再删，好让响应说明原先在不在。删除动作本身对缺失键不报错。
     *
     * @param objectKey 对象键
     * @return 删除结果
     */
    public DeleteResult delete(String objectKey) {
        String key = ObjectKeys.check(objectKey);
        boolean existed = exists(key);
        try {
            minioClient.removeObject(RemoveObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(key)
                    .build());
            log.info("[minio] delete key={} existedBefore={}", key, existed);
            return new DeleteResult(key, existed, true);
        } catch (Exception ex) {
            throw storage(ex);
        }
    }

    /**
     * 生成预签名 URL。方法只接受 GET、PUT、DELETE，和官方示例里的三种用法一致。
     * <p>expiry 小于 1 或大于 7 天时在这里拒绝，不会把一个服务端必然 403 的 URL 交给调用方。</p>
     *
     * @param objectKey     对象键
     * @param method        GET、PUT 或 DELETE
     * @param expirySeconds 有效秒数；null 时用配置默认值
     * @return URL
     */
    public PresignResult presign(String objectKey, String method, Integer expirySeconds) {
        String key = ObjectKeys.check(objectKey);
        int expiry = expirySeconds == null ? properties.getPresignExpirySeconds() : expirySeconds;
        if (expiry < 1 || expiry > MAX_EXPIRY_SECONDS) {
            throw new MinioDemoException(MinioDemoErrorCode.PRESIGN_INVALID,
                    "预签名有效期必须在 1 到 " + MAX_EXPIRY_SECONDS + " 秒之间，实际 " + expiry);
        }
        Http.Method httpMethod = switch (method == null ? "" : method.toUpperCase(Locale.ROOT)) {
            case "GET" -> Http.Method.GET;
            case "PUT" -> Http.Method.PUT;
            case "DELETE" -> Http.Method.DELETE;
            default -> throw new MinioDemoException(MinioDemoErrorCode.PRESIGN_INVALID,
                    "预签名方法只支持 GET、PUT、DELETE");
        };
        try {
            String url = minioClient.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                    .method(httpMethod)
                    .bucket(properties.getBucket())
                    .object(key)
                    .expiry(expiry)
                    .build());
            log.info("[minio] presign method={} key={} expirySeconds={}", httpMethod, key, expiry);
            return new PresignResult(httpMethod.name(), key, expiry, url);
        } catch (MinioDemoException ex) {
            throw ex;
        } catch (Exception ex) {
            throw storage(ex);
        }
    }

    /**
     * 用同一个 access key、错误的 secret 去 put。预期被存储拒绝。
     * <p>不接收调用方传入的密钥，避免把这个接口变成试密钥的入口。</p>
     *
     * @return accepted 应为 false，并带上 S3 错误码
     */
    public CredentialProbe wrongCredentials() {
        String key = "probe/wrong-credentials.txt";
        byte[] data = "nope".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try (MinioClient bad = MinioClient.builder()
                .endpoint(endpoint.endpoint())
                .credentials(properties.getAccessKey(), "wrong-secret")
                .region(properties.getRegion())
                .build()) {
            Map<String, String> headers = Map.of("Content-Type", "text/plain");
            bad.putObject(PutObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(key)
                    .data(data, data.length)
                    .headers(headers)
                    .build());
            log.warn("[minio] 错误密钥居然被接受了，这不符合预期");
            return new CredentialProbe(true, "OK");
        } catch (ErrorResponseException ex) {
            String code = ex.errorResponse().code();
            log.info("[minio] 错误密钥被拒绝 code={}", code);
            return new CredentialProbe(false, code);
        } catch (Exception ex) {
            log.info("[minio] 错误密钥调用失败 type={}", ex.getClass().getSimpleName());
            return new CredentialProbe(false, ex.getClass().getSimpleName());
        }
    }

    private boolean exists(String key) {
        try {
            minioClient.statObject(StatObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(key)
                    .build());
            return true;
        } catch (ErrorResponseException ex) {
            if (isMissing(ex)) {
                return false;
            }
            throw storage(ex);
        } catch (Exception ex) {
            throw storage(ex);
        }
    }

    private static boolean isMissing(ErrorResponseException ex) {
        String code = ex.errorResponse().code();
        return "NoSuchKey".equals(code) || "NoSuchObject".equals(code);
    }

    private MinioDemoException storage(Exception ex) {
        if (ex instanceof ErrorResponseException error) {
            log.warn("[minio] 存储错误 code={}", error.errorResponse().code());
            return new MinioDemoException(MinioDemoErrorCode.STORAGE_ERROR,
                    error.errorResponse().code() + ": " + error.errorResponse().message());
        }
        log.warn("[minio] 存储调用失败", ex);
        return new MinioDemoException(MinioDemoErrorCode.STORAGE_ERROR,
                ex.getClass().getSimpleName() + ": " + ex.getMessage());
    }
}
