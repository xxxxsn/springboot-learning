package com.xiesn.springboot.zklock.model;

import java.util.List;

/**
 * 启动后能直接看到的连接状态和四种锁的差别。
 *
 * @param port               模块端口
 * @param mode               embedded 或 external
 * @param connectString      实际连接串
 * @param connected          会话是否还在
 * @param basePath           锁路径前缀
 * @param embeddedServer     是否由本进程内嵌 ZooKeeper
 * @param contrastWithRedis  和清单 #96 的差别
 * @param kinds              四种配方
 */
public record ZkLockOverview(
        int port,
        String mode,
        String connectString,
        boolean connected,
        String basePath,
        boolean embeddedServer,
        String contrastWithRedis,
        List<ZkLockKindView> kinds
) {
}
