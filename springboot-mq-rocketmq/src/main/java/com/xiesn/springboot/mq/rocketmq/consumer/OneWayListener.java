package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * 单向发送的消费端。
 * <p>演示：{@code sendOneWay} 写完网络缓冲区就返回，没有 SendResult，发送失败也不重试。
 * 关键行为：本机 Broker 正常时通常仍能收到；NameServer 或 Broker 不可达时消息直接丢，调用方无感知。
 * 容易错：用它发订单、支付。只适合日志、埋点这类丢了可以接受的数据。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.ONEWAY,
        consumerGroup = RocketmqTopics.GROUP_ONEWAY
)
public class OneWayListener extends RecordingListener {

    public OneWayListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_ONEWAY);
    }
}
