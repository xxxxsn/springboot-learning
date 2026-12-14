package com.xiesn.springboot.web.repeatsubmit;

import com.xiesn.springboot.web.repeatsubmit.error.RepeatSubmitException;
import com.xiesn.springboot.web.repeatsubmit.store.IdempotencyStore;
import com.xiesn.springboot.web.repeatsubmit.store.SubmissionGuard;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 并发下防重只放行一次，幂等键只执行一次；第一次迟迟不结束时后来的请求不会另起业务。
 */
class StoreConcurrencyTest {

    /**
     * 32 个线程抢同一个防重位，只有 1 个成功。
     */
    @Test
    void guard_shouldAllowExactlyOne() throws Exception {
        SubmissionGuard guard = new SubmissionGuard(Clock.systemUTC());
        int tasks = 32;
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < tasks; i++) {
                futures.add(pool.submit(() -> {
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return guard.tryAcquire("same-click", 5_000L);
                }));
            }
            start.countDown();
            int allowed = 0;
            for (Future<Boolean> future : futures) {
                if (future.get(5, TimeUnit.SECONDS)) {
                    allowed++;
                }
            }
            assertEquals(1, allowed);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * 后来的幂等请求等到第一次的结果，供应商只跑一遍。
     */
    @Test
    void idempotent_shouldRunActionOnceUnderConcurrency() throws Exception {
        IdempotencyStore store = new IdempotencyStore(Clock.systemUTC(), Duration.ofSeconds(2));
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Object> leader = pool.submit(() -> call(() -> store.execute("user:key-concurrent", 30_000L, () -> {
                calls.incrementAndGet();
                started.countDown();
                assertTrue(release.await(2, TimeUnit.SECONDS));
                return "first";
            }).value()));
            assertTrue(started.await(2, TimeUnit.SECONDS));
            Future<Object> follower = pool.submit(() -> call(() -> store.execute("user:key-concurrent", 30_000L, () -> {
                calls.incrementAndGet();
                return "second";
            }).value()));
            release.countDown();
            assertEquals("first", leader.get(2, TimeUnit.SECONDS));
            assertEquals("first", follower.get(2, TimeUnit.SECONDS));
            assertEquals(1, calls.get());
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * 第一次不结束时，等待方在超时后失败，且没有执行自己的业务。
     */
    @Test
    void idempotent_shouldTimeoutInsteadOfRunningTwice() throws Exception {
        IdempotencyStore store = new IdempotencyStore(Clock.systemUTC(), Duration.ofMillis(200));
        CountDownLatch started = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(() -> call(() -> store.execute("user:slow", 30_000L, () -> {
                calls.incrementAndGet();
                started.countDown();
                Thread.sleep(5_000L);
                return "late";
            }).value()));
            assertTrue(started.await(2, TimeUnit.SECONDS));
            RepeatSubmitException ex = assertInstanceOf(RepeatSubmitException.class, catchThrowable(() ->
                    store.execute("user:slow", 30_000L, () -> {
                        calls.incrementAndGet();
                        return "other";
                    })));
            assertEquals(409, ex.getErrorCode().getCode());
            assertEquals(1, calls.get());
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * 把 {@link Throwable} 收成 {@link Exception}，好放进线程池。
     *
     * @param action 动作
     * @param <T>    返回类型
     * @return 结果
     * @throws Exception 业务异常
     */
    private static <T> T call(ThrowingSupplier<T> action) throws Exception {
        try {
            return action.get();
        } catch (Exception ex) {
            throw ex;
        } catch (Throwable ex) {
            throw new IllegalStateException(ex);
        }
    }

    /**
     * 执行并接住异常，方便断言类型。
     *
     * @param action 可能抛出的动作
     * @return 异常
     */
    private static Throwable catchThrowable(ThrowingRunnable action) {
        try {
            action.run();
            return new AssertionError("应该抛出异常");
        } catch (Throwable ex) {
            return ex;
        }
    }

    /**
     * 允许抛出受检异常的动作。
     */
    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Throwable;
    }

    /**
     * 允许抛出受检异常并带回结果。
     *
     * @param <T> 返回类型
     */
    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws Throwable;
    }
}
