package com.xiesn.springboot.file.upload.model;

import java.util.List;

/**
 * 给学习接口看的限额和案例清单。storageDir 是教学回显，生产接口不要返回服务器路径。
 *
 * @param maxFileBytes      业务单文件上限
 * @param maxChunkBytes     业务单分片上限
 * @param allowedExtensions 扩展名白名单
 * @param storageDir        当前存储根目录
 * @param cases             本模块覆盖的对照场景
 */
public record UploadOverview(
        long maxFileBytes,
        int maxChunkBytes,
        List<String> allowedExtensions,
        String storageDir,
        List<String> cases
) {
}
