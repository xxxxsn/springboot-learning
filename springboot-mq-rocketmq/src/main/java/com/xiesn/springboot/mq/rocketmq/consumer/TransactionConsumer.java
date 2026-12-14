package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * 事务消息的消费端。
 * <p>演示：只有本地事务提交（或回查提交）后，消息才对这个组可见。ROLLBACK 的半消息不会到这里。
 * 这是 RocketMQ 的半消息机制，不是数据库本地消息表。本地消息表见 #123。
 * 容易错：在 executeLocalTransaction 里还没写完业务就返回 COMMIT；进程在返回 COMMIT 之前崩溃时，
 * 要靠 checkLocalTransaction 回查。回查间隔是 Broker 的 transactionCheckInterval，
 * 默认 60 秒，本仓库 broker.conf 改成 3 秒只为了演示。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.TX,
        consumerGroup = RocketmqTopics.GROUP_TX
)
public class TransactionConsumer extends RecordingListener {

    public TransactionConsumer(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_TX);
    }
}
