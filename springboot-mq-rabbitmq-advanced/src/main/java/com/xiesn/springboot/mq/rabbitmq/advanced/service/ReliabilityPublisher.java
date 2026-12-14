package com.xiesn.springboot.mq.rabbitmq.advanced.service;

import com.xiesn.springboot.mq.rabbitmq.advanced.model.CaseResult;
import com.xiesn.springboot.mq.rabbitmq.advanced.model.ConsumedRecord;
import com.xiesn.springboot.mq.rabbitmq.advanced.model.DemoMessage;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.AdvancedNames;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.DelayPluginStatus;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.IdempotentStore;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.MessageLedger;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.Outcomes;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.RetryAttemptCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * 把每个可靠性案例发布出去，等到终态再返回，方便一次 HTTP 调用看完。
 * <p>
 * broker confirm 在发布后几毫秒内就能拿到；消费者 ack、死信、延迟要再等监听器。
 * 响应里的 confirm 和 consumed 是两段，不要把它们看成同一次确认。
 */
@Service
public class ReliabilityPublisher {

    private static final Logger log = LoggerFactory.getLogger(ReliabilityPublisher.class);

    private static final String CONFIRM_ACK = """
            发布到存在的交换机，并且 routing key=ok 能绑到队列。
            confirm.ack=true 且 returned=false，表示 broker 收下了，并且没有退回。
            随后消费者才记一条 confirm-consumed。生产者确认成功，仍然不等于消费者已经处理完。""";

    private static final String CONFIRM_RETURN = """
            mandatory=true 时，消息到了交换机但没有任何队列匹配，broker 会退回消息，replyText 通常是 NO_ROUTE。
            退回之后 confirm 仍然是 ack：broker 确实处理了这次发布，只是没地方可去。
            不打开 mandatory 的话，这种消息会被直接丢掉，发布端看不到 return。""";

    private static final String CONFIRM_NACK = """
            交换机名字不存在时，broker 会关掉 channel。
            这次发布不会有 return（消息没进到路由那一步），confirm 为 nack，或者发送线程直接收到 channel 关闭异常。
            失败处理是把这次发布当成没成功，可以换对的交换机重试；不要当成「已经进队列」。""";

    private static final String MANUAL_ACK = """
            消费者处理完才 basicAck。ack 之前进程挂了，broker 会重新投递，所以业务要能重复执行。
            这里的 ack 是消费者确认。响应里的 confirm 仍是生产者确认，两段都成功才算这条链路走完。""";

    private static final String REQUEUE = """
            第一次处理失败时 basicNack(requeue=true)，消息回到队列，redelivered 变为 true，然后再 basicAck。
            这个队列没有死信交换机。若 nack 时 requeue=false，消息会被丢弃而不是进死信。
            失败如果无脑重新入队，会打满 CPU；生产里要限制次数，超过后拒绝进死信。""";

    private static final String REJECT = """
            basicReject(requeue=false) 表示这条消息不再要了。
            队列声明了死信交换机，broker 把它转到死信队列，x-death.reason=rejected。
            requeue=true 时不会进死信，会马上再投递一次。""";

    private static final String TTL = """
            这条队列没有消费者。消息自己的 expiration 到了，并且它排在队头，broker 以 reason=expired 死信。
            单条消息时，到达死信队列的时间应不早于设定的 TTL。""";

    private static final String MAXLEN = """
            队列 x-max-length=1 且 x-overflow=drop-head，并且没有消费者。
            第二条消息进来时，队头那条被挤出，reason=maxlen 进入死信；第二条留在原队列。
            如果这个队列有消费者，消息会先被消费，长度超限这个案例就看不到。""";

    private static final String DELAY_TTL = """
            不装插件的延迟：消息进持有队列，过期后死信到业务队列。reason 仍是 expired，业务把它看成延迟到达。
            限制：per-message TTL 只检查队头。前面一条 1.8 秒的消息没过期时，后面一条 0.3 秒的也出不去。
            对照接口是 /delay/ttl-head。""";

    private static final String DELAY_HEAD = """
            先发 1800ms，再发 300ms，都进同一个持有队列。
            后一条更短，但要等前一条过期后才能被检查，所以两条的实际等待都会接近 1800ms，短的不会先到。
            这是 TTL 延迟的队头阻塞。要避免它，用延迟插件，或保证同一队列的延迟时间不乱序。""";

    private static final String PLUGIN = """
            延迟插件交换机类型是 x-delayed-message，消息头 x-delay 是毫秒。
            到点后才投进普通队列，计时不靠队列顺序，所以短延迟可以越过先发出去的长延迟。
            本模块模板 mandatory=true。插件在消息还没进目标队列时会先退回 NO_ROUTE，这不代表延迟被取消，到点后仍会投递。
            插件不是 RabbitMQ 核心组件，版本必须和 broker 一致；没装时这个接口不会投递，请改用 /delay/ttl。""";

    private static final String PLUGIN_CONTRAST = """
            先发 x-delay=1800，再发 x-delay=300。插件按每条消息计时，300ms 那条应先到达。
            这是它和 TTL 持有队列的差别。插件不可用时本接口直接说明原因，不假装延迟成功。""";

    private static final String IDEMPOTENT = """
            同一 bizId 发两次。第一次先占住幂等键，再记副作用，最后 ack。
            第二次发现键已存在，直接 ack，副作用仍然是 1。
            内存表重启即失。生产要用数据库唯一约束，并且和业务写在同一次提交里。""";

    private static final String CRASH = """
            错误顺序：副作用已经做了，幂等键还没写，就 nack 重新入队。
            第二次投递时键仍不存在，副作用会再执行一次（变成 2），然后才补记键并 ack，否则会无限重投。
            补记之后再发同一 bizId，才会被当成重复跳过。正确做法是先落键再做业务。""";

    private static final String RETRY = """
            监听方法每次都抛异常。无状态重试拦截器在同一次投递里最多调 3 次。
            耗尽后 RejectAndDontRequeueRecoverer 让容器拒绝且不重新入队，死信 reason=rejected。
            这 3 次不会出现在 x-death 里。生产者 confirm 在发布时已经是 ack，消费者失败要靠死信或对账发现。
            如果不设置这个 recoverer，框架会 ack 把消息丢掉，见 /retry/drop。""";

    private static final String RETRY_DROP = """
            和重试进死信相同的 3 次失败，但没有 MessageRecoverer。
            Spring AMQP 会记录 Message(s) dropped on recovery，然后返回正常，容器 ack。
            队列深度变为 0，死信队列也没有这条消息。失败被确认掉了，业务并没有完成。""";

    private final RabbitTemplate rabbitTemplate;
    private final MessageLedger ledger;
    private final IdempotentStore idempotentStore;
    private final RetryAttemptCounter retryAttemptCounter;
    private final DelayPluginStatus delayPluginStatus;
    private final AmqpAdmin amqpAdmin;

    /**
     * @param rabbitTemplate       带 confirm / return 的模板
     * @param ledger               账本
     * @param idempotentStore      幂等表
     * @param retryAttemptCounter  重试次数
     * @param delayPluginStatus    插件是否可用
     * @param amqpAdmin            查看 maxlen 队列还剩几条
     */
    public ReliabilityPublisher(RabbitTemplate rabbitTemplate,
                                MessageLedger ledger,
                                IdempotentStore idempotentStore,
                                RetryAttemptCounter retryAttemptCounter,
                                DelayPluginStatus delayPluginStatus,
                                AmqpAdmin amqpAdmin) {
        this.rabbitTemplate = rabbitTemplate;
        this.ledger = ledger;
        this.idempotentStore = idempotentStore;
        this.retryAttemptCounter = retryAttemptCounter;
        this.delayPluginStatus = delayPluginStatus;
        this.amqpAdmin = amqpAdmin;
    }

    /**
     * 能路由的发布：confirm ack，并且消费者收到。
     *
     * @param body 正文
     * @return 确认和消费结果
     */
    public CaseResult confirmAck(String body) {
        DemoMessage message = message(body, "apply");
        BrokerReply reply = publish(AdvancedNames.CONFIRM_EXCHANGE, AdvancedNames.RK_OK, message, null);
        List<ConsumedRecord> consumed = awaitId(message.id(), has(Outcomes.CONFIRM_CONSUMED), Duration.ofSeconds(5));
        boolean matched = reply.ack() && !reply.returned() && !consumed.isEmpty();
        return finish("confirm-ack", CONFIRM_ACK, matched, detail(reply, message.id()), consumed);
    }

    /**
     * 交换机在，routing key 没有绑定。应退回且 confirm 仍为 ack。
     *
     * @param body 正文
     * @return 退回信息；账本应为空
     */
    public CaseResult confirmUnroutable(String body) {
        DemoMessage message = message(body, "apply");
        BrokerReply reply = publish(AdvancedNames.CONFIRM_EXCHANGE, "missing", message, null);
        sleep(300);
        List<ConsumedRecord> consumed = ledger.findById(message.id());
        boolean returned = reply.returned() && reply.replyText() != null && reply.replyText().contains("NO_ROUTE");
        boolean matched = reply.ack() && returned && consumed.isEmpty();
        return finish("confirm-unroutable", CONFIRM_RETURN, matched, detail(reply, message.id()), consumed);
    }

    /**
     * 交换机不存在。应看到 nack 或 channel 关闭，而不是一次成功的 ack。
     *
     * @param body 正文
     * @return 失败原因
     */
    public CaseResult confirmMissingExchange(String body) {
        DemoMessage message = message(body, "apply");
        BrokerReply reply = publish(AdvancedNames.MISSING_EXCHANGE, AdvancedNames.RK_OK, message, null);
        sleep(200);
        List<ConsumedRecord> consumed = ledger.findById(message.id());
        boolean matched = !reply.ack() && consumed.isEmpty();
        return finish("confirm-missing-exchange", CONFIRM_NACK, matched, detail(reply, message.id()), consumed);
    }

    /**
     * 消费者手动 ack。
     *
     * @param body 正文
     * @return 生产者 confirm 和消费者 ack
     */
    public CaseResult manualAck(String body) {
        DemoMessage message = message(body, "apply");
        BrokerReply reply = publish("", AdvancedNames.ACK_QUEUE, message, null);
        List<ConsumedRecord> consumed = awaitId(message.id(), has(Outcomes.ACKED), Duration.ofSeconds(5));
        boolean matched = reply.ack() && !reply.returned() && hasOutcome(consumed, Outcomes.ACKED);
        return finish("manual-ack", MANUAL_ACK, matched, detail(reply, message.id()), consumed);
    }

    /**
     * 先 nack 重新入队，再 ack。
     *
     * @param body 正文
     * @return 两次处理记录
     */
    public CaseResult nackRequeue(String body) {
        DemoMessage message = message(body, "apply");
        BrokerReply reply = publish("", AdvancedNames.REQUEUE_QUEUE, message, null);
        List<ConsumedRecord> consumed = awaitId(message.id(), has(Outcomes.ACKED_AFTER_REQUEUE), Duration.ofSeconds(5));
        boolean redelivered = consumed.stream()
                .anyMatch(record -> Outcomes.ACKED_AFTER_REQUEUE.equals(record.outcome()) && record.redelivered());
        boolean matched = hasOutcome(consumed, Outcomes.NACK_REQUEUE) && redelivered;
        return finish("nack-requeue", REQUEUE, matched, detail(reply, message.id()), consumed);
    }

    /**
     * 拒绝且不重新入队，死信 reason=rejected。
     *
     * @param body 正文
     * @return 业务侧拒绝记录和死信记录
     */
    public CaseResult rejectToDlq(String body) {
        DemoMessage message = message(body, "apply");
        BrokerReply reply = publish("", AdvancedNames.REJECT_QUEUE, message, null);
        List<ConsumedRecord> consumed = awaitId(message.id(), deadReason("rejected"), Duration.ofSeconds(5));
        boolean matched = hasOutcome(consumed, Outcomes.REJECTED) && hasDeadReason(consumed, "rejected");
        return finish("reject-dlq", REJECT, matched, detail(reply, message.id()), consumed);
    }

    /**
     * 单条消息过期进入死信。
     *
     * @param body    正文
     * @param delayMs 过期毫秒
     * @return 死信原因和实际耗时
     */
    public CaseResult ttlExpire(String body, long delayMs) {
        DemoMessage message = message(body, "apply");
        BrokerReply reply = publish("", AdvancedNames.TTL_QUEUE, message, expiration(delayMs));
        List<ConsumedRecord> consumed = awaitId(message.id(), deadReason("expired"), timeout(delayMs));
        Long elapsed = elapsedOf(consumed, Outcomes.DEAD);
        boolean matched = hasDeadReason(consumed, "expired") && elapsed != null && elapsed >= delayMs - 250;
        Map<String, Object> detail = detail(reply, message.id());
        detail.put("delayMs", delayMs);
        detail.put("elapsedMs", elapsed);
        return finish("ttl-expire", TTL, matched, detail, consumed);
    }

    /**
     * 第二条消息把第一条挤进死信。
     *
     * @param body 正文
     * @return 哪条进了死信、队列里还剩几条
     */
    public CaseResult maxLength(String body) {
        DemoMessage first = message(body + "-first", "apply");
        DemoMessage second = message(body + "-second", "apply");
        BrokerReply firstReply = publish("", AdvancedNames.MAXLEN_QUEUE, first, null);
        BrokerReply secondReply = publish("", AdvancedNames.MAXLEN_QUEUE, second, null);
        List<ConsumedRecord> dead = awaitId(first.id(), deadReason("maxlen"), Duration.ofSeconds(5));
        List<ConsumedRecord> stayed = ledger.findById(second.id());
        QueueInformation info = amqpAdmin.getQueueInfo(AdvancedNames.MAXLEN_QUEUE);
        boolean matched = hasDeadReason(dead, "maxlen") && stayed.isEmpty();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("deadId", first.id());
        detail.put("keptId", second.id());
        detail.put("queueDepth", info == null ? null : info.getMessageCount());
        detail.put("firstConfirm", firstReply.asMap());
        detail.put("secondConfirm", secondReply.asMap());
        return finish("maxlen-dlq", MAXLEN, matched, detail, dead);
    }

    /**
     * 单条 TTL 延迟。持有队列里只有它，所以不会被别的消息堵住。
     *
     * @param body    正文
     * @param delayMs 延迟毫秒
     * @return 到达业务队列的耗时
     */
    public CaseResult delayByTtl(String body, long delayMs) {
        DemoMessage message = message(body, "apply");
        BrokerReply reply = publish("", AdvancedNames.DELAY_HOLD, message, expiration(delayMs));
        List<ConsumedRecord> consumed = awaitId(message.id(), has(Outcomes.DELAYED), timeout(delayMs));
        Long elapsed = elapsedOf(consumed, Outcomes.DELAYED);
        boolean matched = hasOutcome(consumed, Outcomes.DELAYED)
                && hasDeadReason(consumed, "expired")
                && elapsed != null && elapsed >= delayMs - 250;
        Map<String, Object> detail = detail(reply, message.id());
        detail.put("delayMs", delayMs);
        detail.put("elapsedMs", elapsed);
        return finish("delay-ttl", DELAY_TTL, matched, detail, consumed);
    }

    /**
     * 长延迟在前、短延迟在后，演示队头阻塞。
     *
     * @param body 正文
     * @return 两条消息的实际耗时
     */
    public CaseResult delayHeadOfLine(String body) {
        long slowMs = 1800;
        long fastMs = 300;
        DemoMessage slow = message(body + "-slow", "apply");
        DemoMessage fast = message(body + "-fast", "apply");
        publish("", AdvancedNames.DELAY_HOLD, slow, expiration(slowMs));
        publish("", AdvancedNames.DELAY_HOLD, fast, expiration(fastMs));
        awaitBoth(slow.id(), fast.id(), has(Outcomes.DELAYED), timeout(slowMs));
        return delayOrder("delay-ttl-head", DELAY_HEAD, slow, fast, slowMs, true);
    }

    /**
     * 插件延迟。插件不可用时不发布，避免消息进一个不存在的交换机后把 channel 打关闭。
     *
     * @param body    正文
     * @param delayMs x-delay
     * @return 到达耗时，或插件不可用的原因
     */
    public CaseResult delayByPlugin(String body, long delayMs) {
        if (!delayPluginStatus.enabled()) {
            return pluginUnavailable("plugin-delay");
        }
        DemoMessage message = message(body, "apply");
        BrokerReply reply = publish(AdvancedNames.DELAYED_EXCHANGE, AdvancedNames.RK_PLUGIN, message, xDelay(delayMs));
        List<ConsumedRecord> consumed = awaitId(message.id(), has(Outcomes.PLUGIN), timeout(delayMs));
        Long elapsed = elapsedOf(consumed, Outcomes.PLUGIN);
        boolean matched = reply.ack() && hasOutcome(consumed, Outcomes.PLUGIN)
                && elapsed != null && elapsed >= delayMs - 250;
        Map<String, Object> detail = detail(reply, message.id());
        detail.put("pluginEnabled", true);
        detail.put("delayMs", delayMs);
        detail.put("elapsedMs", elapsed);
        detail.put("mandatoryReturn", reply.replyText());
        return finish("plugin-delay", PLUGIN, matched, detail, consumed);
    }

    /**
     * 插件下短延迟应先于先发送的长延迟到达。
     *
     * @param body 正文
     * @return 到达顺序
     */
    public CaseResult delayPluginContrast(String body) {
        if (!delayPluginStatus.enabled()) {
            return pluginUnavailable("plugin-contrast");
        }
        long slowMs = 1800;
        long fastMs = 300;
        DemoMessage slow = message(body + "-slow", "apply");
        DemoMessage fast = message(body + "-fast", "apply");
        publish(AdvancedNames.DELAYED_EXCHANGE, AdvancedNames.RK_PLUGIN, slow, xDelay(slowMs));
        publish(AdvancedNames.DELAYED_EXCHANGE, AdvancedNames.RK_PLUGIN, fast, xDelay(fastMs));
        awaitBoth(slow.id(), fast.id(), has(Outcomes.PLUGIN), timeout(slowMs));
        return delayOrder("plugin-contrast", PLUGIN_CONTRAST, slow, fast, fastMs, false);
    }

    /**
     * 同一业务键发两次，副作用只发生一次。
     *
     * @param body  正文
     * @param bizId 业务键，空则自动生成
     * @return 两次投递的结果和副作用次数
     */
    public CaseResult idempotent(String body, String bizId) {
        String key = bizId == null || bizId.isBlank() ? newId() : bizId;
        DemoMessage first = message(key, body, "apply");
        DemoMessage second = message(key, body, "apply");
        publish("", AdvancedNames.IDEMPOTENT_QUEUE, first, null);
        publish("", AdvancedNames.IDEMPOTENT_QUEUE, second, null);
        List<ConsumedRecord> consumed = awaitBiz(key, records ->
                hasOutcome(records, Outcomes.PROCESSED) && hasOutcome(records, Outcomes.DUPLICATE), Duration.ofSeconds(5));
        boolean matched = idempotentStore.sideEffect(key) == 1
                && hasOutcome(consumed, Outcomes.PROCESSED)
                && hasOutcome(consumed, Outcomes.DUPLICATE);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("bizId", key);
        detail.put("sideEffect", idempotentStore.sideEffect(key));
        return finish("idempotent", IDEMPOTENT, matched, detail, consumed);
    }

    /**
     * 先崩溃重投，副作用变 2；补记幂等键之后，再发一次会被跳过。
     *
     * @param body  正文
     * @param bizId 业务键
     * @return 崩溃、补记、重复跳过三段记录
     */
    public CaseResult idempotentCrash(String body, String bizId) {
        String key = bizId == null || bizId.isBlank() ? newId() : bizId;
        DemoMessage crash = message(key, body, "crash");
        publish("", AdvancedNames.IDEMPOTENT_QUEUE, crash, null);
        awaitId(crash.id(), has(Outcomes.CRASH_DONE), Duration.ofSeconds(5));
        DemoMessage again = message(key, body, "apply");
        publish("", AdvancedNames.IDEMPOTENT_QUEUE, again, null);
        awaitId(again.id(), has(Outcomes.DUPLICATE), Duration.ofSeconds(5));
        List<ConsumedRecord> consumed = ledger.findByBizId(key);
        boolean matched = idempotentStore.sideEffect(key) == 2
                && hasOutcome(consumed, Outcomes.CRASH)
                && hasOutcome(consumed, Outcomes.CRASH_DONE)
                && hasOutcome(consumed, Outcomes.DUPLICATE);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("bizId", key);
        detail.put("sideEffect", idempotentStore.sideEffect(key));
        return finish("idempotent-crash", CRASH, matched, detail, consumed);
    }

    /**
     * 重试 3 次后进入死信。confirm 在失败之前就已经是 ack。
     *
     * @param body 正文
     * @return 重试次数和死信原因
     */
    public CaseResult retryThenDlq(String body) {
        DemoMessage message = message(body, "apply");
        BrokerReply reply = publish("", AdvancedNames.RETRY_QUEUE, message, null);
        List<ConsumedRecord> consumed = awaitId(message.id(), deadReason("rejected"), Duration.ofSeconds(5));
        int attempts = retryAttemptCounter.get(message.id());
        boolean matched = reply.ack() && attempts == 3 && hasDeadReason(consumed, "rejected");
        Map<String, Object> detail = detail(reply, message.id());
        detail.put("attempts", attempts);
        return finish("retry-dlq", RETRY, matched, detail, consumed);
    }

    /**
     * 重试 3 次后被 ack 丢掉，不进死信。
     *
     * @param body 正文
     * @return 尝试次数和队列深度。账本应为空
     */
    public CaseResult retryThenDrop(String body) {
        DemoMessage message = message(body, "apply");
        BrokerReply reply = publish("", AdvancedNames.RETRY_DROP_QUEUE, message, null);
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (retryAttemptCounter.get(message.id()) < 3 && System.nanoTime() < deadline) {
            sleep(40);
        }
        sleep(200);
        int attempts = retryAttemptCounter.get(message.id());
        List<ConsumedRecord> consumed = ledger.findById(message.id());
        QueueInformation info = amqpAdmin.getQueueInfo(AdvancedNames.RETRY_DROP_QUEUE);
        int depth = info == null ? -1 : info.getMessageCount();
        boolean matched = reply.ack() && attempts == 3 && consumed.isEmpty() && depth == 0;
        Map<String, Object> detail = detail(reply, message.id());
        detail.put("attempts", attempts);
        detail.put("queueDepth", depth);
        return finish("retry-drop", RETRY_DROP, matched, detail, consumed);
    }

    private CaseResult delayOrder(String caseId, String explanation, DemoMessage slow, DemoMessage fast,
                                  long blockedAtLeastMs, boolean headOfLine) {
        List<ConsumedRecord> consumed = new ArrayList<>();
        consumed.addAll(ledger.findById(slow.id()));
        consumed.addAll(ledger.findById(fast.id()));
        Long slowElapsed = elapsedOf(ledger.findById(slow.id()), headOfLine ? Outcomes.DELAYED : Outcomes.PLUGIN);
        Long fastElapsed = elapsedOf(ledger.findById(fast.id()), headOfLine ? Outcomes.DELAYED : Outcomes.PLUGIN);
        boolean matched;
        if (headOfLine) {
            matched = fastElapsed != null && slowElapsed != null && fastElapsed >= blockedAtLeastMs - 250;
        } else {
            ConsumedRecord fastRecord = firstOutcome(ledger.findById(fast.id()), Outcomes.PLUGIN);
            ConsumedRecord slowRecord = firstOutcome(ledger.findById(slow.id()), Outcomes.PLUGIN);
            matched = fastRecord != null && slowRecord != null
                    && fastRecord.receivedAt() < slowRecord.receivedAt()
                    && fastElapsed != null && fastElapsed < 1200;
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("slowId", slow.id());
        detail.put("fastId", fast.id());
        detail.put("slowElapsedMs", slowElapsed);
        detail.put("fastElapsedMs", fastElapsed);
        detail.put("headOfLine", headOfLine);
        return finish(caseId, explanation, matched, detail, consumed);
    }

    private CaseResult pluginUnavailable(String caseId) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("pluginEnabled", false);
        detail.put("reason", delayPluginStatus.reason());
        detail.put("fallback", "POST /api/rabbitmq-advanced/delay/ttl");
        log.warn("[rabbitmq-advanced] 插件不可用 case={} reason={}", caseId, delayPluginStatus.reason());
        return new CaseResult(caseId, PLUGIN, false, detail, List.of());
    }

    private BrokerReply publish(String exchange, String routingKey, DemoMessage payload, MessagePostProcessor extra) {
        CorrelationData correlation = new CorrelationData(payload.id());
        try {
            rabbitTemplate.convertAndSend(exchange, routingKey, payload, message -> {
                message.getMessageProperties().setMessageId(payload.id());
                message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                return extra == null ? message : extra.postProcessMessage(message);
            }, correlation);
            CorrelationData.Confirm confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);
            ReturnedMessage returned = correlation.getReturned();
            log.info("[rabbitmq-advanced] published exchange={} routingKey={} id={} ack={} returned={}",
                    exchange.isEmpty() ? "(default)" : exchange, routingKey, payload.id(),
                    confirm.isAck(), returned == null ? null : returned.getReplyText());
            return BrokerReply.from(confirm, returned);
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.error("[rabbitmq-advanced] 发布失败 exchange={} routingKey={} id={}。若是交换机不存在，channel 会被关闭，下次发布会换新 channel",
                    exchange, routingKey, payload.id(), ex);
            return BrokerReply.failed(ex);
        }
    }

    private List<ConsumedRecord> awaitId(String id, Predicate<List<ConsumedRecord>> ready, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            List<ConsumedRecord> current = ledger.findById(id);
            if (ready.test(current)) {
                return current;
            }
            sleep(40);
        }
        return ledger.findById(id);
    }

    private void awaitBoth(String left, String right, Predicate<List<ConsumedRecord>> ready, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (ready.test(ledger.findById(left)) && ready.test(ledger.findById(right))) {
                return;
            }
            sleep(40);
        }
    }

    private List<ConsumedRecord> awaitBiz(String bizId, Predicate<List<ConsumedRecord>> ready, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            List<ConsumedRecord> current = ledger.findByBizId(bizId);
            if (ready.test(current)) {
                return current;
            }
            sleep(40);
        }
        return ledger.findByBizId(bizId);
    }

    private static Predicate<List<ConsumedRecord>> has(String outcome) {
        return records -> hasOutcome(records, outcome);
    }

    private static Predicate<List<ConsumedRecord>> deadReason(String reason) {
        return records -> hasDeadReason(records, reason);
    }

    private static boolean hasOutcome(List<ConsumedRecord> records, String outcome) {
        return records.stream().anyMatch(record -> outcome.equals(record.outcome()));
    }

    private static boolean hasDeadReason(List<ConsumedRecord> records, String reason) {
        return records.stream().anyMatch(record -> reason.equals(record.deathReason()));
    }

    private static Long elapsedOf(List<ConsumedRecord> records, String outcome) {
        ConsumedRecord record = firstOutcome(records, outcome);
        if (record == null) {
            return null;
        }
        return record.receivedAt() - record.sentAt();
    }

    private static ConsumedRecord firstOutcome(List<ConsumedRecord> records, String outcome) {
        return records.stream().filter(record -> outcome.equals(record.outcome())).findFirst().orElse(null);
    }

    private static MessagePostProcessor expiration(long delayMs) {
        return message -> {
            message.getMessageProperties().setExpiration(Long.toString(delayMs));
            return message;
        };
    }

    private static MessagePostProcessor xDelay(long delayMs) {
        return message -> {
            message.getMessageProperties().setHeader("x-delay", Math.toIntExact(delayMs));
            return message;
        };
    }

    private static DemoMessage message(String body, String action) {
        return message(newId(), body, action);
    }

    private static DemoMessage message(String bizId, String body, String action) {
        return new DemoMessage(newId(), bizId, action, body, System.currentTimeMillis());
    }

    private static Map<String, Object> detail(BrokerReply reply, String id) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("id", id);
        detail.put("confirm", reply.asMap());
        return detail;
    }

    private CaseResult finish(String caseId, String explanation, boolean matched,
                              Map<String, Object> detail, List<ConsumedRecord> consumed) {
        if (!matched) {
            log.warn("[rabbitmq-advanced] mismatch case={} detail={}", caseId, detail);
        }
        return new CaseResult(caseId, explanation, matched, detail, consumed);
    }

    private static Duration timeout(long delayMs) {
        return Duration.ofMillis(delayMs + 4000);
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private record BrokerReply(boolean ack, String reason, boolean returned, Integer replyCode,
                               String replyText, String error) {

        private static BrokerReply from(CorrelationData.Confirm confirm, ReturnedMessage returned) {
            if (returned == null) {
                return new BrokerReply(confirm.isAck(), confirm.getReason(), false, null, null, null);
            }
            return new BrokerReply(confirm.isAck(), confirm.getReason(), true,
                    returned.getReplyCode(), returned.getReplyText(), null);
        }

        private static BrokerReply failed(Exception ex) {
            String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            return new BrokerReply(false, message, false, null, null, ex.getClass().getSimpleName());
        }

        private Map<String, Object> asMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("ack", ack);
            map.put("reason", reason);
            map.put("returned", returned);
            map.put("replyCode", replyCode);
            map.put("replyText", replyText);
            map.put("error", error);
            return map;
        }
    }
}
