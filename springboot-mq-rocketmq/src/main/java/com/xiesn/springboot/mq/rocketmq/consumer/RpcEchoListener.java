package com.xiesn.springboot.mq.rocketmq.consumer;

import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQReplyListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 请求-响应：返回值会作为 reply 发回 {@code sendAndReceive}。
 * <p>演示：调用方阻塞等待回复，适合本机演示 RPC，不适合把 MQ 当同步 HTTP 用。
 * 关键行为：监听器必须实现 RocketMQReplyListener。普通 RocketMQListener 没有返回通道，发送方会一直等到超时。
 * 容易错：直接调用 rocketmq-client 5.3.2 的 {@code producer.request}。它的发送成功回调会提前释放等待，
 * 回复随后到达时已经对不上 correlationId。发送侧改为自己登记 correlationId，见 {@code RocketmqCaseService}。
 * 另外 Topic 还没建出来就发请求，消费者要等路由刷新，回复必然超时。</p>
 */
@Component
@RocketMQMessageListener(
        topic = RocketmqTopics.RPC,
        consumerGroup = RocketmqTopics.GROUP_RPC
)
public class RpcEchoListener implements RocketMQReplyListener<String, String> {

    private static final Logger log = LoggerFactory.getLogger(RpcEchoListener.class);

    /**
     * 回复正文加上 pong 前缀。发送方拿到的就是这个返回值。
     * 这里用 String 监听器，拿不到 MessageExt；请求是否执行看日志 {@code [rocketmq] case=rpc}。
     */
    @Override
    public String onMessage(String message) {
        log.info("[rocketmq] case=rpc request={}", message);
        return "pong:" + message;
    }
}
