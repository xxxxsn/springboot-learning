package com.xiesn.springboot.redis.lua.service;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.redis.lua.domain.ConcurrentStockReport;
import com.xiesn.springboot.redis.lua.domain.ScriptOutcome;
import com.xiesn.springboot.redis.lua.domain.StockChange;
import com.xiesn.springboot.redis.lua.domain.TransferChange;
import com.xiesn.springboot.redis.lua.domain.TransferReport;
import com.xiesn.springboot.redis.lua.error.LuaErrorCode;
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

/**
 * 并发对照。非原子扣减必须在 GET 之后对齐，否则线程常常一个接一个跑完，看不出覆盖。
 * Lua 扣减不需要对齐：脚本自己占住 Redis 线程，插不进第二条命令。
 */
@Service
public class ConcurrentLuaService {

    private static final Logger log = LoggerFactory.getLogger(ConcurrentLuaService.class);
    private static final int MAX_THREADS = 16;

    private final LuaOperationService operations;

    /**
     * @param operations 单次操作
     */
    public ConcurrentLuaService(LuaOperationService operations) {
        this.operations = operations;
    }

    /**
     * 把库存设成 initialStock，再并发扣 1。atomic=false 时使用读写对齐的非原子路径。
     *
     * @param sku          商品
     * @param threads      线程数
     * @param initialStock 初始库存
     * @param atomic       true 走 Lua
     * @return 汇总
     */
    public ConcurrentStockReport deduct(String sku, int threads, int initialStock, boolean atomic) {
        checkThreads(threads);
        operations.setStock(sku, initialStock);
        CyclicBarrier barrier = atomic ? null : new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<StockChange>> futures = new ArrayList<>(threads);
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> atomic
                        ? operations.atomicDeduct(sku, 1)
                        : operations.unsafeDeduct(sku, 1, () -> awaitBarrier(barrier))));
            }
            int success = 0;
            int rejected = 0;
            for (StockChange change : await(futures)) {
                if (change.success()) {
                    success++;
                } else if (change.outcome() == ScriptOutcome.REJECTED) {
                    rejected++;
                }
            }
            int finalStock = zeroIfNull(operations.stock(sku));
            boolean oversold = initialStock - finalStock < success;
            log.info("[redis-lua] 并发扣减 atomic={} success={} finalStock={} oversold={}", atomic, success, finalStock,
                    oversold);
            String explanation = atomic
                    ? "脚本里的判断和 DECRBY 不会被别的命令插开，成功次数等于实际减少量。"
                    : "GET 和 SET 之间所有线程都拿到了同一个旧值，后写覆盖先写。";
            return new ConcurrentStockReport(atomic, threads, initialStock, success, rejected, finalStock, oversold,
                    explanation);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * 多个线程同时从 from 转固定金额到 to。总和变化说明中间态被别人看见并改写了；Lua 路径应保持总和不变。
     *
     * @param from         转出
     * @param to           转入
     * @param threads      线程数
     * @param fromBalance  转出初始余额
     * @param toBalance    转入初始余额
     * @param amountEach   每笔金额
     * @return 汇总
     */
    public TransferReport transfer(String from, String to, int threads, int fromBalance, int toBalance, int amountEach) {
        checkThreads(threads);
        LuaOperationService.requirePositive(amountEach);
        operations.setBalance(from, fromBalance);
        operations.setBalance(to, toBalance);
        int sumBefore = fromBalance + toBalance;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<TransferChange>> futures = new ArrayList<>(threads);
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> operations.transfer(from, to, amountEach)));
            }
            int success = 0;
            int rejected = 0;
            for (TransferChange change : await(futures)) {
                if (change.success()) {
                    success++;
                } else if (change.outcome() == ScriptOutcome.REJECTED) {
                    rejected++;
                }
            }
            int fromAfter = zeroIfNull(operations.balance(from));
            int toAfter = zeroIfNull(operations.balance(to));
            int sumAfter = fromAfter + toAfter;
            log.info("[redis-lua] 并发转账 success={} from={} to={} sum {} -> {}", success, fromAfter, toAfter, sumBefore,
                    sumAfter);
            return new TransferReport(threads, amountEach, success, rejected, fromAfter, toAfter, sumBefore, sumAfter,
                    sumBefore == sumAfter);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * @param threads 线程数
     */
    private static void checkThreads(int threads) {
        if (threads < 1 || threads > MAX_THREADS) {
            throw new BusinessException(LuaErrorCode.BAD_REQUEST, "threads 必须在 1 到 " + MAX_THREADS + " 之间");
        }
    }

    /**
     * @param barrier 读完后的屏障
     */
    private static void awaitBarrier(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(LuaErrorCode.BAD_REQUEST, "等待并发屏障时被中断");
        } catch (BrokenBarrierException | TimeoutException ex) {
            throw new BusinessException(LuaErrorCode.BAD_REQUEST, "并发屏障没有齐");
        }
    }

    /**
     * @param futures 工人结果
     * @param <T>     结果类型
     * @return 全部结果。单个失败不吞掉，否则超卖会被报成 0 次成功
     */
    private static <T> List<T> await(List<Future<T>> futures) {
        List<T> results = new ArrayList<>(futures.size());
        for (Future<T> future : futures) {
            try {
                results.add(future.get(30, TimeUnit.SECONDS));
            } catch (TimeoutException ex) {
                throw new BusinessException(LuaErrorCode.BAD_REQUEST, "并发操作超过 30 秒");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new BusinessException(LuaErrorCode.BAD_REQUEST, "等待并发操作时被中断");
            } catch (ExecutionException ex) {
                Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                if (cause instanceof BusinessException business) {
                    throw business;
                }
                if (cause instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new BusinessException(LuaErrorCode.REDIS_UNAVAILABLE, cause.getMessage());
            }
        }
        return results;
    }

    /**
     * 并发开始前已经写过 key，结束时不应消失。消失就当 0，让总和断言失败而不是空指针。
     *
     * @param value 读到的值
     * @return 值或 0
     */
    private static int zeroIfNull(Integer value) {
        return value == null ? 0 : value;
    }
}
