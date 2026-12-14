package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * 延迟级别消费端。
 * <p>演示：{@code syncSend(..., timeout, delayLevel)} 使用 Broker 的 messageDelayLevel。
 * 默认 18 档从 1s 到 2h，1 档是 1 秒。时间没到，这个监听器不会被调用。
 * 容易错：把档位当成秒数，写成 delayLevel=10 以为是 10 秒，实际第 10 档是 6 分钟；
 * 改了 Broker 的 messageDelayLevel 后档位含义会变，代码里的数字不会跟着变。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.DELAY_LEVEL,
        consumerGroup = RocketmqTopics.GROUP_DELAY_LEVEL
)
public class DelayLevelListener extends RecordingListener {

    public DelayLevelListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_DELAY_LEVEL);
    }
}
