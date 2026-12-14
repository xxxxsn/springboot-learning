package com.xiesn.springboot.web.repeatsubmit.store;

import com.xiesn.springboot.web.repeatsubmit.error.RepeatSubmitErrorCode;
import com.xiesn.springboot.web.repeatsubmit.error.RepeatSubmitException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 记住幂等键对应的返回值。相同键并发进来时，后来的请求等第一次执行完，而不是各跑一遍。
 * <p>失败不落记录。这是单机实现，多实例应把「占位 + 结果」放到 Redis。</p>
 */
@Component
public class IdempotencyStore {

    private final ConcurrentHashMap<String, Slot> done = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<Object>> inflight = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration waitTimeout;

    /**
     * Spring 使用的构造：等待正在执行的同一键最多 5 秒。
     *
     * @param clocks 可选时钟
     */
    @Autowired
    public IdempotencyStore(ObjectProvider<Clock> clocks) {
        this(clocks.getIfAvailable(Clock::systemUTC), Duration.ofSeconds(5));
    }

    /**
     * 指定等待上限，给测试用。Spring 注入走带 {@link ObjectProvider} 的构造。
     *
     * @param clock       时钟
     * @param waitTimeout 等同键还在执行时最多等多久
     */
    public IdempotencyStore(Clock clock, Duration waitTimeout) {
        this.clock = clock;
        this.waitTimeout = waitTimeout;
    }

    /**
     * 命中缓存或正在执行的请求时直接交还第一次的结果，否则执行 {@code action}。
     *
     * @param key    用户范围下的幂等键
     * @param ttlMs  成功结果保留多久
     * @param action 业务
     * @return 结果以及是否为重放
     * @throws Throwable 业务或等待失败
     */
    public IdempotentHit execute(String key, long ttlMs, IdempotentAction action) throws Throwable {
        if (ttlMs <= 0) {
            throw new IllegalArgumentException("幂等保留时间至少 1 毫秒");
        }
        Slot cached = fresh(key);
        if (cached != null) {
            return new IdempotentHit(cached.value, true);
        }
        CompletableFuture<Object> mine = new CompletableFuture<>();
        CompletableFuture<Object> existing = inflight.putIfAbsent(key, mine);
        if (existing != null) {
            return new IdempotentHit(await(existing), true);
        }
        return lead(key, ttlMs, action, mine);
    }

    /**
     * 读一条还没过期的记录，过期的顺手删掉。
     *
     * @param key 幂等键
     * @return 记录，没有则为 null
     */
    private Slot fresh(String key) {
        Slot slot = done.get(key);
        if (slot == null) {
            return null;
        }
        if (slot.expireAt > clock.millis()) {
            return slot;
        }
        done.remove(key, slot);
        return null;
    }

    /**
     * 当前请求负责真正执行。
     *
     * @param key    幂等键
     * @param ttlMs  保留时长
     * @param action 业务
     * @param mine   给后来者等待的 future
     * @return 执行结果
     * @throws Throwable 业务失败
     */
    private IdempotentHit lead(String key, long ttlMs, IdempotentAction action, CompletableFuture<Object> mine)
            throws Throwable {
        try {
            Slot again = fresh(key);
            if (again != null) {
                mine.complete(again.value);
                return new IdempotentHit(again.value, true);
            }
            Object value = action.run();
            done.put(key, new Slot(clock.millis() + ttlMs, value));
            mine.complete(value);
            return new IdempotentHit(value, false);
        } catch (Throwable ex) {
            mine.completeExceptionally(ex);
            throw ex;
        } finally {
            inflight.remove(key, mine);
        }
    }

    /**
     * 等第一次执行结束。超时视为仍在处理，不另起一次业务。
     *
     * @param future 第一次的 future
     * @return 第一次的返回值
     * @throws Throwable 第一次的失败或等待超时
     */
    private Object await(CompletableFuture<Object> future) throws Throwable {
        try {
            return future.get(waitTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            throw cause;
        } catch (TimeoutException ex) {
            throw new RepeatSubmitException(RepeatSubmitErrorCode.IN_PROGRESS, HttpStatus.CONFLICT);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new RepeatSubmitException(RepeatSubmitErrorCode.IN_PROGRESS, HttpStatus.CONFLICT);
        }
    }

    /**
     * 一条成功结果。
     *
     * @param expireAt 到期毫秒
     * @param value    返回值
     */
    private record Slot(long expireAt, Object value) {
    }
}
