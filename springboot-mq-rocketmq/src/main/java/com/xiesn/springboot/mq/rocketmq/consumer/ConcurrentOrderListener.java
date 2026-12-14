package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.BodySleep;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.ConsumeMode;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * 并发消费对照：发送侧用同一个 sharding key，消费侧不锁队列。
 * <p>演示：三条消息进同一队列，但第一条睡 400ms 时，后两条可以先处理完。收件箱顺序不再是 1、2、3。
 * 关键行为：并发模式下同一队列的一个拉取批次会拆给线程池。consumeThreadMax 只有 1 时看起来仍像有序，
 * 那是线程不够，不是 Broker 保证了顺序。
 * 容易错：只把发送改成 syncSendOrderly 就认为消费有序。选队列和消费模式是两件事。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.CONCURRENT,
        consumerGroup = RocketmqTopics.GROUP_CONCURRENT,
        consumeMode = ConsumeMode.CONCURRENTLY,
        consumeThreadNumber = 8,
        consumeThreadMax = 8
)
public class ConcurrentOrderListener extends RecordingListener {

    public ConcurrentOrderListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_CONCURRENT);
    }

    /**
     * 休眠结束后才记录。第一条睡 400ms 时，后两条可以先记入收件箱。
     */
    @Override
    protected void beforeAppend(MessageExt message) {
        BodySleep.sleepIfRequested(message);
    }
}
