package com.xiesn.springboot.mq.rocketmq.advanced.service;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.mq.rocketmq.advanced.config.AdvancedTopics;
import com.xiesn.springboot.mq.rocketmq.advanced.observe.DeadLetterInspector;
import com.xiesn.springboot.mq.rocketmq.advanced.observe.TraceObserver;
import com.xiesn.springboot.mq.rocketmq.advanced.support.Attempt;
import com.xiesn.springboot.mq.rocketmq.advanced.support.AttemptLog;
import com.xiesn.springboot.mq.rocketmq.advanced.support.MemoryIdempotentStore;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * #125 的发送、死信查看和轨迹查询。
 * <p>重试是否发生要看尝试日志里的 reconsumeTimes，不要只看发送回执。</p>
 */
@Service
public class AdvancedCaseService {

    private final RocketMQTemplate rocketMQTemplate;
    private final AttemptLog attemptLog;
    private final MemoryIdempotentStore idempotentStore;
    private final DeadLetterInspector deadLetterInspector;
    private final TraceObserver traceObserver;

    public AdvancedCaseService(RocketMQTemplate rocketMQTemplate,
                               AttemptLog attemptLog,
                               MemoryIdempotentStore idempotentStore,
                               DeadLetterInspector deadLetterInspector,
                               TraceObserver traceObserver) {
        this.rocketMQTemplate = rocketMQTemplate;
        this.attemptLog = attemptLog;
        this.idempotentStore = idempotentStore;
        this.deadLetterInspector = deadLetterInspector;
        this.traceObserver = traceObserver;
    }

    /**
     * 案例清单。幂等注明是内存实现。
     */
    public Map<String, Object> overview() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("module", "springboot-mq-rocketmq-advanced");
        data.put("port", 8125);
        data.put("client", "rocketmq-spring-boot-starter 2.3.6 / rocketmq-client 5.3.2");
        data.put("cases", List.of(
                "retry-concurrent", "retry-orderly", "dlq", "dlq-replay", "trace", "idempotent"
        ));
        data.put("idempotent", "内存表，进程重启后记录丢失");
        data.put("boundary", "基础收发在 #124。这里不重复做过滤、定时和事务。");
        return data;
    }

    /**
     * 同一队列发两条：A 会失败一次，B 应该成功。并发模式下 B 不必等 A 的重试。
     */
    public Map<String, Object> sendConcurrentRetry(String token) {
        return sendPair(AdvancedTopics.RETRY_CONCURRENT, "retry-concurrent", token);
    }

    /**
     * 和并发案例相同的两条消息，但消费端是顺序模式，B 要等 A 成功后才处理。
     */
    public Map<String, Object> sendOrderlyRetry(String token) {
        return sendPair(AdvancedTopics.RETRY_ORDERLY, "retry-orderly", token);
    }

    /**
     * 发一条必定失败的消息，等它进死信。
     */
    public Map<String, Object> sendToDeadLetter(String token) {
        String mark = mark(token);
        SendResult result = rocketMQTemplate.syncSend(AdvancedTopics.DLQ, keyed(mark, mark));
        return sent("dlq", mark, result);
    }

    /**
     * 拉取原死信组对应的 %DLQ% Topic。
     *
     * @param waitMillis 最长等待毫秒
     */
    public List<Map<String, Object>> inspectDeadLetter(long waitMillis) {
        return deadLetterInspector.inspect(AdvancedTopics.GROUP_DLQ, waitMillis);
    }

    /**
     * 把匹配 token 的死信正文再发到重放 Topic。找不到就抛业务异常，避免空重放被当成成功。
     */
    public Map<String, Object> replay(String token) {
        String mark = mark(token);
        List<Map<String, Object>> deadLetters = deadLetterInspector.inspect(AdvancedTopics.GROUP_DLQ, 8000);
        Map<String, Object> matched = deadLetters.stream()
                .filter(row -> String.valueOf(row.get("body")).contains(mark))
                .findFirst()
                .orElseThrow(() -> new BusinessException("死信里还没有 token=" + mark));
        String body = String.valueOf(matched.get("body"));
        SendResult result = rocketMQTemplate.syncSend(AdvancedTopics.REPLAY, keyed(body, "replay-" + mark));
        Map<String, Object> data = sent("dlq-replay", mark, result);
        data.put("sourceMsgId", matched.get("msgId"));
        return data;
    }

    /**
     * 发一条带轨迹的普通消息。查询要等异步轨迹落盘。
     */
    public Map<String, Object> sendForTrace(String token) {
        String mark = mark(token);
        SendResult result = rocketMQTemplate.syncSend(AdvancedTopics.TRACE, keyed(mark, mark));
        Map<String, Object> data = sent("trace", mark, result);
        data.put("offsetMsgId", result.getOffsetMsgId());
        return data;
    }

    /**
     * @param msgId       发送回执里的 msgId
     * @param offsetMsgId 发送回执里的 offsetMsgId，可空
     */
    public List<Map<String, Object>> queryTrace(String msgId, String offsetMsgId) {
        return traceObserver.query(msgId, offsetMsgId);
    }

    /**
     * 同一个业务键发两次。监听器只应执行一次业务。
     */
    public Map<String, Object> sendDuplicate(String token) {
        String mark = mark(token);
        SendResult first = rocketMQTemplate.syncSend(AdvancedTopics.IDEMPOTENT, keyed(mark + "|1", mark));
        SendResult second = rocketMQTemplate.syncSend(AdvancedTopics.IDEMPOTENT, keyed(mark + "|2", mark));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("caseId", "idempotent");
        data.put("token", mark);
        data.put("first", view(first));
        data.put("second", view(second));
        data.put("note", "幂等表在内存中，重启进程后同一业务键会再次执行");
        return data;
    }

    public List<Attempt> attempts(String caseId, String token) {
        return attemptLog.find(caseId, token);
    }

    public MemoryIdempotentStore idempotentStore() {
        return idempotentStore;
    }

    private Map<String, Object> sendPair(String topic, String caseId, String token) {
        String mark = mark(token);
        SendResult failed = rocketMQTemplate.syncSendOrderly(topic, keyed(mark + "|A|fail", mark), mark);
        SendResult next = rocketMQTemplate.syncSendOrderly(topic, keyed(mark + "|B|ok", mark), mark);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("caseId", caseId);
        data.put("token", mark);
        data.put("queueId", failed.getMessageQueue().getQueueId());
        data.put("failed", view(failed));
        data.put("next", view(next));
        if (failed.getMessageQueue().getQueueId() != next.getMessageQueue().getQueueId()) {
            throw new BusinessException("同一 hashKey 没有进同一队列，顺序对照没有意义");
        }
        return data;
    }

    private static org.springframework.messaging.Message<String> keyed(String body, String key) {
        return MessageBuilder.withPayload(body).setHeader(RocketMQHeaders.KEYS, key).build();
    }

    private static String mark(String token) {
        if (token == null || token.isBlank()) {
            return UUID.randomUUID().toString().substring(0, 8);
        }
        return token.trim();
    }

    private static Map<String, Object> sent(String caseId, String token, SendResult result) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("caseId", caseId);
        data.put("token", token);
        data.put("sendResult", view(result));
        return data;
    }

    private static Map<String, Object> view(SendResult result) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sendStatus", result.getSendStatus().name());
        data.put("msgId", result.getMsgId());
        data.put("offsetMsgId", result.getOffsetMsgId());
        data.put("queueId", result.getMessageQueue().getQueueId());
        return data;
    }
}
