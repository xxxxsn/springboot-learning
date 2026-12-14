package com.xiesn.springboot.mq.rabbitmq.config;

import com.xiesn.springboot.mq.rabbitmq.support.RabbitNames;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.HeadersExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.DefaultJackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

/**
 * 声明五种模式用到的队列、交换机和绑定。
 * <p>
 * 默认交换机不用声明：broker 里名字是空字符串，每个队列自动以队列名作为 routing key 绑上去。
 * 简单模式、工作队列走它。fanout / direct / topic / headers 各自一个交换机。
 * <p>
 * 队列显式指定 {@code x-queue-type=classic}。RabbitMQ 4 起默认队列类型可能是 quorum，
 * 教学案例固定 classic，避免换版本后参数语义变了。
 * <p>
 * 本模块用自动确认（{@code AcknowledgeMode.AUTO}）：监听方法正常返回，容器才 ack；
 * 抛异常则拒绝且不重新入队（见 application.yml）。确认、拒绝、死信的细部在 #120。
 */
@Configuration
public class RabbitTopologyConfig {

    /**
     * JSON 转换器。监听方法的参数是具体类型时，Spring AMQP 默认用方法签名推断类型（INFERRED），
     * 不依赖消息头里的 {@code __TypeId__}。仍把本模块的 model 包加入信任列表，避免以后改成 TYPE_ID 时被拒绝反序列化。
     *
     * @return 消息转换器
     */
    @Bean
    public Jackson2JsonMessageConverter rabbitJsonMessageConverter() {
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter();
        DefaultJackson2JavaTypeMapper typeMapper = new DefaultJackson2JavaTypeMapper();
        typeMapper.addTrustedPackages("com.xiesn.springboot.mq.rabbitmq.model");
        converter.setJavaTypeMapper(typeMapper);
        return converter;
    }

    /**
     * @return 简单队列。默认交换机 + routing key = 队列名
     */
    @Bean
    public Queue simpleQueue() {
        return classicQueue(RabbitNames.SIMPLE_QUEUE);
    }

    /**
     * @return 工作队列。一个队列、两个竞争消费者，见监听器的 concurrency
     */
    @Bean
    public Queue workQueue() {
        return classicQueue(RabbitNames.WORK_QUEUE);
    }

    /**
     * @return fanout 交换机。发布订阅：绑上的队列各拿一份，routing key 被忽略
     */
    @Bean
    public FanoutExchange fanoutExchange() {
        return new FanoutExchange(RabbitNames.FANOUT_EXCHANGE, true, false);
    }

    /**
     * @return 订阅者：邮件
     */
    @Bean
    public Queue fanoutEmailQueue() {
        return classicQueue(RabbitNames.FANOUT_EMAIL_QUEUE);
    }

    /**
     * @return 订阅者：短信
     */
    @Bean
    public Queue fanoutSmsQueue() {
        return classicQueue(RabbitNames.FANOUT_SMS_QUEUE);
    }

    /**
     * @param queue    邮件队列
     * @param exchange fanout
     * @return 绑定。fanout 没有 routing key
     */
    @Bean
    public Binding fanoutEmailBinding(Queue fanoutEmailQueue, FanoutExchange fanoutExchange) {
        return BindingBuilder.bind(fanoutEmailQueue).to(fanoutExchange);
    }

    /**
     * @param queue    短信队列
     * @param exchange fanout
     * @return 绑定
     */
    @Bean
    public Binding fanoutSmsBinding(Queue fanoutSmsQueue, FanoutExchange fanoutExchange) {
        return BindingBuilder.bind(fanoutSmsQueue).to(fanoutExchange);
    }

    /**
     * @return direct 交换机。routing key 必须整段相等
     */
    @Bean
    public DirectExchange directExchange() {
        return new DirectExchange(RabbitNames.DIRECT_EXCHANGE, true, false);
    }

    /**
     * @return 只收 order
     */
    @Bean
    public Queue directOrderQueue() {
        return classicQueue(RabbitNames.DIRECT_ORDER_QUEUE);
    }

    /**
     * @return 只收 pay
     */
    @Bean
    public Queue directPayQueue() {
        return classicQueue(RabbitNames.DIRECT_PAY_QUEUE);
    }

    /**
     * @return 订单和支付都收一份，用来演示「一个 key 复制到多个队列」
     */
    @Bean
    public Queue directAuditQueue() {
        return classicQueue(RabbitNames.DIRECT_AUDIT_QUEUE);
    }

    /**
     * @param queue    订单队列
     * @param exchange direct
     * @return order 绑定
     */
    @Bean
    public Binding directOrderBinding(Queue directOrderQueue, DirectExchange directExchange) {
        return BindingBuilder.bind(directOrderQueue).to(directExchange).with(RabbitNames.RK_ORDER);
    }

    /**
     * @param queue    支付队列
     * @param exchange direct
     * @return pay 绑定
     */
    @Bean
    public Binding directPayBinding(Queue directPayQueue, DirectExchange directExchange) {
        return BindingBuilder.bind(directPayQueue).to(directExchange).with(RabbitNames.RK_PAY);
    }

    /**
     * @param queue    审计队列
     * @param exchange direct
     * @return 审计也收 order
     */
    @Bean
    public Binding directAuditOrderBinding(Queue directAuditQueue, DirectExchange directExchange) {
        return BindingBuilder.bind(directAuditQueue).to(directExchange).with(RabbitNames.RK_ORDER);
    }

    /**
     * @param queue    审计队列
     * @param exchange direct
     * @return 审计也收 pay
     */
    @Bean
    public Binding directAuditPayBinding(Queue directAuditQueue, DirectExchange directExchange) {
        return BindingBuilder.bind(directAuditQueue).to(directExchange).with(RabbitNames.RK_PAY);
    }

    /**
     * @return topic 交换机。{@code *} 一个词，{@code #} 零到多个词
     */
    @Bean
    public TopicExchange topicExchange() {
        return new TopicExchange(RabbitNames.TOPIC_EXCHANGE, true, false);
    }

    /**
     * @return 绑定 {@code order.#}
     */
    @Bean
    public Queue topicOrderQueue() {
        return classicQueue(RabbitNames.TOPIC_ORDER_QUEUE);
    }

    /**
     * @return 绑定 {@code *.pay.*}
     */
    @Bean
    public Queue topicPayQueue() {
        return classicQueue(RabbitNames.TOPIC_PAY_QUEUE);
    }

    /**
     * @return 绑定 {@code #}，所有 topic 消息都会复制一份到这里
     */
    @Bean
    public Queue topicAllQueue() {
        return classicQueue(RabbitNames.TOPIC_ALL_QUEUE);
    }

    /**
     * @param queue    订单主题队列
     * @param exchange topic
     * @return {@code order.#}
     */
    @Bean
    public Binding topicOrderBinding(Queue topicOrderQueue, TopicExchange topicExchange) {
        return BindingBuilder.bind(topicOrderQueue).to(topicExchange).with(RabbitNames.TOPIC_ORDER_PATTERN);
    }

    /**
     * @param queue    支付主题队列
     * @param exchange topic
     * @return {@code *.pay.*}
     */
    @Bean
    public Binding topicPayBinding(Queue topicPayQueue, TopicExchange topicExchange) {
        return BindingBuilder.bind(topicPayQueue).to(topicExchange).with(RabbitNames.TOPIC_PAY_PATTERN);
    }

    /**
     * @param queue    全量队列
     * @param exchange topic
     * @return {@code #}
     */
    @Bean
    public Binding topicAllBinding(Queue topicAllQueue, TopicExchange topicExchange) {
        return BindingBuilder.bind(topicAllQueue).to(topicExchange).with(RabbitNames.TOPIC_ALL_PATTERN);
    }

    /**
     * @return headers 交换机。匹配的是消息头，不是 routing key
     */
    @Bean
    public HeadersExchange headersExchange() {
        return new HeadersExchange(RabbitNames.HEADERS_EXCHANGE, true, false);
    }

    /**
     * @return x-match=all，format=pdf 且 type=report 才收
     */
    @Bean
    public Queue headersAllQueue() {
        return classicQueue(RabbitNames.HEADERS_ALL_QUEUE);
    }

    /**
     * @return x-match=any，format=pdf 或 type=report 就收
     */
    @Bean
    public Queue headersAnyQueue() {
        return classicQueue(RabbitNames.HEADERS_ANY_QUEUE);
    }

    /**
     * @param queue    all 队列
     * @param exchange headers
     * @return 两个头都要相等
     */
    @Bean
    public Binding headersAllBinding(Queue headersAllQueue, HeadersExchange headersExchange) {
        return BindingBuilder.bind(headersAllQueue).to(headersExchange)
                .whereAll(headerMatchValues())
                .match();
    }

    /**
     * @param queue    any 队列
     * @param exchange headers
     * @return 命中其中一个头即可
     */
    @Bean
    public Binding headersAnyBinding(Queue headersAnyQueue, HeadersExchange headersExchange) {
        return BindingBuilder.bind(headersAnyQueue).to(headersExchange)
                .whereAny(headerMatchValues())
                .match();
    }

    private static Queue classicQueue(String name) {
        return QueueBuilder.durable(name)
                .withArgument("x-queue-type", "classic")
                .build();
    }

    private static Map<String, Object> headerMatchValues() {
        return Map.of(
                RabbitNames.HEADER_FORMAT, RabbitNames.HEADER_FORMAT_PDF,
                RabbitNames.HEADER_TYPE, RabbitNames.HEADER_TYPE_REPORT
        );
    }
}
