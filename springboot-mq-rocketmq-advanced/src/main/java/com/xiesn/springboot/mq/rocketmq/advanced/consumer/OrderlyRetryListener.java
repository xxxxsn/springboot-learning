package com.xiesn.springboot.mq.rocketmq.advanced.consumer;

import com.xiesn.springboot.mq.rocketmq.advanced.config.AdvancedTopics;
import com.xiesn.springboot.mq.rocketmq.advanced.support.AttemptLog;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.ConsumeMode;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * 顺序消费失败后的暂停重试。
 * <p>演示：和并发案例一样，第一条先失败一次。区别是 ORDERLY 会锁住当前队列
 * {@code suspendCurrentQueueTimeMillis} 毫秒，后面的消息即使已经在同一个队列里也不会被处理。
 * 关键行为：delayLevelWhenNextConsume 对顺序消费不起作用，间隔看 suspendCurrentQueueTimeMillis，
 * 合法范围 10 到 30000 毫秒。顺序模式的 maxReconsumeTimes 默认是 Integer.MAX_VALUE，
 * 不改的话会一直暂停，不会进死信。这里显式设成 5，只为了失败一次后还能放行。
 * 容易错：用并发消费的重试时间表去估顺序消费的下一次时间；或者失败后继续拉同一条队列的后续消息。</p>
 */
@Component
@RocketMQMessageListener(
        topic = AdvancedTopics.RETRY_ORDERLY,
        consumerGroup = AdvancedTopics.GROUP_RETRY_ORDERLY,
        consumeMode = ConsumeMode.ORDERLY,
        consumeThreadNumber = 1,
        consumeThreadMax = 1,
        maxReconsumeTimes = 5,
        suspendCurrentQueueTimeMillis = 1000,
        enableMsgTrace = true,
        customizedTraceTopic = "RMQ_SYS_TRACE_TOPIC"
)
public class OrderlyRetryListener implements RocketMQListener<MessageExt> {

    private final AttemptLog attemptLog;

    public OrderlyRetryListener(AttemptLog attemptLog) {
        this.attemptLog = attemptLog;
    }

    @Override
    public void onMessage(MessageExt message) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        boolean fail = body.contains("|fail") && message.getReconsumeTimes() < 1;
        attemptLog.append(AdvancedTopics.CASE_RETRY_ORDERLY, message, fail);
        if (fail) {
            throw new IllegalStateException("顺序消费第一次失败，当前队列暂停");
        }
    }
}
