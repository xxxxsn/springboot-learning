package com.xiesn.springboot.mq.rabbitmq.support;

import com.xiesn.springboot.mq.rabbitmq.model.ConsumedRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 进程内消费账本。教学用，重启就没了；生产环境要落库或接到日志系统。
 */
@Component
public class MessageLedger {

    private static final Logger log = LoggerFactory.getLogger(MessageLedger.class);

    private final List<ConsumedRecord> records = new CopyOnWriteArrayList<>();

    /**
     * 记一条消费，并打一条可检索日志。
     *
     * @param record 消费记录
     */
    public void add(ConsumedRecord record) {
        records.add(record);
        log.info("[rabbitmq] consumed pattern={} queue={} exchange={} routingKey={} id={} batch={} consumer={}",
                record.pattern(), record.queue(), emptyExchange(record.exchange()), record.routingKey(),
                record.id(), record.batchId(), record.consumer());
    }

    /**
     * @param batchId 批次
     * @return 该批次的消费记录副本
     */
    public List<ConsumedRecord> findByBatch(String batchId) {
        return records.stream().filter(record -> batchId.equals(record.batchId())).toList();
    }

    /**
     * @param id 消息 id
     * @return 该消息的消费记录。fanout / direct / topic 一条消息会进多个队列，所以可能多条
     */
    public List<ConsumedRecord> findById(String id) {
        return records.stream().filter(record -> id.equals(record.id())).toList();
    }

    /**
     * @return 当前全部记录
     */
    public List<ConsumedRecord> all() {
        return List.copyOf(records);
    }

    /**
     * 只清内存账本，不清 broker 队列。
     */
    public void clear() {
        records.clear();
    }

    private static String emptyExchange(String exchange) {
        return exchange == null || exchange.isEmpty() ? "(default)" : exchange;
    }
}
