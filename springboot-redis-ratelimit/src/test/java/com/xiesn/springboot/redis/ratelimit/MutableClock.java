package com.xiesn.springboot.redis.ratelimit;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 只在测试里拨动的时钟。滑动窗口和令牌桶读它，不跟墙钟走，避免用 sleep 等窗口。
 */
final class MutableClock extends Clock {

    private final AtomicLong millis = new AtomicLong(System.currentTimeMillis());
    private final ZoneId zone;

    /**
     * 从当前时间开始。
     */
    MutableClock() {
        this.zone = ZoneOffset.UTC;
    }

    /**
     * 指定时刻和时区。
     *
     * @param millis 毫秒
     * @param zone   时区
     */
    private MutableClock(long millis, ZoneId zone) {
        this.millis.set(millis);
        this.zone = zone;
    }

    /**
     * 把时间往前拨。
     *
     * @param deltaMillis 增加的毫秒
     */
    void plusMillis(long deltaMillis) {
        millis.addAndGet(deltaMillis);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ZoneId getZone() {
        return zone;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Clock withZone(ZoneId zone) {
        return new MutableClock(millis.get(), zone);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Instant instant() {
        return Instant.ofEpochMilli(millis.get());
    }
}
