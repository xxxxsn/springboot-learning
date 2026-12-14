package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * 批量发送的消费端。
 * <p>演示：生产者一次 {@code syncSend} 一个 Collection，这里仍然一条一条回调。
 * 关键行为：批量是发送时的网络打包。默认 consumeMessageBatchMaxSize=1，监听器看不到 List。
 * 容易错：以为 onMessage 会收到整批；或者在批量里夹带延迟、事务消息。批量 API 要求同 Topic，
 * 且不能是延迟或事务消息，超限（默认约 4MB）会直接发送失败。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.BATCH,
        consumerGroup = RocketmqTopics.GROUP_BATCH
)
public class BatchListener extends RecordingListener {

    public BatchListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_BATCH);
    }
}
