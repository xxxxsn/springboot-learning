package com.xiesn.springboot.zklock.lock;

import com.xiesn.springboot.common.exception.BusinessException;
import org.apache.curator.framework.recipes.locks.InterProcessLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.TimeUnit;

/**
 * 获取和释放的统一出口，避免各对照方法各自吞掉中断标记。
 */
public final class ZkLockOps {

    public static final long ACQUIRE_MS = 10_000L;
    public static final long BLOCKED_MS = 1_000L;

    private static final Logger log = LoggerFactory.getLogger(ZkLockOps.class);

    private ZkLockOps() {
    }

    /**
     * 在给定时间内尝试获取。超时返回 false，不抛业务异常。
     *
     * @param lock   锁对象
     * @param waitMs 最长等待
     * @return 是否拿到
     */
    public static boolean tryAcquire(InterProcessLock lock, long waitMs) {
        try {
            return lock.acquire(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ZkLockErrorCode.INTERRUPTED, "等待锁被中断");
        } catch (Exception ex) {
            log.warn("[zk-lock] acquire failed", ex);
            throw new BusinessException(ZkLockErrorCode.LOCK_FAILED, "获取锁失败");
        }
    }

    /**
     * 按获取次数释放。次数来自本线程对同一把锁对象的成功 acquire。
     *
     * @param lock  锁对象
     * @param times 需要释放的次数，0 表示当前没有持有
     */
    public static void releaseTimes(InterProcessLock lock, int times) {
        try {
            for (int i = 0; i < times; i++) {
                lock.release();
            }
        } catch (Exception ex) {
            log.error("[zk-lock] release failed", ex);
            throw new BusinessException(ZkLockErrorCode.LOCK_FAILED, "释放锁失败");
        }
    }
}
