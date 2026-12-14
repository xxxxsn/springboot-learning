package com.xiesn.springboot.dblock.service;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.dblock.domain.ConcurrentDeductReport;
import com.xiesn.springboot.dblock.domain.DeductMode;
import com.xiesn.springboot.dblock.domain.DeductOutcome;
import com.xiesn.springboot.dblock.domain.DeductResult;
import com.xiesn.springboot.dblock.error.DbLockErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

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
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 把同一商品的扣减打到多个线程上。线程池在本类里创建，再调用另一个 Bean 的事务方法，
 * 这样每个工人线程拿到的是自己的事务和自己的数据库连接。在扣减方法内部 new 线程再调 this，事务不会跟着走。
 */
@Service
public class ConcurrentDeductService {

    private static final Logger log = LoggerFactory.getLogger(ConcurrentDeductService.class);

    /** 和连接池上限留出空隙，重置和查询还要占连接。 */
    private static final int MAX_THREADS = 16;

    private final StockDeductService stockDeductService;
    private final OptimisticRetryService optimisticRetryService;

    /**
     * @param stockDeductService     单次扣减
     * @param optimisticRetryService 乐观锁重试
     */
    public ConcurrentDeductService(StockDeductService stockDeductService,
                                   OptimisticRetryService optimisticRetryService) {
        this.stockDeductService = stockDeductService;
        this.optimisticRetryService = optimisticRetryService;
    }

    /**
     * 先把库存重置成指定值，再并发扣减。重置单独提交，工人线程才能看见，而不是停在调用方一个还没提交的事务里。
     *
     * @param skuId          商品
     * @param mode           写法
     * @param threads        线程数，1 到 16
     * @param qtyEach        每个线程扣减数量
     * @param initialStock   开跑前的库存
     * @param holdMillis     悲观锁持有期间额外停留。用来观察排队；其它模式忽略，因为它们没有可停留的行锁临界区
     * @return 汇总。HTTP 层把这份报告当成功返回，单次成败看计数字段
     */
    public ConcurrentDeductReport run(long skuId, DeductMode mode, int threads, int qtyEach, int initialStock,
                                      int holdMillis) {
        if (threads < 1 || threads > MAX_THREADS) {
            throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "threads 必须在 1 到 " + MAX_THREADS + " 之间");
        }
        if (holdMillis < 0 || holdMillis > 500) {
            throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "holdMillis 必须在 0 到 500 之间");
        }
        StockDeductService.requirePositive(qtyEach);
        stockDeductService.reset(skuId, initialStock);

        // 不安全写法和「只试一次的乐观锁」必须把线程对齐在读完之后，否则本机上经常快到看不出覆盖或冲突。
        // 悲观锁不能用这个屏障：第一个线程占着行锁等别人报到，别人拿不到锁，演示自己卡死。
        boolean alignAfterRead = mode == DeductMode.UNSAFE || mode == DeductMode.OPTIMISTIC;
        CyclicBarrier barrier = alignAfterRead ? new CyclicBarrier(threads) : null;
        AtomicInteger inCritical = new AtomicInteger();
        AtomicInteger maxOverlap = new AtomicInteger();
        long startedAt = System.nanoTime();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<DeductResult>> futures = submitAll(pool, skuId, mode, threads, qtyEach, holdMillis, barrier,
                    inCritical, maxOverlap);
            List<DeductResult> results = awaitAll(futures);
            int success = count(results, DeductOutcome.SUCCESS);
            int insufficient = count(results, DeductOutcome.INSUFFICIENT);
            int conflict = count(results, DeductOutcome.CONFLICT);
            int finalStock = stockDeductService.get(skuId).stock();
            int decreased = initialStock - finalStock;
            boolean oversold = decreased < success * qtyEach || finalStock < 0;
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
            log.info("[db-lock] 并发扣减 mode={} success={} insufficient={} conflict={} finalStock={} oversold={}",
                    mode, success, insufficient, conflict, finalStock, oversold);
            return new ConcurrentDeductReport(mode, threads, qtyEach, initialStock, success, insufficient, conflict,
                    finalStock, oversold, maxOverlap.get(), elapsed, explain(mode, oversold));
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * 提交全部工人。每个任务只做一次扣减，异常留在 Future 里，由 {@link #awaitAll} 统一失败。
     */
    private List<Future<DeductResult>> submitAll(ExecutorService pool, long skuId, DeductMode mode, int threads,
                                                 int qtyEach, int holdMillis, CyclicBarrier barrier,
                                                 AtomicInteger inCritical, AtomicInteger maxOverlap) {
        List<Future<DeductResult>> futures = new ArrayList<>(threads);
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> deductOne(skuId, mode, qtyEach, holdMillis, barrier, inCritical, maxOverlap)));
        }
        return futures;
    }

    /**
     * 一个工人线程里的一次扣减。屏障超时要打破等待，否则一个线程提前失败会让其余线程挂到测试超时。
     */
    private DeductResult deductOne(long skuId, DeductMode mode, int qtyEach, int holdMillis, CyclicBarrier barrier,
                                   AtomicInteger inCritical, AtomicInteger maxOverlap) {
        Runnable afterRead = barrier == null ? null : () -> awaitBarrier(barrier);
        return switch (mode) {
            case UNSAFE -> stockDeductService.unsafe(skuId, qtyEach, afterRead);
            case CONDITIONAL -> stockDeductService.conditional(skuId, qtyEach);
            case OPTIMISTIC -> stockDeductService.optimisticOnce(skuId, qtyEach, afterRead);
            case OPTIMISTIC_RETRY -> optimisticRetryService.deduct(skuId, qtyEach, 32);
            case PESSIMISTIC -> stockDeductService.pessimistic(skuId, qtyEach,
                    holdTask(holdMillis, inCritical, maxOverlap));
        };
    }

    /**
     * 悲观锁临界区计数。加锁成功后才会跑到这里，所以 maxOverlap 大于 1 就说明行锁没有守住。
     * holdMillis 为 0 时也计数，只是窗口更窄，测试会传一个正的停留时间把窗口撑开。
     */
    private static Runnable holdTask(int holdMillis, AtomicInteger inCritical, AtomicInteger maxOverlap) {
        return () -> {
            int now = inCritical.incrementAndGet();
            maxOverlap.accumulateAndGet(now, Math::max);
            try {
                if (holdMillis > 0) {
                    Thread.sleep(holdMillis);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "持锁等待被中断");
            } finally {
                inCritical.decrementAndGet();
            }
        };
    }

    /**
     * 等到所有线程都读完。超时后屏障作废，避免测试进程停在这里。
     *
     * @param barrier 与线程数相同的屏障
     */
    private static void awaitBarrier(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "等待并发屏障时被中断");
        } catch (BrokenBarrierException | TimeoutException ex) {
            throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "并发屏障没有齐：有线程在读完之前失败了");
        }
    }

    /**
     * 取回每个工人的结果。单个工人抛业务异常时，整次演示失败，不把异常吞成「0 次成功」。
     */
    private static List<DeductResult> awaitAll(List<Future<DeductResult>> futures) {
        List<DeductResult> results = new ArrayList<>(futures.size());
        for (Future<DeductResult> future : futures) {
            try {
                results.add(future.get(30, TimeUnit.SECONDS));
            } catch (TimeoutException ex) {
                throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "并发扣减超过 30 秒还没结束");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "等待并发扣减时被中断");
            } catch (ExecutionException ex) {
                Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                if (cause instanceof BusinessException business) {
                    throw business;
                }
                if (cause instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new BusinessException(DbLockErrorCode.BAD_REQUEST, "并发扣减失败: " + cause.getMessage());
            }
        }
        return results;
    }

    /**
     * @param results 全部结果
     * @param outcome 要数的结局
     * @return 个数
     */
    private static int count(List<DeductResult> results, DeductOutcome outcome) {
        int count = 0;
        for (DeductResult result : results) {
            if (result.outcome() == outcome) {
                count++;
            }
        }
        return count;
    }

    /**
     * 给报告一句固定解释，方便只看 JSON 不看日志的时候也能对上现象。
     *
     * @param mode     写法
     * @param oversold 是否超卖
     * @return 说明
     */
    private static String explain(DeductMode mode, boolean oversold) {
        return switch (mode) {
            case UNSAFE -> oversold
                    ? "读到的旧库存被绝对写回，后写覆盖先写，成功次数大于实际扣减。"
                    : "这次没有撞上覆盖。把线程在读完后对齐，才会稳定出现丢失更新。";
            case CONDITIONAL -> "WHERE stock >= qty 和扣减在同一条 UPDATE 里，实际减少量等于成功次数。";
            case OPTIMISTIC -> "同一版本只有一个赢家。不重试就不会超卖，但库存会剩下来。";
            case OPTIMISTIC_RETRY -> "冲突后重新读取版本再更新，直到成功或库存不足。";
            case PESSIMISTIC -> "行锁守住临界区，重叠次数应为 1，实际减少量等于成功次数。";
        };
    }
}
