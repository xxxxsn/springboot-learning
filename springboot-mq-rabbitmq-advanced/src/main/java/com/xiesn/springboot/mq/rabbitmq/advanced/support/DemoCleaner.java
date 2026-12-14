package com.xiesn.springboot.mq.rabbitmq.advanced.support;

import com.xiesn.springboot.mq.rabbitmq.advanced.listener.ReliabilityListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 清掉内存账本和队列里还没被消费的消息，方便同一个案例反复点。
 * 插件队列可能还没声明，purge 失败只记下来，不让整个清理接口失败。
 */
@Component
public class DemoCleaner {

    private static final Logger log = LoggerFactory.getLogger(DemoCleaner.class);

    private final AmqpAdmin amqpAdmin;
    private final MessageLedger ledger;
    private final IdempotentStore idempotentStore;
    private final RetryAttemptCounter retryAttemptCounter;
    private final ReliabilityListener reliabilityListener;

    /**
     * @param amqpAdmin            broker 管理
     * @param ledger               账本
     * @param idempotentStore      幂等表
     * @param retryAttemptCounter  重试计数
     * @param reliabilityListener  重新入队次数
     */
    public DemoCleaner(AmqpAdmin amqpAdmin,
                       MessageLedger ledger,
                       IdempotentStore idempotentStore,
                       RetryAttemptCounter retryAttemptCounter,
                       ReliabilityListener reliabilityListener) {
        this.amqpAdmin = amqpAdmin;
        this.ledger = ledger;
        this.idempotentStore = idempotentStore;
        this.retryAttemptCounter = retryAttemptCounter;
        this.reliabilityListener = reliabilityListener;
    }

    /**
     * @return 每个队列的清理结果
     */
    public Map<String, Object> purge() {
        ledger.clear();
        idempotentStore.clear();
        retryAttemptCounter.clear();
        reliabilityListener.clearAttempts();
        Map<String, Object> purged = new LinkedHashMap<>();
        for (String queue : AdvancedNames.allQueues()) {
            try {
                amqpAdmin.purgeQueue(queue, false);
                purged.put(queue, "purged");
            } catch (RuntimeException ex) {
                log.warn("[rabbitmq-advanced] purge 失败 queue={} reason={}", queue, ex.getMessage());
                purged.put(queue, ex.getMessage());
            }
        }
        return purged;
    }
}
