package com.xiesn.springboot.mq.kafka.advanced.support;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 消费端业务幂等的存储：只活在当前 JVM 里。
 * <p>
 * 这不是 Kafka 的 offset，也不是生产者幂等。生产者幂等只去掉「同一次 send 的网络重试」；
 * 业务幂等要认的是消息里的业务号，例如支付单号。两套机制互不替代。
 * </p>
 * <p>重启进程、换一台机器，这个 Set 都是空的，同一业务号会再次执行。教学演示故意不落盘。</p>
 */
public class InMemoryConsumedIdStore {

    /** 已经执行过副作用的业务号。 */
    private final Set<String> seenIds = ConcurrentHashMap.newKeySet();

    /**
     * @param messageId 业务号，调用方从消息体里取出，不要用 offset 充当业务号
     * @return true 表示这是第一次见到，调用方可以执行副作用；false 表示重复投递，应跳过
     */
    public boolean markIfFirst(String messageId) {
        return seenIds.add(messageId);
    }

    /**
     * @return 目前记住了多少个业务号
     */
    public int size() {
        return seenIds.size();
    }

    /**
     * @return 给人看的存储位置说明
     */
    public String location() {
        return "JVM 堆内 ConcurrentHashMap.newKeySet()，没有写到 Kafka、数据库或 Redis";
    }
}
