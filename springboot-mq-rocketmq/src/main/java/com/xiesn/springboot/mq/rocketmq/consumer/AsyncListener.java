package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import com.xiesn.springboot.mq.rocketmq.support.RecordingListener;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * 异步发送的消费端。
 * <p>演示：{@code asyncSend} 的 SendCallback 在客户端线程池里回调，和这里的监听器不是同一个线程。
 * 关键行为：回调 onSuccess 表示 Broker 已接受；本监听器执行才表示消费。两者都可能失败，要分开看。
 * 容易错：在 HTTP 线程里调用 asyncSend 后立刻读收件箱，回调和消费都还没发生；
 * 另外回调抛异常不会自动再发业务消息。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.ASYNC,
        consumerGroup = RocketmqTopics.GROUP_ASYNC
)
public class AsyncListener extends RecordingListener {

    public AsyncListener(DeliveryLog deliveryLog) {
        super(deliveryLog, RocketmqTopics.CASE_ASYNC);
    }
}
