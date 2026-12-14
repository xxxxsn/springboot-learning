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
 * 并发消费失败后的重投。
 * <p>演示：正文带 {@code |fail} 且 reconsumeTimes 还是 0 时抛异常。Broker 把消息放进
 * {@code %RETRY%消费组}，按 delayLevelWhenNextConsume=1 约 1 秒后再投。同队列的下一条不用等这次成功。
 * 关键行为：延迟级别 0 表示随 Broker 的重试时间表递增（1s、5s、10s…）；设成 1 表示每次都用第 1 档。
 * maxReconsumeTimes 这里设 5，避免这条对照消息进死信。并发模式默认 -1 等于 16 次。
 * 容易错：捕获异常后吃掉。监听器正常返回就是确认，消息不会重投，失败也就看不见了。</p>
 */
@Component
@RocketMQMessageListener(
        topic = AdvancedTopics.RETRY_CONCURRENT,
        consumerGroup = AdvancedTopics.GROUP_RETRY_CONCURRENT,
        consumeMode = ConsumeMode.CONCURRENTLY,
        consumeThreadNumber = 8,
        consumeThreadMax = 8,
        maxReconsumeTimes = 5,
        delayLevelWhenNextConsume = 1,
        enableMsgTrace = true,
        customizedTraceTopic = "RMQ_SYS_TRACE_TOPIC"
)
public class ConcurrentRetryListener implements RocketMQListener<MessageExt> {

    private final AttemptLog attemptLog;

    public ConcurrentRetryListener(AttemptLog attemptLog) {
        this.attemptLog = attemptLog;
    }

    @Override
    public void onMessage(MessageExt message) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        boolean fail = body.contains("|fail") && message.getReconsumeTimes() < 1;
        attemptLog.append(AdvancedTopics.CASE_RETRY_CONCURRENT, message, fail);
        if (fail) {
            throw new IllegalStateException("并发消费第一次失败，同队列其他消息仍可继续");
        }
    }
}
