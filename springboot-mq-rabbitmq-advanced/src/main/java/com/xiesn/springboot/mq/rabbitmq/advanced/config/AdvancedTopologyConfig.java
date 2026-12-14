package com.xiesn.springboot.mq.rabbitmq.advanced.config;

import com.xiesn.springboot.mq.rabbitmq.advanced.support.AdvancedNames;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 确认、死信、延迟持有队列的拓扑。
 * <p>
 * 死信不会自动出现，只有队列声明了 x-dead-letter-exchange，并且消息满足下面之一，broker 才会把它转走：
 * <ul>
 *     <li>rejected：消费者 basicReject / basicNack 且 requeue=false，或监听方法抛异常且容器不重新入队</li>
 *     <li>expired：消息或队列 TTL 到了，而且这条消息还没被消费。过期消息只有排到队头才会被检查</li>
 *     <li>maxlen：队列长度超过 x-max-length，多出来的从队头挤走（x-overflow=drop-head）</li>
 * </ul>
 * 延迟（不装插件的做法）就是把「持有队列」的死信交换机指到真正的业务队列，再给消息设过期时间。
 * 到期后 reason=expired，但业务上把它看成延迟投递。
 * <p>
 * 插件交换机不在这里声明。插件没装时声明 x-delayed-message 会把 channel 关掉，所以改到启动后再探测。
 */
@Configuration
public class AdvancedTopologyConfig {

    /**
     * @return 给「能路由」和「不能路由」做对照的 direct 交换机
     */
    @Bean
    public DirectExchange confirmExchange() {
        return new DirectExchange(AdvancedNames.CONFIRM_EXCHANGE, true, false);
    }

    /**
     * @return 所有死信和 TTL 延迟的目标交换机。不同类型用不同 routing key 分开
     */
    @Bean
    public DirectExchange deadLetterExchange() {
        return new DirectExchange(AdvancedNames.DLX, true, false);
    }

    /**
     * @return 确认成功时应该进入的队列
     */
    @Bean
    public Queue confirmQueue() {
        return classic(AdvancedNames.CONFIRM_QUEUE);
    }

    /**
     * @param queue    确认队列
     * @param exchange 确认交换机
     * @return 只有 routing key = ok 才进队。别的 key 会触发 publisher return
     */
    @Bean
    public Binding confirmBinding(Queue confirmQueue, DirectExchange confirmExchange) {
        return BindingBuilder.bind(confirmQueue).to(confirmExchange).with(AdvancedNames.RK_OK);
    }

    /**
     * @return 手动 ack 队列。没有死信交换机：如果 nack 且不重新入队，消息会被直接丢弃
     */
    @Bean
    public Queue ackQueue() {
        return classic(AdvancedNames.ACK_QUEUE);
    }

    /**
     * @return 演示 nack 后重新入队。同样不挂死信，避免第一次失败就被转走
     */
    @Bean
    public Queue requeueQueue() {
        return classic(AdvancedNames.REQUEUE_QUEUE);
    }

    /**
     * @return 业务拒绝后死信到 reject 队列
     */
    @Bean
    public Queue rejectQueue() {
        return deadLetter(AdvancedNames.REJECT_QUEUE, AdvancedNames.RK_REJECT);
    }

    /**
     * @return 拒绝死信的落点。死信队列自己不要再挂死信，否则失败会绕圈
     */
    @Bean
    public Queue rejectDlq() {
        return classic(AdvancedNames.REJECT_DLQ);
    }

    /**
     * @param queue    拒绝死信队列
     * @param exchange 死信交换机
     * @return routing key = reject
     */
    @Bean
    public Binding rejectDlqBinding(Queue rejectDlq, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(rejectDlq).to(deadLetterExchange).with(AdvancedNames.RK_REJECT);
    }

    /**
     * 没有消费者。消息靠 per-message expiration 过期后死信，用来观察 reason=expired。
     *
     * @return TTL 队列
     */
    @Bean
    public Queue ttlQueue() {
        return deadLetter(AdvancedNames.TTL_QUEUE, AdvancedNames.RK_TTL);
    }

    /**
     * @return 过期死信队列
     */
    @Bean
    public Queue ttlDlq() {
        return classic(AdvancedNames.TTL_DLQ);
    }

    /**
     * @param queue    过期死信队列
     * @param exchange 死信交换机
     * @return routing key = ttl
     */
    @Bean
    public Binding ttlDlqBinding(Queue ttlDlq, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(ttlDlq).to(deadLetterExchange).with(AdvancedNames.RK_TTL);
    }

    /**
     * 最多留 1 条。第二条进来时，队头那条以 reason=maxlen 死信。
     * 这个队列不能有消费者，否则消息会先被消费，长度永远不会超。
     *
     * @return 有长度上限的队列
     */
    @Bean
    public Queue maxlenQueue() {
        return QueueBuilder.durable(AdvancedNames.MAXLEN_QUEUE)
                .withArgument("x-queue-type", "classic")
                .withArgument("x-dead-letter-exchange", AdvancedNames.DLX)
                .withArgument("x-dead-letter-routing-key", AdvancedNames.RK_MAXLEN)
                .withArgument("x-max-length", 1)
                .withArgument("x-overflow", "drop-head")
                .build();
    }

    /**
     * @return 长度溢出的死信队列
     */
    @Bean
    public Queue maxlenDlq() {
        return classic(AdvancedNames.MAXLEN_DLQ);
    }

    /**
     * @param queue    长度死信队列
     * @param exchange 死信交换机
     * @return routing key = maxlen
     */
    @Bean
    public Binding maxlenDlqBinding(Queue maxlenDlq, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(maxlenDlq).to(deadLetterExchange).with(AdvancedNames.RK_MAXLEN);
    }

    /**
     * 延迟持有队列：不消费它。消息带 expiration，到期后死信到业务队列。
     * 这就是没装延迟插件时的延迟语义。队头没过期时，后面更短的消息也出不去。
     *
     * @return 持有队列
     */
    @Bean
    public Queue delayHoldQueue() {
        return deadLetter(AdvancedNames.DELAY_HOLD, AdvancedNames.RK_DELAY);
    }

    /**
     * @return 延迟到期后的业务队列
     */
    @Bean
    public Queue delayReadyQueue() {
        return classic(AdvancedNames.DELAY_READY);
    }

    /**
     * @param queue    业务队列
     * @param exchange 死信交换机
     * @return routing key = delay.ready
     */
    @Bean
    public Binding delayReadyBinding(Queue delayReadyQueue, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(delayReadyQueue).to(deadLetterExchange).with(AdvancedNames.RK_DELAY);
    }

    /**
     * @return 幂等消费队列。重复消息在消费者里 ack 掉，不靠死信
     */
    @Bean
    public Queue idempotentQueue() {
        return classic(AdvancedNames.IDEMPOTENT_QUEUE);
    }

    /**
     * @return 始终处理失败的队列。配了 RejectAndDontRequeueRecoverer 时，耗尽后死信
     */
    @Bean
    public Queue retryQueue() {
        return deadLetter(AdvancedNames.RETRY_QUEUE, AdvancedNames.RK_RETRY);
    }

    /**
     * 不挂死信。配合没有 MessageRecoverer 的重试容器，用来观察消息被 ack 丢掉。
     *
     * @return 丢弃队列
     */
    @Bean
    public Queue retryDropQueue() {
        return classic(AdvancedNames.RETRY_DROP_QUEUE);
    }

    /**
     * @return 重试耗尽的死信队列
     */
    @Bean
    public Queue retryDlq() {
        return classic(AdvancedNames.RETRY_DLQ);
    }

    /**
     * @param queue    重试死信队列
     * @param exchange 死信交换机
     * @return routing key = retry
     */
    @Bean
    public Binding retryDlqBinding(Queue retryDlq, DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(retryDlq).to(deadLetterExchange).with(AdvancedNames.RK_RETRY);
    }

    private static Queue classic(String name) {
        return QueueBuilder.durable(name)
                .withArgument("x-queue-type", "classic")
                .build();
    }

    private static Queue deadLetter(String name, String routingKey) {
        return QueueBuilder.durable(name)
                .withArgument("x-queue-type", "classic")
                .withArgument("x-dead-letter-exchange", AdvancedNames.DLX)
                .withArgument("x-dead-letter-routing-key", routingKey)
                .build();
    }
}
