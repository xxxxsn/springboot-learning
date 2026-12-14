package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * Tag 过滤对照：只收 CANCEL。
 * <p>和 PAID 监听器订阅同一 Topic、不同消费组。PAID 消息不应出现在这里。
 * 容易错：表达式写成 {@code PAID,CANCEL}。Tag 的或关系是 {@code PAID || CANCEL}，逗号不会被当成或。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.TAG,
        consumerGroup = RocketmqTopics.GROUP_TAG_CANCEL,
        selectorExpression = "CANCEL"
)
public class TagCancelListener extends RecordingListener {

    public TagCancelListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_TAG_CANCEL);
    }
}
