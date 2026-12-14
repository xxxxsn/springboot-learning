package com.xiesn.springboot.mq.rabbitmq.advanced.support;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 统计重试拦截器实际调用了监听方法几次。
 * 无状态重试发生在同一次投递里，x-death 里看不到这 3 次，所以单独计数。
 */
@Component
public class RetryAttemptCounter {

    private final ConcurrentMap<String, Integer> attempts = new ConcurrentHashMap<>();

    /**
     * @param id 消息 id
     * @return 含本次在内的尝试次数
     */
    public int increment(String id) {
        return attempts.merge(id, 1, Integer::sum);
    }

    /**
     * @param id 消息 id
     * @return 已尝试次数
     */
    public int get(String id) {
        return attempts.getOrDefault(id, 0);
    }

    /**
     * 测试之间清零。
     */
    public void clear() {
        attempts.clear();
    }
}
