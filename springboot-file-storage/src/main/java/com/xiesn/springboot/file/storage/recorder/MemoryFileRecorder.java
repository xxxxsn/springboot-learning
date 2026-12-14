package com.xiesn.springboot.file.storage.recorder;

import org.dromara.x.file.storage.core.FileInfo;
import org.dromara.x.file.storage.core.recorder.FileRecorder;
import org.dromara.x.file.storage.core.upload.FilePartInfo;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存里的上传记录。官方文档里按 URL 下载、删除，前提是有 {@link FileRecorder} 能把 URL 变回 {@link FileInfo}。
 * <p>
 * 易误解：不实现这个接口时，{@code upload()} 仍然成功，但 {@code download(url)} / {@code delete(url)}
 * 找不到记录。生产应换成数据库实现，进程一重启这份 Map 就没了，磁盘上的文件还在，URL 却对不上。
 * </p>
 * <p>分片信息的两个方法是接口要求的。本模块不做手动分片，这两个方法只是空实现。</p>
 */
@Component
public class MemoryFileRecorder implements FileRecorder {

    private final ConcurrentHashMap<String, FileInfo> byUrl = new ConcurrentHashMap<>();

    /**
     * 上传成功后由框架调用。
     *
     * @param fileInfo 框架填好的文件信息
     * @return 始终 true，表示记录写上了
     */
    @Override
    public boolean save(FileInfo fileInfo) {
        byUrl.put(fileInfo.getUrl(), fileInfo);
        return true;
    }

    /**
     * 手动分片完成时框架会更新记录。本模块没有分片上传，仍按 URL 覆盖。
     *
     * @param fileInfo 新的文件信息
     */
    @Override
    public void update(FileInfo fileInfo) {
        byUrl.put(fileInfo.getUrl(), fileInfo);
    }

    /**
     * @param url 上传时返回的 url
     * @return 记录；没有则 null，框架会据此认为文件不在记录里
     */
    @Override
    public FileInfo getByUrl(String url) {
        return byUrl.get(url);
    }

    /**
     * @param url 上传时返回的 url
     * @return 是否真的删掉了一条记录
     */
    @Override
    public boolean delete(String url) {
        return byUrl.remove(url) != null;
    }

    /**
     * 接口要求。本模块不保存分片。
     *
     * @param filePartInfo 分片信息
     */
    @Override
    public void saveFilePart(FilePartInfo filePartInfo) {
        // 手动分片不在本模块演示范围内，见 #165。
    }

    /**
     * 接口要求。本模块没有分片记录可删。
     *
     * @param uploadId 分片任务号
     */
    @Override
    public void deleteFilePartByUploadId(String uploadId) {
        // 同上。
    }
}
