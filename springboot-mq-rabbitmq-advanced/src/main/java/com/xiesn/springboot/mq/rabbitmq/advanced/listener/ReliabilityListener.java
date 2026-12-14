package com.xiesn.springboot.mq.rabbitmq.advanced.listener;

import com.rabbitmq.client.Channel;
import com.xiesn.springboot.mq.rabbitmq.advanced.model.ConsumedRecord;
import com.xiesn.springboot.mq.rabbitmq.advanced.model.DemoMessage;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.AdvancedNames;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.IdempotentStore;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.MessageLedger;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.Outcomes;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.RetryAttemptCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 消费者侧的确认、拒绝、死信、延迟到达和幂等。
 * <p>
 * 手动确认的方法必须在每条路径上 basicAck 或 basicNack / basicReject。
 * 忘记确认时，消息会一直停在 unacked，直到 channel 关闭（消费超时默认大约 30 分钟）才重新投递。
 * 意外异常统一 nack 且 requeue=false：有死信交换机的进死信，没有的被丢弃，避免毒消息无限重投。
 */
@Component
public class ReliabilityListener {

    private static final Logger log = LoggerFactory.getLogger(ReliabilityListener.class);

    private final MessageLedger ledger;
    private final IdempotentStore idempotentStore;
    private final RetryAttemptCounter retryAttemptCounter;
    /** 重新入队案例：同一条消息第一次 nack，第二次 ack。 */
    private final ConcurrentMap<String, Integer> requeueAttempts = new ConcurrentHashMap<>();

    /**
     * @param ledger              账本
     * @param idempotentStore     幂等表
     * @param retryAttemptCounter 重试次数
     */
    public ReliabilityListener(MessageLedger ledger,
                               IdempotentStore idempotentStore,
                               RetryAttemptCounter retryAttemptCounter) {
        this.ledger = ledger;
        this.idempotentStore = idempotentStore;
        this.retryAttemptCounter = retryAttemptCounter;
    }

    /**
     * 测试清场。唯一消息 id 本身不会串，清掉是为了重复跑同一个 id 时结果可读。
     */
    public void clearAttempts() {
        requeueAttempts.clear();
    }

    /**
     * 生产者确认案例的消费者。这里用自动确认：方法正常返回，容器才 ack。
     * 这条记录只说明「消息进了队列并且被消费」，和发布时的 broker confirm 不是一回事。
     *
     * @param message    消息
     * @param redelivered 是否重新投递
     */
    @RabbitListener(queues = AdvancedNames.CONFIRM_QUEUE)
    public void onConfirm(DemoMessage message,
                          @Header(value = AmqpHeaders.REDELIVERED, required = false) Boolean redelivered) {
        add(message, AdvancedNames.CONFIRM_QUEUE, Outcomes.CONFIRM_CONSUMED, Boolean.TRUE.equals(redelivered),
                null, 0);
    }

    /**
     * 手动确认。业务做完才 basicAck；ack 之前宕机，broker 会重新投递（至少一次）。
     * 本队列没有死信交换机，若 nack 且 requeue=false，消息直接消失，所以失败一定要打错误日志。
     *
     * @param message 消息
     * @param channel 用来 ack 的通道，不能自己 new
     * @param tag     这一次投递的 delivery tag，只在当前 channel 上有效
     * @param redelivered 是否重新投递
     * @throws IOException ack / nack 写失败
     */
    @RabbitListener(queues = AdvancedNames.ACK_QUEUE, ackMode = "MANUAL")
    public void onAck(DemoMessage message,
                      Channel channel,
                      @Header(AmqpHeaders.DELIVERY_TAG) long tag,
                      @Header(value = AmqpHeaders.REDELIVERED, required = false) Boolean redelivered) throws IOException {
        boolean settled = false;
        try {
            add(message, AdvancedNames.ACK_QUEUE, Outcomes.ACKED, Boolean.TRUE.equals(redelivered), null, 0);
            channel.basicAck(tag, false);
            settled = true;
            log.info("[rabbitmq-advanced] 业务完成，basicAck 单条确认 id={}", message.id());
        } catch (Exception ex) {
            log.error("[rabbitmq-advanced] 手动确认失败，basicNack(requeue=false)。本队列无死信，消息会被丢弃 id={}",
                    message.id(), ex);
            if (!settled) {
                nack(channel, tag, false);
            }
        }
    }

    /**
     * 第一次投递模拟下游失败：basicNack(multiple=false, requeue=true)，消息回到队列尾部再次投递。
     * 第二次看到同一 id，改 basicAck。redelivered 用来区分是不是重新投递。
     * 这个队列故意不挂死信，否则第一次失败就会被转走，看不到重新入队。
     *
     * @param message 消息
     * @param channel 通道
     * @param tag     delivery tag
     * @param redelivered broker 的重新投递标记
     * @throws IOException 写确认失败
     */
    @RabbitListener(queues = AdvancedNames.REQUEUE_QUEUE, ackMode = "MANUAL")
    public void onRequeue(DemoMessage message,
                          Channel channel,
                          @Header(AmqpHeaders.DELIVERY_TAG) long tag,
                          @Header(value = AmqpHeaders.REDELIVERED, required = false) Boolean redelivered) throws IOException {
        boolean settled = false;
        try {
            int attempt = requeueAttempts.merge(message.id(), 1, Integer::sum);
            boolean again = Boolean.TRUE.equals(redelivered);
            if (attempt == 1) {
                add(message, AdvancedNames.REQUEUE_QUEUE, Outcomes.NACK_REQUEUE, again, null, 0);
                channel.basicNack(tag, false, true);
                settled = true;
                log.info("[rabbitmq-advanced] 第一次处理失败，basicNack(requeue=true)，消息会再次投递 id={}", message.id());
                return;
            }
            add(message, AdvancedNames.REQUEUE_QUEUE, Outcomes.ACKED_AFTER_REQUEUE, again, null, 0);
            channel.basicAck(tag, false);
            settled = true;
            log.info("[rabbitmq-advanced] 重新投递后处理成功，basicAck id={} redelivered={}", message.id(), again);
        } catch (Exception ex) {
            log.error("[rabbitmq-advanced] 重新入队案例异常，改为不重新入队，避免无限失败 id={}", message.id(), ex);
            if (!settled) {
                nack(channel, tag, false);
            }
        }
    }

    /**
     * 业务明确拒绝：basicReject(requeue=false)。和 basicNack 的差别是 reject 一次只能拒绝一条。
     * requeue=false 且队列有死信交换机时，消息进入死信，x-death.reason=rejected。
     * 若这里改成 requeue=true，会死循环，不会进死信。
     *
     * @param message 消息
     * @param channel 通道
     * @param tag     delivery tag
     * @throws IOException 写拒绝失败
     */
    @RabbitListener(queues = AdvancedNames.REJECT_QUEUE, ackMode = "MANUAL")
    public void onReject(DemoMessage message,
                         Channel channel,
                         @Header(AmqpHeaders.DELIVERY_TAG) long tag) throws IOException {
        boolean settled = false;
        try {
            add(message, AdvancedNames.REJECT_QUEUE, Outcomes.REJECTED, false, null, 0);
            channel.basicReject(tag, false);
            settled = true;
            log.info("[rabbitmq-advanced] basicReject(requeue=false)，等待死信队列 reason=rejected id={}", message.id());
        } catch (Exception ex) {
            log.error("[rabbitmq-advanced] 拒绝失败，补一次不重新入队的 nack id={}", message.id(), ex);
            if (!settled) {
                nack(channel, tag, false);
            }
        }
    }

    /**
     * 死信队列：拒绝、过期、超长最终都到这里，用队列名和 x-death.reason 区分原因。
     * 死信队列使用自动确认。如果这里再抛异常，容器不重新入队，而本队列没有下一级死信，消息会被丢弃。
     *
     * @param message 原始消息体，死信不会改 body
     * @param raw     用来读 x-death
     * @param queue   哪一个死信队列
     */
    @RabbitListener(queues = {
            AdvancedNames.REJECT_DLQ,
            AdvancedNames.TTL_DLQ,
            AdvancedNames.MAXLEN_DLQ,
            AdvancedNames.RETRY_DLQ
    })
    public void onDeadLetter(DemoMessage message,
                             Message raw,
                             @Header(value = AmqpHeaders.CONSUMER_QUEUE, required = false) String queue) {
        String reason = deathReason(raw);
        add(message, queue, Outcomes.DEAD, false, reason, 0);
        log.info("[rabbitmq-advanced] 死信到达 queue={} reason={} id={}。rejected=消费者拒绝或重试耗尽，expired=TTL，maxlen=队列长度超出",
                queue, reason, message.id());
    }

    /**
     * TTL 延迟的到达点。持有队列没有消费者，消息过期后被死信到这里，reason 仍是 expired。
     * 业务上把这次到达叫做延迟投递。elapsed 要用 receivedAt - sentAt 看，不能只看接口返回的时刻。
     *
     * @param message 消息，sentAt 是发布时刻
     * @param raw     读 x-death，确认是过期而不是被拒绝
     */
    @RabbitListener(queues = AdvancedNames.DELAY_READY)
    public void onDelayReady(DemoMessage message, Message raw) {
        String reason = deathReason(raw);
        add(message, AdvancedNames.DELAY_READY, Outcomes.DELAYED, false, reason, 0);
        log.info("[rabbitmq-advanced] 延迟到期到达业务队列 reason={} id={} sentAt={}。队头阻塞时，更短的后一条也会被前面的挡住",
                reason, message.id(), message.sentAt());
    }

    /**
     * 重试后进死信。方法每次都失败，无状态拦截器在同一次投递里最多再调进来，一共 3 次。
     * 工厂上的 {@code RejectAndDontRequeueRecoverer} 在耗尽后抛出拒绝异常，容器不重新入队，
     * 消息进入死信，reason=rejected。这 3 次不是 3 条新消息，x-death 里只有最后这一次拒绝。
     *
     * @param message 消息
     */
    @RabbitListener(queues = AdvancedNames.RETRY_QUEUE, containerFactory = "retryContainerFactory")
    public void onRetry(DemoMessage message) {
        int attempt = retryAttemptCounter.increment(message.id());
        log.warn("[rabbitmq-advanced] 业务失败，第 {} 次。耗尽后由 RejectAndDontRequeueRecoverer 拒绝，进入死信 id={}",
                attempt, message.id());
        throw new IllegalStateException("演示重试耗尽后进入死信");
    }

    /**
     * 同样失败 3 次，但容器没有 MessageRecoverer。
     * 拦截器会把异常吃掉并让容器 ack，消息从队列消失，也不会进死信。
     * 失败处理如果停在「重试几次」而没有拒绝，看起来像成功消费，业务侧却没做完。
     *
     * @param message 消息
     */
    @RabbitListener(queues = AdvancedNames.RETRY_DROP_QUEUE, containerFactory = "dropRetryContainerFactory")
    public void onRetryDrop(DemoMessage message) {
        int attempt = retryAttemptCounter.increment(message.id());
        log.warn("[rabbitmq-advanced] 业务失败，第 {} 次。此容器无 recoverer，耗尽后消息会被 ack 丢掉 id={}",
                attempt, message.id());
        throw new IllegalStateException("演示重试耗尽后被丢弃");
    }

    /**
     * 幂等消费。正常消息先占键再做副作用，重复的业务键直接 ack。
     * action=crash 的消息故意反过来，用来看「没落键就重新入队」会把副作用做两次。
     *
     * @param message 消息
     * @param channel 通道
     * @param tag     delivery tag
     * @param redelivered 是否重新投递
     * @throws IOException 写确认失败
     */
    @RabbitListener(queues = AdvancedNames.IDEMPOTENT_QUEUE, ackMode = "MANUAL")
    public void onIdempotent(DemoMessage message,
                             Channel channel,
                             @Header(AmqpHeaders.DELIVERY_TAG) long tag,
                             @Header(value = AmqpHeaders.REDELIVERED, required = false) Boolean redelivered) throws IOException {
        boolean settled = false;
        try {
            if ("crash".equals(message.action())) {
                settled = handleCrash(message, channel, tag, Boolean.TRUE.equals(redelivered));
                return;
            }
            if (!idempotentStore.markIfAbsent(message.bizId())) {
                int sideEffect = idempotentStore.sideEffect(message.bizId());
                add(message, AdvancedNames.IDEMPOTENT_QUEUE, Outcomes.DUPLICATE, Boolean.TRUE.equals(redelivered),
                        null, sideEffect);
                channel.basicAck(tag, false);
                settled = true;
                log.info("[rabbitmq-advanced] 幂等命中，直接 ack，不再执行业务 bizId={} sideEffect={}",
                        message.bizId(), sideEffect);
                return;
            }
            int sideEffect = idempotentStore.incrementSideEffect(message.bizId());
            add(message, AdvancedNames.IDEMPOTENT_QUEUE, Outcomes.PROCESSED, Boolean.TRUE.equals(redelivered),
                    null, sideEffect);
            channel.basicAck(tag, false);
            settled = true;
            log.info("[rabbitmq-advanced] 首次处理：先占幂等键，再记副作用，最后 basicAck bizId={}", message.bizId());
        } catch (Exception ex) {
            log.error("[rabbitmq-advanced] 幂等消费异常，nack 且不重新入队，避免未知错误打满队列 bizId={}",
                    message.bizId(), ex);
            if (!settled) {
                nack(channel, tag, false);
            }
        }
    }

    /**
     * 错误顺序：先做副作用，幂等键还没写，就当宕机把消息 nack 回队列。
     * 第二次投递时键仍然不存在，副作用会再来一次。然后才补记键并 ack，否则会无限重投。
     * 这个案例就是要让 sideEffect 变成 2。正确写法见上面的 apply 分支。
     */
    private boolean handleCrash(DemoMessage message, Channel channel, long tag, boolean redelivered) throws IOException {
        int sideEffect = idempotentStore.incrementSideEffect(message.bizId());
        if (sideEffect == 1) {
            add(message, AdvancedNames.IDEMPOTENT_QUEUE, Outcomes.CRASH, redelivered, null, sideEffect);
            channel.basicNack(tag, false, true);
            log.warn("[rabbitmq-advanced] 副作用已发生但幂等键未落库，模拟宕机并重新入队 bizId={}", message.bizId());
            return true;
        }
        idempotentStore.markIfAbsent(message.bizId());
        add(message, AdvancedNames.IDEMPOTENT_QUEUE, Outcomes.CRASH_DONE, redelivered, null, sideEffect);
        channel.basicAck(tag, false);
        log.warn("[rabbitmq-advanced] 重新投递时键仍不存在，副作用再次发生，然后才补记并 ack bizId={} sideEffect={}",
                message.bizId(), sideEffect);
        return true;
    }

    private void add(DemoMessage message, String queue, String outcome, boolean redelivered,
                     String deathReason, int sideEffect) {
        ledger.add(new ConsumedRecord(
                message.id(),
                message.bizId(),
                queue,
                outcome,
                redelivered,
                deathReason,
                sideEffect,
                message.body(),
                message.sentAt(),
                System.currentTimeMillis()
        ));
    }

    /**
     * x-death 是一个列表，第一条是最近一次死信。reason 取值 rejected、expired、maxlen。
     */
    static String deathReason(Message message) {
        Object raw = message.getMessageProperties().getHeaders().get("x-death");
        if (!(raw instanceof List<?> deaths) || deaths.isEmpty() || !(deaths.get(0) instanceof Map<?, ?> first)) {
            return null;
        }
        Object reason = first.get("reason");
        return reason == null ? null : reason.toString();
    }

    private static void nack(Channel channel, long tag, boolean requeue) throws IOException {
        channel.basicNack(tag, false, requeue);
    }
}
