package com.xiesn.springboot.mq.rabbitmq.advanced.support;

import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 教学用的内存幂等表。
 * <p>
 * 正确顺序是先占住业务键，再做有副作用的事，最后 ack。
 * 进程重启这张表就空了，所以它只能说明语义，不能当生产方案。
 * 生产里用数据库唯一索引或 Redis SETNX，并且和业务写在同一个提交边界里。
 */
@Component
public class IdempotentStore {

    private final Set<String> keys = ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<String, Integer> sideEffects = new ConcurrentHashMap<>();

    /**
     * @param bizId 业务键
     * @return true 表示这是第一次见到，调用方应继续做业务；false 表示重复，应直接 ack
     */
    public boolean markIfAbsent(String bizId) {
        return keys.add(bizId);
    }

    /**
     * 记下一次副作用。崩溃案例故意在 markIfAbsent 之前调用它。
     *
     * @param bizId 业务键
     * @return 到目前为止的副作用次数
     */
    public int incrementSideEffect(String bizId) {
        return sideEffects.merge(bizId, 1, Integer::sum);
    }

    /**
     * @param bizId 业务键
     * @return 副作用次数，没有则是 0
     */
    public int sideEffect(String bizId) {
        return sideEffects.getOrDefault(bizId, 0);
    }

    /**
     * 测试之间清掉，避免上一个案例的业务键挡住下一个。
     */
    public void clear() {
        keys.clear();
        sideEffects.clear();
    }
}
