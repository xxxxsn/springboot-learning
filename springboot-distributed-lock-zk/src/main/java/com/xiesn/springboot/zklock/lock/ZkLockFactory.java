package com.xiesn.springboot.zklock.lock;

import com.xiesn.springboot.zklock.config.ZkLockProperties;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.recipes.locks.InterProcessLock;
import org.apache.curator.framework.recipes.locks.InterProcessMutex;
import org.apache.curator.framework.recipes.locks.InterProcessReadWriteLock;
import org.apache.curator.framework.recipes.locks.InterProcessSemaphoreMutex;
import org.springframework.stereotype.Component;

/**
 * 按同一种资源名打开不同配方。读和写故意落在同一条路径上，否则两者互不相干。
 */
@Component
public class ZkLockFactory {

    private final CuratorFramework client;
    private final String basePath;

    /**
     * @param client     已连接的 Curator 客户端
     * @param properties 路径前缀
     */
    public ZkLockFactory(CuratorFramework client, ZkLockProperties properties) {
        this.client = client;
        this.basePath = properties.getBasePath();
    }

    /**
     * 打开一把新的锁对象。重入计数记在这个对象上，不要为了重入再 new 一把。
     *
     * @param kind     配方
     * @param resource 已校验的资源名
     * @return 尚未获取的锁
     */
    public InterProcessLock open(ZkLockKind kind, String resource) {
        String path = lockPath(kind, resource);
        return switch (kind) {
            case MUTEX -> new InterProcessMutex(client, path);
            case SEMAPHORE_MUTEX -> new InterProcessSemaphoreMutex(client, path);
            case READ -> new InterProcessReadWriteLock(client, path).readLock();
            case WRITE -> new InterProcessReadWriteLock(client, path).writeLock();
        };
    }

    /**
     * 读写锁必须成对拿，降级才看得到「当前线程已经持有写锁」。
     *
     * @param resource 已校验的资源名
     * @return 同一路径上的读锁和写锁
     */
    public InterProcessReadWriteLock readWrite(String resource) {
        return new InterProcessReadWriteLock(client, lockPath(ZkLockKind.READ, resource));
    }

    /**
     * @param kind     配方
     * @param resource 已校验的资源名
     * @return 这把锁在 ZK 上的父路径
     */
    public String lockPath(ZkLockKind kind, String resource) {
        String segment = switch (kind) {
            case MUTEX -> "mutex";
            case SEMAPHORE_MUTEX -> "semaphore-mutex";
            case READ, WRITE -> "read-write";
        };
        return basePath + "/" + segment + "/" + resource;
    }

    /**
     * @return 客户端当前是否还连着会话
     */
    public boolean connected() {
        return client.getZookeeperClient().isConnected();
    }

    /**
     * @return 实际连上的地址。嵌入式模式是随机端口，不是配置里的 2181
     */
    public String connectString() {
        return client.getZookeeperClient().getCurrentConnectionString();
    }
}
