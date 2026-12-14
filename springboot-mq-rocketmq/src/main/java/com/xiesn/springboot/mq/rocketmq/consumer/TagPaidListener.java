package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * Tag 过滤：只收 PAID。
 * <p>演示：同一 Topic 上，表达式 {@code PAID} 收不到 CANCEL 和 OTHER。
 * 关键行为：过滤发生在 Broker 投递时。Tag 写在 destination 的 {@code topic:PAID}，不是写在正文里。
 * 容易错：一个消费组只能有一条订阅表达式。同一个组里再挂一个 {@code CANCEL} 监听器，后启动的会把前面的订阅覆盖掉，
 * 表现为「两个监听器收成一样」。对照监听器必须用不同的 consumerGroup。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.TAG,
        consumerGroup = RocketmqTopics.GROUP_TAG_PAID,
        selectorExpression = "PAID"
)
public class TagPaidListener extends RecordingListener {

    public TagPaidListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_TAG_PAID);
    }
}
