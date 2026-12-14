package com.xiesn.springboot.mq.rabbitmq.advanced.support;

import com.xiesn.springboot.mq.rabbitmq.advanced.model.ConsumedRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 进程内消费账本。生产环境应换成数据库或带唯一约束的幂等表，重启不能丢。
 */
@Component
public class MessageLedger {

    private static final Logger log = LoggerFactory.getLogger(MessageLedger.class);

    private final List<ConsumedRecord> records = new CopyOnWriteArrayList<>();

    /**
     * @param record 一条投递的处理结果
     */
    public void add(ConsumedRecord record) {
        records.add(record);
        log.info("[rabbitmq-advanced] consumed queue={} outcome={} death={} redelivered={} id={} bizId={} sideEffect={}",
                record.queue(), record.outcome(), record.deathReason(), record.redelivered(),
                record.id(), record.bizId(), record.sideEffect());
    }

    /**
     * @param id 消息 id
     * @return 这条消息的全部记录（nack 一次、ack 一次会有两条）
     */
    public List<ConsumedRecord> findById(String id) {
        return records.stream().filter(record -> id.equals(record.id())).toList();
    }

    /**
     * @param bizId 业务键
     * @return 这个业务键的全部记录，包含不同消息 id 的重发
     */
    public List<ConsumedRecord> findByBizId(String bizId) {
        return records.stream().filter(record -> bizId.equals(record.bizId())).toList();
    }

    /**
     * @return 全部记录
     */
    public List<ConsumedRecord> all() {
        return List.copyOf(records);
    }

    /**
     * 只清内存，不清 broker。
     */
    public void clear() {
        records.clear();
    }
}
