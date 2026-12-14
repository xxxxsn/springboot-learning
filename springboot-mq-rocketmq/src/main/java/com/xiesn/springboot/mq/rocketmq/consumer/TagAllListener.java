package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * Tag 过滤的对照底账：{@code *} 表示这个组接收全部 Tag。
 * <p>用来证明 OTHER 已经进了 Broker，只是 PAID / CANCEL 两个组按表达式把它丢掉了。
 * 如果没有这个组，OTHER 没被消费时分不清是过滤生效还是发送失败。
 * 容易错：把 {@code *} 理解成「任意一个字符」。这里就是全部 Tag，包括空 Tag。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.TAG,
        consumerGroup = RocketmqTopics.GROUP_TAG_ALL,
        selectorExpression = "*"
)
public class TagAllListener extends RecordingListener {

    public TagAllListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_TAG_ALL);
    }
}
