package com.xiesn.springboot.file.storage.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.file.storage.model.DeleteView;
import com.xiesn.springboot.file.storage.model.StorageOverview;
import com.xiesn.springboot.file.storage.model.StoredView;
import com.xiesn.springboot.file.storage.service.StorageDemoService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * x-file-storage 的 HTTP 入口。下载成功时是字节；失败是 JSON。
 * <p>
 * local-plus 还注册了 {@code /file/**}，那是框架的静态访问，不经过这个控制器。
 * 两条路都能读到同一份字节：本接口按 URL 调 {@code download()}，浏览器按 path-patterns 直接拿文件。
 * </p>
 */
@RestController
@RequestMapping("/api/storage")
public class StorageDemoController {

    private final StorageDemoService storageDemoService;

    /**
     * @param storageDemoService 存储操作
     */
    public StorageDemoController(StorageDemoService storageDemoService) {
        this.storageDemoService = storageDemoService;
    }

    /**
     * @return 平台和案例
     */
    @GetMapping("/overview")
    public R<StorageOverview> overview() {
        return R.ok(storageDemoService.overview());
    }

    /**
     * 上传。platform、path、saveFilename 都可省略。
     *
     * @param file         字段名 file
     * @param platform     平台标识
     * @param path         相对目录，要以 / 结尾
     * @param saveFilename 指定保存名
     * @return 文件视图，里面的 url 用来下载和删除
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<StoredView> upload(@RequestPart("file") MultipartFile file,
                                @RequestParam(required = false) String platform,
                                @RequestParam(required = false) String path,
                                @RequestParam(required = false) String saveFilename) {
        return R.ok(storageDemoService.upload(file, platform, path, saveFilename));
    }

    /**
     * 按 URL 下载。URL 来自上传响应，不要自己用服务器绝对路径拼。
     *
     * @param url 上传结果的 url
     * @return 字节
     */
    @GetMapping("/download")
    public ResponseEntity<byte[]> download(@RequestParam String url) {
        byte[] data = storageDemoService.download(url);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(data.length)
                .body(data);
    }

    /**
     * @param url 上传结果的 url
     * @return 是否还能找到
     */
    @GetMapping("/exists")
    public R<Boolean> exists(@RequestParam String url) {
        return R.ok(storageDemoService.exists(url));
    }

    /**
     * @param url 上传结果的 url
     * @return 删除结果
     */
    @DeleteMapping
    public R<DeleteView> delete(@RequestParam String url) {
        return R.ok(storageDemoService.delete(url));
    }
}
