package com.xiesn.springboot.file.storage.service;

import com.xiesn.springboot.file.storage.error.StorageDemoErrorCode;
import com.xiesn.springboot.file.storage.error.StorageDemoException;
import com.xiesn.springboot.file.storage.model.DeleteView;
import com.xiesn.springboot.file.storage.model.StorageOverview;
import com.xiesn.springboot.file.storage.model.StoredView;
import com.xiesn.springboot.file.storage.support.StorageNames;
import org.dromara.x.file.storage.core.FileInfo;
import org.dromara.x.file.storage.core.FileStorageService;
import org.dromara.x.file.storage.core.exception.FileStorageRuntimeException;
import org.dromara.x.file.storage.core.platform.FileStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 包一层 x-file-storage 的上传、下载、删除和平台切换。
 * <p>
 * 调用形状来自 2.3.0 文档：{@code fileStorageService.of(file).setPlatform(...).setPath(...).upload()}，
 * 下载是 {@code download(url).bytes()}，删除和存在判断可以直接用 URL，因为本模块提供了 {@code FileRecorder}。
 * </p>
 * <p>
 * 易误解：
 * </p>
 * <ul>
 *   <li>不传 platform 时进 default-platform，这里是 local-plus-1，不是「所有平台各存一份」。</li>
 *   <li>两个平台的 URL 不同。删掉其中一个，另一个同名文件还在。</li>
 *   <li>同平台、同一个 saveFilename 再传一次，是磁盘覆盖。响应 URL 不变，内容变成后一次的。</li>
 * </ul>
 */
@Service
public class StorageDemoService {

    private static final Logger log = LoggerFactory.getLogger(StorageDemoService.class);

    private final FileStorageService fileStorageService;

    /**
     * @param fileStorageService 由 {@code @EnableFileStorage} 注册
     */
    public StorageDemoService(FileStorageService fileStorageService) {
        this.fileStorageService = fileStorageService;
    }

    /**
     * @return 默认平台、已启用平台、只写在注释里的云平台
     */
    public StorageOverview overview() {
        List<String> active = fileStorageService.getFileStorageList().stream()
                .map(FileStorage::getPlatform)
                .sorted()
                .toList();
        return new StorageOverview(
                fileStorageService.getProperties().getDefaultPlatform(),
                active,
                List.of("minio-1", "aliyun-oss-1"),
                List.of(
                        "默认平台 local-plus 上传、按 URL 下载、HTTP 路径直接访问、删除",
                        "setPlatform 切到 local，两份内容互不影响",
                        "同一平台指定相同 saveFilename 会覆盖",
                        "原始文件名或 saveFilename 含 ../ 时拒绝",
                        "扩展名 .exe 拒绝（库本身不拦，这是本模块加的）",
                        "不存在的 platform 失败",
                        "记录里没有的 URL，exists 为 false，删除不会误伤其它文件"
                ));
    }

    /**
     * 上传。platform 为空则用默认平台。path 为空则用 {@code demo/}。
     *
     * @param file         表单字段 file
     * @param platform     平台标识，可空
     * @param path         相对目录，可空
     * @param saveFilename 指定磁盘文件名，可空；空则由框架生成
     * @return 视图
     */
    public StoredView upload(MultipartFile file, String platform, String path, String saveFilename) {
        if (file == null || file.isEmpty()) {
            throw new StorageDemoException(StorageDemoErrorCode.ILLEGAL_NAME, "没有上传内容");
        }
        StorageNames.checkOriginalFilename(file.getOriginalFilename());
        String relative = (path == null || path.isBlank()) ? "demo/" : path;
        StorageNames.checkRelativePath(relative);
        if (saveFilename != null && !saveFilename.isBlank()) {
            StorageNames.checkSaveFilename(saveFilename);
        }
        try {
            var pretreatment = fileStorageService.of(file).setPath(relative);
            if (platform != null && !platform.isBlank()) {
                pretreatment.setPlatform(platform);
            }
            if (saveFilename != null && !saveFilename.isBlank()) {
                pretreatment.setSaveFilename(saveFilename);
            }
            FileInfo info = pretreatment.upload();
            if (info == null) {
                throw new StorageDemoException(StorageDemoErrorCode.UNKNOWN_PLATFORM, "上传没有返回文件信息");
            }
            log.info("[file-storage] 上传 platform={} path={} filename={} bytes={}",
                    info.getPlatform(), info.getPath(), info.getFilename(), info.getSize());
            return toView(info);
        } catch (FileStorageRuntimeException ex) {
            throw unknownPlatform(ex);
        }
    }

    /**
     * 按上传时返回的 URL 下载。记录不存在时 404，不会把 URL 当成本机绝对路径去读。
     *
     * @param url 上传结果里的 url
     * @return 字节
     */
    public byte[] download(String url) {
        requireUrl(url);
        if (!fileStorageService.exists(url)) {
            throw new StorageDemoException(StorageDemoErrorCode.NOT_FOUND, "记录中没有这个 URL");
        }
        try {
            return fileStorageService.download(url).bytes();
        } catch (FileStorageRuntimeException ex) {
            throw new StorageDemoException(StorageDemoErrorCode.NOT_FOUND, "下载失败: " + ex.getMessage());
        }
    }

    /**
     * @param url 上传结果里的 url
     * @return 记录和存储上是否还能找到
     */
    public boolean exists(String url) {
        requireUrl(url);
        return fileStorageService.exists(url);
    }

    /**
     * 只删除这个 URL 对应的那一份。另一个平台上的同名文件不受影响。
     *
     * @param url 上传结果里的 url
     * @return 删除前是否存在，以及框架是否报告删除成功
     */
    public DeleteView delete(String url) {
        requireUrl(url);
        boolean existed = fileStorageService.exists(url);
        if (!existed) {
            return new DeleteView(false, false);
        }
        boolean deleted = fileStorageService.delete(url);
        log.info("[file-storage] 删除 urlExistsBefore={} deleted={}", existed, deleted);
        return new DeleteView(true, deleted);
    }

    private static StoredView toView(FileInfo info) {
        return new StoredView(
                info.getUrl(),
                info.getPlatform(),
                info.getFilename(),
                info.getOriginalFilename(),
                info.getBasePath(),
                info.getPath(),
                info.getSize() == null ? 0L : info.getSize());
    }

    private static void requireUrl(String url) {
        if (url == null || url.isBlank()) {
            throw new StorageDemoException(StorageDemoErrorCode.NOT_FOUND, "url 为空");
        }
    }

    private static StorageDemoException unknownPlatform(FileStorageRuntimeException ex) {
        String message = ex.getMessage() == null ? "存储平台调用失败" : ex.getMessage();
        log.warn("[file-storage] 平台调用失败: {}", message);
        return new StorageDemoException(StorageDemoErrorCode.UNKNOWN_PLATFORM, message);
    }
}
