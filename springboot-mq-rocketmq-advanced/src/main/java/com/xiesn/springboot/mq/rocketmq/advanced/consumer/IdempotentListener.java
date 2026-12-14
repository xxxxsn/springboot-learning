package com.xiesn.springboot.mq.rocketmq.advanced.consumer;

import com.xiesn.springboot.mq.rocketmq.advanced.config.AdvancedTopics;
import com.xiesn.springboot.mq.rocketmq.advanced.support.AttemptLog;
import com.xiesn.springboot.mq.rocketmq.advanced.support.MemoryIdempotentStore;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 用业务键做内存幂等。
 * <p>演示：两条消息 KEYS 相同。第一条 tryApply 成功并确认；第二条直接确认，业务不再执行。
 * 两次都会出现在尝试日志里，但 applied 只有一次。正常返回是必须的，否则第二条还会重试。
 * 容易错：用 msgId 当幂等键。重投的 msgId 可能相同，但生产者超时重发是另一条消息，msgId 不同，挡不住。
 * 业务键要在发送时放进 KEYS。另外这张表重启就丢，见 MemoryIdempotentStore。</p>
 */
@Component
@RocketMQMessageListener(
        topic = AdvancedTopics.IDEMPOTENT,
        consumerGroup = AdvancedTopics.GROUP_IDEMPOTENT,
        enableMsgTrace = true,
        customizedTraceTopic = "RMQ_SYS_TRACE_TOPIC"
)
public class IdempotentListener implements RocketMQListener<MessageExt> {

    private static final Logger log = LoggerFactory.getLogger(IdempotentListener.class);

    private final AttemptLog attemptLog;
    private final MemoryIdempotentStore store;

    public IdempotentListener(AttemptLog attemptLog, MemoryIdempotentStore store) {
        this.attemptLog = attemptLog;
        this.store = store;
    }

    @Override
    public void onMessage(MessageExt message) {
        String key = message.getKeys() == null ? message.getMsgId() : message.getKeys();
        boolean applied = store.tryApply(key);
        attemptLog.append(AdvancedTopics.CASE_IDEMPOTENT, message, false);
        if (!applied) {
            log.info("[rocketmq-advanced] 重复投递已跳过 key={}", key);
        }
    }
}
