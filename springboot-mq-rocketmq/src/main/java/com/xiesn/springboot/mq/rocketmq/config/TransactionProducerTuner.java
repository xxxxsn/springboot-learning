package com.xiesn.springboot.mq.rocketmq.config;

import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 在生产者 start 之前钉死客户端 IP，并关掉 VIP 通道。
 * <p>这台机器同时有 127.0.0.1 和容器网卡。RocketMQ 默认把 clientId 写成非回环地址，
 * 请求-响应的回复却要按这个 clientId 找回发送连接。Broker 上的连接来自 127.0.0.1 时就会报
 * {@code channel of <172.x@...>} not found，sendAndReceive 立刻失败。
 * 必须在 {@code producer.start()} 之前设置，clientId 只在启动时生成一次。
 * 事务回查间隔不在这里，看 broker.conf 的 transactionCheckInterval。</p>
 */
@Configuration
public class TransactionProducerTuner {

    private static final Logger log = LoggerFactory.getLogger(TransactionProducerTuner.class);

    /**
     * @return 在 RocketMQTemplate 初始化（内部会 start 生产者）之前改客户端地址
     */
    @Bean
    public static BeanPostProcessor rocketMqProducerAddress() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof RocketMQTemplate template && template.getProducer() != null) {
                    DefaultMQProducer producer = template.getProducer();
                    producer.setClientIP("127.0.0.1");
                    producer.setVipChannelEnabled(false);
                    log.info("[rocketmq] 生产者 clientIP=127.0.0.1，VIP 通道已关闭");
                }
                return bean;
            }
        };
    }
}
