package com.xiesn.springboot.file.minio.model;

import java.util.List;

/**
 * 学习总览。不返回 secret。
 *
 * @param mode           embedded 或 remote
 * @param endpoint       客户端实际使用的地址
 * @param bucket         桶名
 * @param region         签名区域
 * @param accessKey      教学 access key
 * @param substitute     embedded 时说明服务端不是 MinIO 进程
 * @param notReproduced  嵌入实现做不到、因此本模块没有做成可运行用例的能力
 * @param cases          可运行对照
 */
public record MinioOverview(
        String mode,
        String endpoint,
        String bucket,
        String region,
        String accessKey,
        String substitute,
        List<String> notReproduced,
        List<String> cases
) {
}
