package com.xiesn.springboot.mq.rocketmq.advanced.support;

import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 内存幂等表。
 * <p>演示消费端用业务键挡住重复投递。RocketMQ 的重试和发送超时都可能让同一笔业务到监听器两次，
 * Broker 不会替你去重。
 * 关键限制：数据在堆里。进程重启、扩成两个实例，这张表就作废，重复消息会再次执行。
 * 生产要用数据库唯一约束或 Redis，并且在业务成功之后再记键。先记键再执行，执行失败的重试会被误当成重复而丢掉。</p>
 */
@Component
public class MemoryIdempotentStore {

    private final ConcurrentHashMap<String, AtomicInteger> seen = new ConcurrentHashMap<>();
    private final Set<String> executed = ConcurrentHashMap.newKeySet();

    /**
     * 第一次返回 true。同一个键再来返回 false，调用方应直接确认、不要再执行业务。
     *
     * @param key 业务键，一般来自消息 KEYS
     * @return 是否是第一次
     */
    public boolean tryApply(String key) {
        AtomicInteger counter = seen.computeIfAbsent(key, ignored -> new AtomicInteger());
        counter.incrementAndGet();
        return executed.add(key);
    }

    /**
     * @param key 业务键
     * @return 业务是否已经执行过一次。重启后恒为 false
     */
    public boolean executed(String key) {
        return executed.contains(key);
    }

    /**
     * @param key 业务键
     * @return 这个键被投递并进入监听器的次数
     */
    public int seen(String key) {
        AtomicInteger counter = seen.get(key);
        return counter == null ? 0 : counter.get();
    }

    public int appliedCount() {
        return seen.size();
    }
}
