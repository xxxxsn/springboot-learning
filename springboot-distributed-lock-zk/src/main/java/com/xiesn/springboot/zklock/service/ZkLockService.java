package com.xiesn.springboot.zklock.service;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.zklock.config.ZkLockProperties;
import com.xiesn.springboot.zklock.lock.ZkLockErrorCode;
import com.xiesn.springboot.zklock.lock.ZkLockFactory;
import com.xiesn.springboot.zklock.lock.ZkLockKind;
import com.xiesn.springboot.zklock.lock.ZkLockOps;
import com.xiesn.springboot.zklock.lock.ZkLockPaths;
import com.xiesn.springboot.zklock.model.ZkCriticalResult;
import com.xiesn.springboot.zklock.model.ZkLockCompareResult;
import com.xiesn.springboot.zklock.model.ZkLockKindView;
import com.xiesn.springboot.zklock.model.ZkLockOverview;
import org.apache.curator.framework.recipes.locks.InterProcessLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;

/**
 * 对外的两种动作：进一次临界区，或把四种配方跑一遍对照。
 */
@Service
public class ZkLockService {

    static final String REDIS_CONTRAST = "清单 #96 Redisson 用看门狗续租，锁是 Redis key。"
            + "本模块是 ZK 对照：锁是挂在会话上的临时顺序节点，进程消失后随 session 超时释放，没有单独的看门狗线程。"
            + "InterProcessMutex 按节点创建顺序排队。";

    private static final Logger log = LoggerFactory.getLogger(ZkLockService.class);

    private final ZkLockFactory locks;
    private final ZkLockCompare compare;
    private final ZkLockProperties properties;
    private final int port;

    /**
     * @param locks      配方工厂
     * @param compare    对照探针
     * @param properties 模式与路径
     * @param port       配置的服务端口
     */
    public ZkLockService(ZkLockFactory locks, ZkLockCompare compare, ZkLockProperties properties,
                         @Value("${server.port}") int port) {
        this.locks = locks;
        this.compare = compare;
        this.properties = properties;
        this.port = port;
    }

    /**
     * @return 连接状态和配方说明
     */
    public ZkLockOverview overview() {
        List<ZkLockKindView> kinds = Arrays.stream(ZkLockKind.values())
                .map(kind -> new ZkLockKindView(kind.name(), kind.getRecipe(), kind.getReentrant(),
                        kind.getExclusion(), kind.getSummary()))
                .toList();
        return new ZkLockOverview(
                port,
                properties.getMode().name(),
                locks.connectString(),
                locks.connected(),
                properties.getBasePath(),
                properties.getMode() == ZkLockProperties.Mode.EMBEDDED,
                REDIS_CONTRAST,
                kinds);
    }

    /**
     * 获取、可选重入、停留、释放。停留时间上限由请求校验卡住。
     *
     * @param kind     配方
     * @param resource 资源名
     * @param holder   调用方标识
     * @param waitMs   第一次等待
     * @param holdMs   临界区内停留
     * @param reenter  是否用同一把锁对象再获取一次
     * @return 是否拿到、是否重入
     */
    public ZkCriticalResult critical(ZkLockKind kind, String resource, String holder, long waitMs, long holdMs,
                                     boolean reenter) {
        String safe = ZkLockPaths.resource(resource);
        InterProcessLock lock = locks.open(kind, safe);
        String path = locks.lockPath(kind, safe);
        long start = System.nanoTime();
        boolean acquired = ZkLockOps.tryAcquire(lock, waitMs);
        long waitedMs = (System.nanoTime() - start) / 1_000_000L;
        if (!acquired) {
            log.info("[zk-lock] kind={} resource={} holder={} acquired=false waitedMs={}", kind, safe, holder, waitedMs);
            return new ZkCriticalResult(kind.name(), safe, holder, false, false, waitedMs, 0, path);
        }
        boolean reentered = false;
        int releases = 1;
        try {
            if (reenter) {
                reentered = ZkLockOps.tryAcquire(lock, Math.min(Math.max(waitMs, 200), 1_000));
                if (reentered && kind != ZkLockKind.SEMAPHORE_MUTEX) {
                    releases = 2;
                }
            }
            if (holdMs > 0) {
                Thread.sleep(holdMs);
            }
            log.info("[zk-lock] kind={} resource={} holder={} acquired=true waitedMs={} reentered={} path={}",
                    kind, safe, holder, waitedMs, reentered, path);
            return new ZkCriticalResult(kind.name(), safe, holder, true, reentered, waitedMs, holdMs, path);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ZkLockErrorCode.INTERRUPTED, "持锁等待被中断");
        } finally {
            ZkLockOps.releaseTimes(lock, releases);
        }
    }

    /**
     * @param resource 资源名
     * @return 四种配方的实测差别
     */
    public ZkLockCompareResult compare(String resource) {
        return compare.compare(ZkLockPaths.resource(resource));
    }
}
