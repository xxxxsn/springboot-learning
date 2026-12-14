package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * RocketMQ 5 任意定时：{@code syncSendDelayTimeSeconds}。
 * <p>演示：延迟秒数写在消息上，不再对齐 18 个档位。本案例固定延迟 2 秒。
 * 关键行为：rocketmq-spring 注明该方法只在 Broker 5.0 及以上生效。4.x Broker 会忽略或发送失败。
 * 本模块的 Broker 镜像 / 二进制都是 5.3.2。
 * 容易错：和延迟级别混用。级别走 DELAY 属性，任意定时走 TIMER_DELAY_SEC，两条 API 不要叠在同一条消息上。
 * 时间轮的实际投递可能晚于请求的秒数，尤其是 Broker 正在对齐大量订阅的时候，不能把 2 秒理解成精确闹钟。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.DELAY_SECONDS,
        consumerGroup = RocketmqTopics.GROUP_DELAY_SECONDS
)
public class DelaySecondsListener extends RecordingListener {

    public DelaySecondsListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_DELAY_SECONDS);
    }
}
