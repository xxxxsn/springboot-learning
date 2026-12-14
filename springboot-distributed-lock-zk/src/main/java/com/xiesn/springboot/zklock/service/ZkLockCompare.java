package com.xiesn.springboot.zklock.service;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.zklock.lock.ZkLockErrorCode;
import com.xiesn.springboot.zklock.lock.ZkLockFactory;
import com.xiesn.springboot.zklock.lock.ZkLockKind;
import com.xiesn.springboot.zklock.lock.ZkLockOps;
import com.xiesn.springboot.zklock.model.ZkLockCompareResult;
import org.apache.curator.framework.recipes.locks.InterProcessLock;
import org.apache.curator.framework.recipes.locks.InterProcessReadWriteLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 在空闲路径上实测四种配方。每种用独立后缀，避免上一把没删干净的节点串到下一种。
 */
@Component
public class ZkLockCompare {

    private static final Logger log = LoggerFactory.getLogger(ZkLockCompare.class);
    private static final int READERS = 3;
    private static final long JOIN_MS = 20_000L;

    private final ZkLockFactory locks;

    /**
     * @param locks 锁工厂
     */
    public ZkLockCompare(ZkLockFactory locks) {
        this.locks = locks;
    }

    /**
     * 跑完互斥、信号量、读共享和读写降级，返回实测布尔值。
     *
     * @param resource 已校验的资源名
     * @return 对照结果
     */
    public ZkLockCompareResult compare(String resource) {
        Held mutex = probeExclusive(ZkLockKind.MUTEX, resource + "-mutex");
        Held semaphore = probeExclusive(ZkLockKind.SEMAPHORE_MUTEX, resource + "-sem");
        int readers = probeReaders(resource + "-readers");
        boolean readReentered = probeReenter(ZkLockKind.READ, resource + "-read-re");
        RwProbe rw = probeReadWrite(resource + "-rw");
        boolean upgradeBlocked = probeUpgradeBlocked(resource + "-upgrade");
        ZkLockCompareResult result = new ZkLockCompareResult(
                resource,
                mutex.reentered(),
                mutex.peerBlocked(),
                semaphore.reentered(),
                semaphore.peerBlocked(),
                readReentered,
                readers,
                rw.reentered(),
                rw.peerBlocked(),
                rw.downgraded(),
                rw.readerEntered(),
                rw.writerBlocked(),
                upgradeBlocked);
        log.info("[zk-lock] compare resource={} mutexReentered={} semaphoreReentered={} readHolders={} downgraded={} upgradeBlocked={}",
                resource, result.mutexReentered(), result.semaphoreReentered(), result.readConcurrentHolders(),
                result.writeDowngradedToRead(), result.readUpgradeToWriteBlocked());
        return result;
    }

    /**
     * 同一把锁重入一次，并确认另一把同路径锁在持有期间进不来。
     * <p>信号量锁的 lease 只有一个字段，第二次即使成功也不能按互斥锁那样 release 两次。</p>
     *
     * @param kind     MUTEX 或 SEMAPHORE_MUTEX
     * @param resource 带后缀的资源名
     * @return 重入与互斥的实测
     */
    private Held probeExclusive(ZkLockKind kind, String resource) {
        InterProcessLock first = locks.open(kind, resource);
        if (!ZkLockOps.tryAcquire(first, ZkLockOps.ACQUIRE_MS)) {
            throw new BusinessException(ZkLockErrorCode.LOCK_FAILED, kind.name() + " 在空闲路径上没有拿到");
        }
        boolean reentered = false;
        int releases = 1;
        try {
            reentered = ZkLockOps.tryAcquire(first, ZkLockOps.BLOCKED_MS);
            if (reentered && kind != ZkLockKind.SEMAPHORE_MUTEX) {
                releases = 2;
            }
            boolean peerBlocked = peerBlocked(kind, resource);
            return new Held(reentered, peerBlocked);
        } finally {
            ZkLockOps.releaseTimes(first, releases);
        }
    }

    /**
     * @param kind     配方
     * @param resource 资源名
     * @return 另一把锁没有拿到
     */
    private boolean peerBlocked(ZkLockKind kind, String resource) {
        InterProcessLock peer = locks.open(kind, resource);
        boolean got = ZkLockOps.tryAcquire(peer, ZkLockOps.BLOCKED_MS);
        if (got) {
            ZkLockOps.releaseTimes(peer, 1);
        }
        return !got;
    }

    /**
     * 只验证同一把锁对象的第二次获取。
     *
     * @param kind     配方
     * @param resource 资源名
     * @return 第二次是否成功
     */
    private boolean probeReenter(ZkLockKind kind, String resource) {
        InterProcessLock lock = locks.open(kind, resource);
        if (!ZkLockOps.tryAcquire(lock, ZkLockOps.ACQUIRE_MS)) {
            throw new BusinessException(ZkLockErrorCode.LOCK_FAILED, kind.name() + " 在空闲路径上没有拿到");
        }
        int releases = 1;
        try {
            boolean reentered = ZkLockOps.tryAcquire(lock, ZkLockOps.BLOCKED_MS);
            if (reentered) {
                releases = 2;
            }
            return reentered;
        } finally {
            ZkLockOps.releaseTimes(lock, releases);
        }
    }

    /**
     * 三个线程各自 new 一把读锁，在屏障前同时持有。
     *
     * @param resource 资源名
     * @return 观察到的最大同时持有数
     */
    private int probeReaders(String resource) {
        ExecutorService pool = newPool("zk-lock-read");
        try {
            CyclicBarrier barrier = new CyclicBarrier(READERS);
            AtomicInteger current = new AtomicInteger();
            AtomicInteger max = new AtomicInteger();
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < READERS; i++) {
                futures.add(pool.submit(() -> holdRead(resource, barrier, current, max)));
            }
            int entered = 0;
            for (Future<Boolean> future : futures) {
                if (Boolean.TRUE.equals(future.get(JOIN_MS, TimeUnit.MILLISECONDS))) {
                    entered++;
                }
            }
            if (entered != READERS) {
                throw new BusinessException(ZkLockErrorCode.LOCK_FAILED, "读锁没有全部进入临界区");
            }
            return max.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ZkLockErrorCode.INTERRUPTED, "读锁对照被中断");
        } catch (ExecutionException | TimeoutException ex) {
            log.warn("[zk-lock] read share failed", ex);
            throw new BusinessException(ZkLockErrorCode.LOCK_FAILED, "读锁共享对照失败");
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * @param resource 资源名
     * @param barrier  全体进入后再放行
     * @param current  当前持有数
     * @param max      最大持有数
     * @return 是否撑到屏障打开
     */
    private boolean holdRead(String resource, CyclicBarrier barrier, AtomicInteger current, AtomicInteger max) {
        InterProcessLock read = locks.open(ZkLockKind.READ, resource);
        if (!ZkLockOps.tryAcquire(read, ZkLockOps.ACQUIRE_MS)) {
            return false;
        }
        try {
            max.accumulateAndGet(current.incrementAndGet(), Math::max);
            barrier.await(15, TimeUnit.SECONDS);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (BrokenBarrierException | TimeoutException ex) {
            return false;
        } finally {
            current.decrementAndGet();
            ZkLockOps.releaseTimes(read, 1);
        }
    }

    /**
     * 写锁重入、互斥、降级成读，再确认读能共享、写仍被挡住。
     *
     * @param resource 资源名
     * @return 读写锁实测
     */
    private RwProbe probeReadWrite(String resource) {
        InterProcessReadWriteLock rw = locks.readWrite(resource);
        InterProcessLock write = rw.writeLock();
        if (!ZkLockOps.tryAcquire(write, ZkLockOps.ACQUIRE_MS)) {
            throw new BusinessException(ZkLockErrorCode.LOCK_FAILED, "写锁在空闲路径上没有拿到");
        }
        boolean reentered = false;
        int writeReleases = 1;
        int readReleases = 0;
        ExecutorService pool = newPool("zk-lock-rw");
        Holding reader = null;
        try {
            reentered = ZkLockOps.tryAcquire(write, ZkLockOps.BLOCKED_MS);
            if (reentered) {
                writeReleases = 2;
            }
            boolean peerBlocked = peerBlocked(ZkLockKind.WRITE, resource);
            boolean downgraded = ZkLockOps.tryAcquire(rw.readLock(), ZkLockOps.ACQUIRE_MS);
            if (downgraded) {
                readReleases = 1;
            }
            releaseQuietly(write, writeReleases);
            writeReleases = 0;
            if (!downgraded) {
                return new RwProbe(reentered, peerBlocked, false, false, false);
            }
            reader = Holding.start(pool, locks.open(ZkLockKind.READ, resource));
            boolean writerBlocked = peerBlocked(ZkLockKind.WRITE, resource);
            return new RwProbe(reentered, peerBlocked, true, reader.entered(), writerBlocked);
        } finally {
            if (reader != null) {
                reader.finish();
            }
            releaseQuietly(rw.readLock(), readReleases);
            releaseQuietly(write, writeReleases);
            pool.shutdownNow();
        }
    }

    /**
     * 只持有读锁时再拿写锁。Curator 不允许升级，超时后应仍只持有读锁。
     *
     * @param resource 资源名
     * @return 写锁没有拿到
     */
    private boolean probeUpgradeBlocked(String resource) {
        InterProcessReadWriteLock rw = locks.readWrite(resource);
        InterProcessLock read = rw.readLock();
        if (!ZkLockOps.tryAcquire(read, ZkLockOps.ACQUIRE_MS)) {
            throw new BusinessException(ZkLockErrorCode.LOCK_FAILED, "读锁在空闲路径上没有拿到");
        }
        try {
            boolean upgraded = ZkLockOps.tryAcquire(rw.writeLock(), ZkLockOps.BLOCKED_MS);
            if (upgraded) {
                ZkLockOps.releaseTimes(rw.writeLock(), 1);
            }
            return !upgraded;
        } finally {
            ZkLockOps.releaseTimes(read, 1);
        }
    }

    /**
     * 对照收尾时释放失败只记日志，避免盖住前面的业务异常。
     *
     * @param lock  锁
     * @param times 次数
     */
    private static void releaseQuietly(InterProcessLock lock, int times) {
        if (times <= 0) {
            return;
        }
        try {
            ZkLockOps.releaseTimes(lock, times);
        } catch (RuntimeException ex) {
            log.error("[zk-lock] compare cleanup failed", ex);
        }
    }

    /**
     * @param name 线程名前缀
     * @return 守护线程池，避免对照失败后挂住构建
     */
    private static ExecutorService newPool(String name) {
        return Executors.newFixedThreadPool(READERS, runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        });
    }

    private record Held(boolean reentered, boolean peerBlocked) {
    }

    private record RwProbe(
            boolean reentered,
            boolean peerBlocked,
            boolean downgraded,
            boolean readerEntered,
            boolean writerBlocked
    ) {
    }

    /**
     * 另一个线程拿着锁，直到本线程叫它放开。
     */
    private static final class Holding {
        private final Future<Boolean> task;
        private final AtomicBoolean release;
        private final boolean entered;

        private Holding(Future<Boolean> task, AtomicBoolean release, boolean entered) {
            this.task = task;
            this.release = release;
            this.entered = entered;
        }

        /**
         * @param pool 执行器
         * @param lock 由调用线程创建、由池线程获取的锁。Curator 允许跨线程创建，获取必须在持有线程上
         * @return 进入结果
         */
        static Holding start(ExecutorService pool, InterProcessLock lock) {
            AtomicBoolean release = new AtomicBoolean(false);
            AtomicBoolean entered = new AtomicBoolean(false);
            Future<Boolean> task = pool.submit(() -> hold(lock, release, entered));
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ZkLockOps.ACQUIRE_MS);
            while (!entered.get() && !task.isDone() && System.nanoTime() < deadline) {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    release.set(true);
                    throw new BusinessException(ZkLockErrorCode.INTERRUPTED, "读写锁对照被中断");
                }
            }
            return new Holding(task, release, entered.get());
        }

        /**
         * 让持有线程释放并等它结束。
         */
        void finish() {
            release.set(true);
            try {
                task.get(JOIN_MS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.warn("[zk-lock] holder interrupted");
            } catch (ExecutionException | TimeoutException ex) {
                log.warn("[zk-lock] holder exit", ex);
            }
        }

        /**
         * @return 池线程是否已经进入临界区
         */
        boolean entered() {
            return entered;
        }

        private static boolean hold(InterProcessLock lock, AtomicBoolean release, AtomicBoolean entered) {
            if (!ZkLockOps.tryAcquire(lock, ZkLockOps.ACQUIRE_MS)) {
                return false;
            }
            try {
                entered.set(true);
                long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(JOIN_MS);
                while (!release.get() && System.nanoTime() < deadline) {
                    Thread.sleep(20);
                }
                return true;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            } finally {
                ZkLockOps.releaseTimes(lock, 1);
            }
        }
    }
}
