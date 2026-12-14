package com.xiesn.springboot.zklock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Curator / ZooKeeper 分布式锁对照。
 * <p>推荐落地仍是清单 #96 的 Redis 锁。本模块把互斥、不可重入信号量和读写锁放在同一条 ZK 路径语义上比较。</p>
 */
@SpringBootApplication
public class DistributedLockZkApplication {

    /**
     * 应用入口。默认连进程内的 TestingServer。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(DistributedLockZkApplication.class, args);
    }
}
