package com.xiesn.springboot.mq.rocketmq.advanced.consumer;

import com.xiesn.springboot.mq.rocketmq.advanced.config.AdvancedTopics;
import com.xiesn.springboot.mq.rocketmq.advanced.support.AttemptLog;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

/**
 * 重试次数用尽后进入死信。
 * <p>演示：每条消息都抛异常。maxReconsumeTimes=2 时，reconsumeTimes 从 0 开始，
 * 处理完 reconsumeTimes 已经达到 2 的那一次后，客户端把消息发到
 * {@code %DLQ%rmq125-dlq-group}，不再回到原 Topic。
 * delayLevelWhenNextConsume=1，两次重试大约各等 1 秒，避免默认 1s/5s/10s 把演示拖长。
 * 容易错：在原消费组上直接订阅 %DLQ% 自己的死信，既可能把 Topic 提前建错，也会和正在重试的消息缠在一起。
 * 死信要换一个组来查、来重放。死信不会自动回到业务 Topic。</p>
 */
@Component
@RocketMQMessageListener(
        topic = AdvancedTopics.DLQ,
        consumerGroup = AdvancedTopics.GROUP_DLQ,
        maxReconsumeTimes = 2,
        delayLevelWhenNextConsume = 1,
        enableMsgTrace = true,
        customizedTraceTopic = "RMQ_SYS_TRACE_TOPIC"
)
public class DeadLetterListener implements RocketMQListener<MessageExt> {

    private final AttemptLog attemptLog;

    public DeadLetterListener(AttemptLog attemptLog) {
        this.attemptLog = attemptLog;
    }

    @Override
    public void onMessage(MessageExt message) {
        attemptLog.append(AdvancedTopics.CASE_DLQ, message, true);
        throw new IllegalStateException("始终失败，直到进入死信队列");
    }
}
