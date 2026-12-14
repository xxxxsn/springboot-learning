package com.xiesn.springboot.web.repeatsubmit.store;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 单机防重表。同一 key 在到期前只有第一次 {@link #tryAcquire} 成功。
 * <p>进程内的 Map 不能跨实例，多副本要换成带 TTL 的 Redis SET NX。这里把规则留在内存里，方便不装 Redis 也能看清语义。</p>
 */
@Component
public class SubmissionGuard {

    private final ConcurrentHashMap<String, Long> expiresAt = new ConcurrentHashMap<>();
    private final Clock clock;

    /**
     * 注入时钟。测试可以拨动它，避免真的等间隔。
     *
     * @param clocks 可选时钟
     */
    @Autowired
    public SubmissionGuard(ObjectProvider<Clock> clocks) {
        this(clocks.getIfAvailable(Clock::systemUTC));
    }

    /**
     * 直接指定时钟，给不启动 Spring 的测试用。
     *
     * @param clock 时钟
     */
    public SubmissionGuard(Clock clock) {
        this.clock = clock;
    }

    /**
     * 尝试占住这个提交位。
     *
     * @param key        用户 + 方法 + 路径
     * @param intervalMs 占位时长
     * @return 占到则为 true
     */
    public boolean tryAcquire(String key, long intervalMs) {
        if (intervalMs <= 0) {
            throw new IllegalArgumentException("防重间隔至少 1 毫秒");
        }
        long now = clock.millis();
        AtomicBoolean acquired = new AtomicBoolean(false);
        expiresAt.compute(key, (ignored, exp) -> {
            if (exp != null && exp > now) {
                acquired.set(false);
                return exp;
            }
            acquired.set(true);
            return now + intervalMs;
        });
        return acquired.get();
    }
}
