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
 * 顺序消费：同一 sharding key 进同一队列，队列内一次只处理一条。
 * <p>演示：正文要求第一条睡 400ms、后两条只睡 30ms。完成顺序仍然是 1、2、3。
 * 关键行为：{@code syncSendOrderly} 的 hashKey 只负责选队列；顺序是由消费模式 ORDERLY 锁队列保证的。
 * 第一条没处理完时，同队列后面的消息不会开始。
 * 容易错：换了 hashKey 就换了队列，全局不再有序；顺序消费失败会暂停这条队列（见 #125），
 * 这里把线程数设成 1，避免误以为开了线程池还能并行。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.ORDERLY,
        consumerGroup = RocketmqTopics.GROUP_ORDERLY,
        consumeMode = ConsumeMode.ORDERLY,
        consumeThreadNumber = 1,
        consumeThreadMax = 1
)
public class OrderlyListener extends RecordingListener {

    public OrderlyListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_ORDERLY);
    }

    /**
     * 休眠结束后才记收件箱，所以列表顺序是完成顺序。
     * 队列锁会让后一条一直等到前一条的 onMessage 返回。
     */
    @Override
    protected void beforeAppend(MessageExt message) {
        BodySleep.sleepIfRequested(message);
    }
}
