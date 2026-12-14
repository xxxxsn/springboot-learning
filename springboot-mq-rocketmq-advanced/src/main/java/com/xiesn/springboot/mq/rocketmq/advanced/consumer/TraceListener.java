package com.xiesn.springboot.mq.rocketmq.advanced.consumer;

import com.xiesn.springboot.mq.rocketmq.advanced.config.AdvancedTopics;
import com.xiesn.springboot.mq.rocketmq.advanced.support.AttemptLog;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

/**
 * 打开消费轨迹的普通监听器。
 * <p>演示：enableMsgTrace=true 之后，消费前和消费后会各写一条轨迹到 RMQ_SYS_TRACE_TOPIC。
 * 生产者侧还要 rocketmq.producer.enable-msg-trace=true，否则只有消费、没有 Pub。
 * 关键行为：轨迹是异步发送的，消息已经消费完，轨迹 Topic 里可能还要再等一会儿。
 * 容易错：只在注解上打开、生产者配置仍是 false，查询时只有 SubBefore/SubAfter；
 * 或者去业务 Topic 里找轨迹。轨迹不在业务 Topic，在 RMQ_SYS_TRACE_TOPIC。</p>
 */
@Component
@RocketMQMessageListener(
        topic = AdvancedTopics.TRACE,
        consumerGroup = AdvancedTopics.GROUP_TRACE,
        enableMsgTrace = true,
        customizedTraceTopic = "RMQ_SYS_TRACE_TOPIC"
)
public class TraceListener implements RocketMQListener<MessageExt> {

    private final AttemptLog attemptLog;

    public TraceListener(AttemptLog attemptLog) {
        this.attemptLog = attemptLog;
    }

    @Override
    public void onMessage(MessageExt message) {
        attemptLog.append(AdvancedTopics.CASE_TRACE, message, false);
    }
}
