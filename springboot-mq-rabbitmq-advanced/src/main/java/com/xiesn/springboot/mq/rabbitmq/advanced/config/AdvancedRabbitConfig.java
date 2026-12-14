package com.xiesn.springboot.mq.rabbitmq.advanced.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.amqp.support.converter.DefaultJackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 生产者确认模板，以及只给「重试后进死信」用的监听容器。
 * <p>
 * Boot 仍会创建名为 rabbitListenerContainerFactory 的默认容器（条件是这个名字还没被占）。
 * 默认容器给手动 ack 和普通自动 ack 用。重试容器单独配，避免所有监听器都重试 3 次。
 */
@Configuration
public class AdvancedRabbitConfig {

    private static final Logger log = LoggerFactory.getLogger(AdvancedRabbitConfig.class);

    /**
     * 监听方法参数是具体类型时，默认用方法签名推断，不靠 __TypeId__。
     * 仍然信任本模块 model 包，防止以后改成按消息头还原类型时被拒绝。
     *
     * @return JSON 转换器
     */
    @Bean
    public Jackson2JsonMessageConverter rabbitJsonMessageConverter() {
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter();
        DefaultJackson2JavaTypeMapper typeMapper = new DefaultJackson2JavaTypeMapper();
        typeMapper.addTrustedPackages("com.xiesn.springboot.mq.rabbitmq.advanced.model");
        converter.setJavaTypeMapper(typeMapper);
        return converter;
    }

    /**
     * 替换 Boot 的 RabbitTemplate，才能同时挂上 confirm 和 return 回调。
     * publisher-confirm-type 和 publisher-returns 配在连接工厂上，mandatory 必须配在模板上。
     * <p>
     * confirm 的 ack 只表示 broker 收下了这条发布。它不等于已经路由进队列，更不等于消费者处理成功。
     * 路由失败且 mandatory=true 时，先收到 return（常见 replyText=NO_ROUTE），随后 confirm 仍然是 ack。
     * nack（ack=false）出现在 broker 处理不了这次发布时，例如交换机不存在导致 channel 被关闭。
     *
     * @param connectionFactory 连接工厂
     * @param converter         JSON 转换器
     * @return 带确认回调的模板
     */
    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory,
                                         Jackson2JsonMessageConverter converter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(converter);
        template.setMandatory(true);
        template.setReturnsCallback(returned -> log.info(
                "[rabbitmq-advanced] return 未路由的消息被退回 exchange={} routingKey={} replyCode={} replyText={}",
                returned.getExchange(), returned.getRoutingKey(), returned.getReplyCode(), returned.getReplyText()));
        template.setConfirmCallback((correlation, ack, cause) -> log.info(
                "[rabbitmq-advanced] confirm id={} ack={} cause={}",
                correlation == null ? null : correlation.getId(), ack, cause));
        return template;
    }

    /**
     * 业务方法每次都抛异常。拦截器在同一条投递上最多试 3 次（内存重试，不重新入队）。
     * <p>
     * 必须设置 {@link RejectAndDontRequeueRecoverer}。Spring AMQP 3.2 的无状态重试在没有
     * {@code MessageRecoverer} 时，会打「Message(s) dropped on recovery」并返回 null，
     * 容器把它当成成功并 ack，消息直接消失，死信交换机收不到。
     * 这个 recoverer 抛出 {@code AmqpRejectAndDontRequeueException}，容器才拒绝且不重新入队，
     * 队列上的死信交换机才能以 reason=rejected 接住。
     * <p>
     * 对照工厂 {@code dropRetryContainerFactory} 故意不设 recoverer，用来看消息被丢掉。
     * 不要和手动 ack 混用：重试拦截器假设由容器负责确认。
     *
     * @param connectionFactory 连接工厂
     * @param converter         JSON 转换器
     * @return 重试容器
     */
    @Bean(name = "retryContainerFactory")
    public SimpleRabbitListenerContainerFactory retryContainerFactory(ConnectionFactory connectionFactory,
                                                                      Jackson2JsonMessageConverter converter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(converter);
        factory.setPrefetchCount(1);
        factory.setDefaultRequeueRejected(false);
        factory.setAdviceChain(RetryInterceptorBuilder.stateless()
                .maxAttempts(3)
                .backOffOptions(20, 1.0, 100)
                .recoverer(new RejectAndDontRequeueRecoverer())
                .build());
        return factory;
    }

    /**
     * 和重试进死信的工厂同一套次数，但不设 recoverer。
     * 耗尽后拦截器吞掉异常，容器 ack，消息不会进入死信。
     *
     * @param connectionFactory 连接工厂
     * @param converter         JSON 转换器
     * @return 会把失败消息丢掉的重试容器
     */
    @Bean(name = "dropRetryContainerFactory")
    public SimpleRabbitListenerContainerFactory dropRetryContainerFactory(ConnectionFactory connectionFactory,
                                                                          Jackson2JsonMessageConverter converter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(converter);
        factory.setPrefetchCount(1);
        factory.setDefaultRequeueRejected(false);
        factory.setAdviceChain(RetryInterceptorBuilder.stateless()
                .maxAttempts(3)
                .backOffOptions(20, 1.0, 100)
                .build());
        return factory;
    }
}
