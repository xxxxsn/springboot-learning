package com.xiesn.springboot.mq.rocketmq.advanced.consumer;

import com.xiesn.springboot.mq.rocketmq.advanced.config.AdvancedTopics;
import com.xiesn.springboot.mq.rocketmq.advanced.support.AttemptLog;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

/**
 * 死信重放的接收端。
 * <p>演示：人工把死信正文再发到业务 Topic。这个组正常确认，不再抛异常。
 * 关键行为：重放是一条新消息，msgId 和原来的不一样。幂等键要继续用业务键，不能用 msgId。
 * 容易错：在死信监听器里处理成功后只返回，原死信消息被确认就从死信队列消失，但业务 Topic 没有新消息，
 * 等于只是把失败记录删了。本案例是「查到死信 → 发到 REPLAY Topic → 由这个监听器执行」。</p>
 */
@Component
@RocketMQMessageListener(
        topic = AdvancedTopics.REPLAY,
        consumerGroup = AdvancedTopics.GROUP_REPLAY,
        enableMsgTrace = true,
        customizedTraceTopic = "RMQ_SYS_TRACE_TOPIC"
)
public class ReplayListener implements RocketMQListener<MessageExt> {

    private final AttemptLog attemptLog;

    public ReplayListener(AttemptLog attemptLog) {
        this.attemptLog = attemptLog;
    }

    @Override
    public void onMessage(MessageExt message) {
        attemptLog.append(AdvancedTopics.CASE_REPLAY, message, false);
    }
}
