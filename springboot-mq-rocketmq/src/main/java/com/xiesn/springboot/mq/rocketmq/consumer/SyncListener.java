package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * 普通消息 + 同步发送的消费端。
 * <p>演示：生产者 {@code syncSend} 拿到 SEND_OK 之后，集群消费组里的这个监听器收到正文。
 * 关键行为：SendResult 只说明 Broker 落盘，不说明消费者已经处理。消费者没启动时消息会堆在队列里。
 * 容易错：把 SEND_OK 当成业务成功；同步发送内部还会按 retry-times-when-send-failed 重试，
 * 超时边缘可能发出两条，消费端要按业务键去重（去重演示在 #125）。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.SYNC,
        consumerGroup = RocketmqTopics.GROUP_SYNC
)
public class SyncListener extends RecordingListener {

    public SyncListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_SYNC);
    }
}
