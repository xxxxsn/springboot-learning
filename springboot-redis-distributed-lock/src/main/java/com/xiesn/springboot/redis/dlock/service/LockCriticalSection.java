package com.xiesn.springboot.redis.dlock.service;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.redis.dlock.domain.OverlapReport;
import com.xiesn.springboot.redis.dlock.error.LockErrorCode;
import com.xiesn.springboot.redis.dlock.lock.RedisLockClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 用同一把锁包住一段停留，数临界区里最多同时有几个线程。
 * 计数发生在拿到锁之后、释放之前。放在外面会把「还在等锁」也算成重叠。
 */
@Service
public class LockCriticalSection {

    private static final Logger log = LoggerFactory.getLogger(LockCriticalSection.class);
    private static final int MAX_THREADS = 8;

    private final RedisLockClient lockClient;

    /**
     * @param lockClient 锁客户端
     */
    public LockCriticalSection(RedisLockClient lockClient) {
        this.lockClient = lockClient;
    }

    /**
     * 多个线程抢同一把锁。超时的线程不进入计数。
     *
     * @param key         业务 key
     * @param threads     线程数，1 到 8
     * @param waitMillis  每个线程最多等多久
     * @param leaseMillis 租约
     * @param watchdog    是否续期
     * @param holdMillis  临界区停留，0 到 2000。太长会占住测试和 HTTP 线程
     * @return 重叠报告
     */
    public OverlapReport concurrent(String key, int threads, long waitMillis, long leaseMillis, boolean watchdog,
                                    long holdMillis) {
        if (threads < 1 || threads > MAX_THREADS) {
            throw new BusinessException(LockErrorCode.BAD_REQUEST, "threads 必须在 1 到 " + MAX_THREADS + " 之间");
        }
        if (holdMillis < 0 || holdMillis > 2_000) {
            throw new BusinessException(LockErrorCode.BAD_REQUEST, "holdMillis 必须在 0 到 2000 之间");
        }
        AtomicInteger inside = new AtomicInteger();
        AtomicInteger maxOverlap = new AtomicInteger();
        AtomicInteger entered = new AtomicInteger();
        AtomicInteger timedOut = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>(threads);
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> enter(key, waitMillis, leaseMillis, watchdog, holdMillis, inside,
                        maxOverlap, entered, timedOut)));
            }
            await(futures);
        } finally {
            pool.shutdownNow();
        }
        OverlapReport report = new OverlapReport(key, threads, entered.get(), timedOut.get(), maxOverlap.get(), watchdog);
        log.info("[dlock] 并发临界区 {}", report);
        return report;
    }

    /**
     * 一个工人线程。解锁放在 finally，停留被中断也要把锁还掉。
     */
    private void enter(String key, long waitMillis, long leaseMillis, boolean watchdog, long holdMillis,
                       AtomicInteger inside, AtomicInteger maxOverlap, AtomicInteger entered, AtomicInteger timedOut) {
        String token = lockClient.tryLock(key, waitMillis, leaseMillis, watchdog);
        if (token == null) {
            timedOut.incrementAndGet();
            return;
        }
        int now = inside.incrementAndGet();
        maxOverlap.accumulateAndGet(now, Math::max);
        entered.incrementAndGet();
        try {
            if (holdMillis > 0) {
                Thread.sleep(holdMillis);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(LockErrorCode.BAD_REQUEST, "临界区被中断");
        } finally {
            inside.decrementAndGet();
            lockClient.unlock(key);
        }
    }

    /**
     * @param futures 工人
     */
    private static void await(List<Future<?>> futures) {
        for (Future<?> future : futures) {
            try {
                future.get(30, TimeUnit.SECONDS);
            } catch (TimeoutException ex) {
                throw new BusinessException(LockErrorCode.BAD_REQUEST, "并发加锁超过 30 秒");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new BusinessException(LockErrorCode.BAD_REQUEST, "等待并发加锁时被中断");
            } catch (ExecutionException ex) {
                Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                if (cause instanceof BusinessException business) {
                    throw business;
                }
                if (cause instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new BusinessException(LockErrorCode.REDIS_UNAVAILABLE, cause.getMessage());
            }
        }
    }
}
