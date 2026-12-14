package com.xiesn.springboot.zklock.model;

/**
 * 总览接口里的一种锁。字段用中文语义，配方名保留 Curator 原文。
 *
 * @param kind      枚举名
 * @param recipe    Curator 类或方法
 * @param reentrant 重入
 * @param exclusion 独占还是共享
 * @param summary   差别
 */
public record ZkLockKindView(
        String kind,
        String recipe,
        String reentrant,
        String exclusion,
        String summary
) {
}
