package com.xiesn.springboot.file.minio.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.file.minio.model.CredentialProbe;
import com.xiesn.springboot.file.minio.model.DeleteResult;
import com.xiesn.springboot.file.minio.model.MinioOverview;
import com.xiesn.springboot.file.minio.model.ObjectStat;
import com.xiesn.springboot.file.minio.model.PresignResult;
import com.xiesn.springboot.file.minio.service.MinioDemoService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * MinIO 演示接口。对象键放在 {@code X-Object-Key} 或查询参数里，不放进路径，
 * 这样 {@code docs/a.txt} 里的斜杠不会被当成多段 URL。
 * <p>
 * 预签名 URL 的真正访问不经过本控制器：客户端拿 URL 后直接请求存储端点。
 * 过期和签名失败的 403 是存储返回的 XML，不是这里的 R。
 * </p>
 */
@RestController
@RequestMapping("/api/minio")
public class MinioDemoController {

    private final MinioDemoService minioDemoService;

    /**
     * @param minioDemoService 存储操作
     */
    public MinioDemoController(MinioDemoService minioDemoService) {
        this.minioDemoService = minioDemoService;
    }

    /**
     * 端点、桶、做不到的能力和可运行案例。没有 secret。
     *
     * @return 总览
     */
    @GetMapping("/overview")
    public R<MinioOverview> overview() {
        return R.ok(minioDemoService.overview());
    }

    /**
     * 上传。HTTP 正文固定是字节流；对象自己的类型放在 {@code X-Object-Content-Type}。
     * <p>不能占用 HTTP 的 Content-Type：那一头已经被 {@code application/octet-stream} 用来表示「正文是原始字节」。</p>
     *
     * @param objectKey   对象键
     * @param contentType 写入对象元数据的类型，可空
     * @param body        原始字节，空 body 会变成 0 字节对象
     * @return stat
     */
    @PutMapping(value = "/objects", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public R<ObjectStat> put(@RequestHeader("X-Object-Key") String objectKey,
                             @RequestHeader(value = "X-Object-Content-Type", required = false) String contentType,
                             @RequestBody(required = false) byte[] body) {
        return R.ok(minioDemoService.put(objectKey, body, contentType));
    }

    /**
     * 下载成功时是字节。不存在是 JSON 404。
     *
     * @param key 对象键
     * @return 内容
     */
    @GetMapping("/objects/content")
    public ResponseEntity<byte[]> content(@RequestParam String key) {
        ObjectStat stat = minioDemoService.stat(key);
        byte[] data = minioDemoService.get(key);
        MediaType type = MediaType.APPLICATION_OCTET_STREAM;
        if (stat.contentType() != null && !stat.contentType().isBlank()) {
            type = MediaType.parseMediaType(stat.contentType());
        }
        return ResponseEntity.ok().contentType(type).contentLength(data.length).body(data);
    }

    /**
     * @param key 对象键
     * @return stat
     */
    @GetMapping("/objects/stat")
    public R<ObjectStat> stat(@RequestParam String key) {
        return R.ok(minioDemoService.stat(key));
    }

    /**
     * 删除。不存在也成功，看 existedBefore。
     *
     * @param key 对象键
     * @return 删除结果
     */
    @DeleteMapping("/objects")
    public R<DeleteResult> delete(@RequestParam String key) {
        return R.ok(minioDemoService.delete(key));
    }

    /**
     * 生成预签名 URL。expirySeconds 省略时用配置默认值。
     *
     * @param key           对象键
     * @param method        GET、PUT 或 DELETE
     * @param expirySeconds 有效秒数，可空
     * @return URL
     */
    @PostMapping("/presign")
    public R<PresignResult> presign(@RequestParam String key,
                                    @RequestParam String method,
                                    @RequestParam(required = false) Integer expirySeconds) {
        return R.ok(minioDemoService.presign(key, method, expirySeconds));
    }

    /**
     * 固定用错误 secret 打一次 put，看存储拒不拒绝。
     *
     * @return 探测结果
     */
    @PostMapping("/cases/wrong-credentials")
    public R<CredentialProbe> wrongCredentials() {
        return R.ok(minioDemoService.wrongCredentials());
    }
}
