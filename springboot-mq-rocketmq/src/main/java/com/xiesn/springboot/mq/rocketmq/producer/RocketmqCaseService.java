package com.xiesn.springboot.mq.rocketmq.producer;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.common.result.CommonErrorCode;
import com.xiesn.springboot.mq.rocketmq.config.RocketmqTopics;
import com.xiesn.springboot.mq.rocketmq.support.Delivery;
import com.xiesn.springboot.mq.rocketmq.support.DeliveryLog;
import org.apache.rocketmq.client.producer.RequestFutureHolder;
import org.apache.rocketmq.client.producer.RequestResponseFuture;
import org.apache.rocketmq.client.producer.SendCallback;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.common.message.MessageAccessor;
import org.apache.rocketmq.common.message.MessageConst;
import org.apache.rocketmq.common.utils.CorrelationIdUtil;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * #124 的发送入口。每个方法对应一个可观察案例，返回值里带 SendResult 和 token。
 * <p>消费结果不在返回值里，去收件箱按 token 对。发送成功和消费成功是两段。</p>
 */
@Service
public class RocketmqCaseService {

    private static final Logger log = LoggerFactory.getLogger(RocketmqCaseService.class);

    /** 默认延迟级别表的第 1 档。Broker 没改 messageDelayLevel 时是 1 秒。 */
    private static final int DELAY_LEVEL_ONE_SECOND = 1;

    /** RocketMQ 5 任意定时，单位秒。和时间档位无关。 */
    private static final long DELAY_SECONDS = 2;

    private static final Set<String> TX_DECISIONS = Set.of("COMMIT", "ROLLBACK", "UNKNOWN");

    private final RocketMQTemplate rocketMQTemplate;
    private final DeliveryLog deliveryLog;

    public RocketmqCaseService(RocketMQTemplate rocketMQTemplate, DeliveryLog deliveryLog) {
        this.rocketMQTemplate = rocketMQTemplate;
        this.deliveryLog = deliveryLog;
    }

    /**
     * 案例清单。给总览接口和文档用，不发送消息。
     */
    public Map<String, Object> overview() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("module", "springboot-mq-rocketmq");
        data.put("port", 8124);
        data.put("client", "rocketmq-spring-boot-starter 2.3.6 / rocketmq-client 5.3.2 Remoting");
        data.put("broker", "Apache RocketMQ 5.3.2");
        data.put("cases", List.of(
                "sync", "async", "oneway", "tag", "sql92", "orderly-vs-concurrent",
                "delay-level", "delay-seconds", "batch", "broadcast-vs-cluster", "rpc", "transaction"
        ));
        data.put("boundary", Map.of(
                "reliableMessage", "#123 本地消息表。本模块的事务消息只覆盖 RocketMQ 半消息",
                "retryDlqTrace", "#125",
                "grpcClient", "rocketmq-v5-client-spring-boot-starter 的注解覆盖不了 SQL92、%DLQ% 和这套事务监听器，所以案例走 Remoting"
        ));
        return data;
    }

    /**
     * 同步发送普通消息。调用线程等到 Broker 响应或超时。
     *
     * @param token 正文里的标记，为空则生成
     */
    public Map<String, Object> sendSync(String token) {
        String mark = mark(token);
        SendResult result = rocketMQTemplate.syncSend(RocketmqTopics.SYNC, message(mark, mark));
        return sent("sync", mark, result);
    }

    /**
     * 异步发送。HTTP 线程只等待回调，发送本身在客户端线程池。
     * 回调超时说明 Broker 没在 5 秒内应答，不是消费超时。
     */
    public Map<String, Object> sendAsync(String token) {
        String mark = mark(token);
        CompletableFuture<SendResult> future = new CompletableFuture<>();
        rocketMQTemplate.asyncSend(RocketmqTopics.ASYNC, message(mark, mark), new SendCallback() {
            @Override
            public void onSuccess(SendResult sendResult) {
                future.complete(sendResult);
            }

            @Override
            public void onException(Throwable e) {
                future.completeExceptionally(e);
            }
        });
        try {
            SendResult result = future.get(5, TimeUnit.SECONDS);
            return sent("async", mark, result);
        } catch (Exception ex) {
            log.warn("[rocketmq] 异步发送回调失败 token={}", mark, ex);
            throw new BusinessException(CommonErrorCode.BUSINESS_ERROR, "异步发送失败: " + ex.getMessage());
        }
    }

    /**
     * 单向发送。没有 SendResult。本机 Broker 正常时消费端通常仍能收到，这不代表它可靠。
     */
    public Map<String, Object> sendOneWay(String token) {
        String mark = mark(token);
        rocketMQTemplate.sendOneWay(RocketmqTopics.ONEWAY, message(mark, mark));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("caseId", "oneway");
        data.put("token", mark);
        data.put("sendResult", null);
        data.put("note", "没有回执，发送失败不会重试");
        return data;
    }

    /**
     * 同一 Topic 发三条不同 Tag。PAID / CANCEL 各自的组只应收到自己的 Tag，* 组三条都收。
     */
    public Map<String, Object> sendTags(String token) {
        String mark = mark(token);
        List<Map<String, Object>> results = new ArrayList<>();
        results.add(sent("tag", mark, rocketMQTemplate.syncSend(RocketmqTopics.TAG + ":PAID", message(mark + "|PAID", mark))));
        results.add(sent("tag", mark, rocketMQTemplate.syncSend(RocketmqTopics.TAG + ":CANCEL", message(mark + "|CANCEL", mark))));
        results.add(sent("tag", mark, rocketMQTemplate.syncSend(RocketmqTopics.TAG + ":OTHER", message(mark + "|OTHER", mark))));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("caseId", "tag");
        data.put("token", mark);
        data.put("results", results);
        return data;
    }

    /**
     * SQL92 对照。amount 是用户属性，不是 Tag。180 进高金额组，50 进低金额组。
     */
    public Map<String, Object> sendSql(String token) {
        String mark = mark(token);
        SendResult high = rocketMQTemplate.syncSend(RocketmqTopics.SQL, sqlMessage(mark, "180"));
        SendResult low = rocketMQTemplate.syncSend(RocketmqTopics.SQL, sqlMessage(mark, "50"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("caseId", "sql92");
        data.put("token", mark);
        data.put("high", view(high));
        data.put("low", view(low));
        return data;
    }

    /**
     * 用同一个 hashKey 把 1、2、3 发到顺序 Topic 和并发 Topic。
     * 正文第三段是消费端休眠毫秒：第一条故意慢，用来暴露并发插队。
     */
    public Map<String, Object> sendOrderProbe(String token) {
        String mark = mark(token);
        int[][] specs = {{1, 400}, {2, 30}, {3, 30}};
        List<Map<String, Object>> orderly = new ArrayList<>();
        List<Map<String, Object>> concurrent = new ArrayList<>();
        for (int[] spec : specs) {
            String body = mark + "|" + spec[0] + "|" + spec[1];
            Message<String> message = message(body, mark);
            orderly.add(view(rocketMQTemplate.syncSendOrderly(RocketmqTopics.ORDERLY, message, mark)));
            concurrent.add(view(rocketMQTemplate.syncSendOrderly(RocketmqTopics.CONCURRENT, message, mark)));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("caseId", "order");
        data.put("token", mark);
        data.put("hashKey", mark);
        data.put("orderly", orderly);
        data.put("concurrent", concurrent);
        return data;
    }

    /**
     * 延迟级别 1。默认 Broker 配置下约 1 秒后才投递。
     */
    public Map<String, Object> sendDelayLevel(String token) {
        String mark = mark(token);
        SendResult result = rocketMQTemplate.syncSend(
                RocketmqTopics.DELAY_LEVEL, message(mark, mark), 5000, DELAY_LEVEL_ONE_SECOND);
        Map<String, Object> data = sent("delay-level", mark, result);
        data.put("delayLevel", DELAY_LEVEL_ONE_SECOND);
        data.put("sentAt", System.currentTimeMillis());
        return data;
    }

    /**
     * RocketMQ 5 任意延迟 2 秒。要求 Broker 5.0+。
     */
    public Map<String, Object> sendDelaySeconds(String token) {
        String mark = mark(token);
        SendResult result = rocketMQTemplate.syncSendDelayTimeSeconds(RocketmqTopics.DELAY_SECONDS, message(mark, mark), DELAY_SECONDS);
        Map<String, Object> data = sent("delay-seconds", mark, result);
        data.put("delaySeconds", DELAY_SECONDS);
        data.put("sentAt", System.currentTimeMillis());
        return data;
    }

    /**
     * 三条普通消息一次批量提交。不能带延迟级别。消费端会看到三条独立记录。
     */
    public Map<String, Object> sendBatch(String token) {
        String mark = mark(token);
        List<Message<String>> messages = List.of(
                message(mark + "|1", mark),
                message(mark + "|2", mark),
                message(mark + "|3", mark)
        );
        SendResult result = rocketMQTemplate.syncSend(RocketmqTopics.BATCH, messages);
        Map<String, Object> data = sent("batch", mark, result);
        data.put("batchSize", messages.size());
        return data;
    }

    /**
     * 请求-响应。
     * <p>rocketmq-client 5.3.2 的 {@code producer.request} 在发送回执的回调里就把等待闩计数减掉了，
     * 回复还没到，{@code waitResponse} 就已经拿到空结果并抛超时。回复随后到达，日志是
     * {@code not matched any request}。所以这里不用那个方法，改成协议本身该做的事：
     * 写上 CORRELATION_ID、REPLY_TO_CLIENT、TTL，把 Future 留在 {@link RequestFutureHolder}，
     * 等 Broker 把回复推回来。消费者仍然是 {@code RocketMQReplyListener}，返回值就是回复正文。</p>
     */
    public Map<String, Object> sendRpc(String token) {
        String mark = mark(token);
        var producer = rocketMQTemplate.getProducer();
        String correlationId = CorrelationIdUtil.createCorrelationId();
        RequestResponseFuture future = new RequestResponseFuture(correlationId, 8000, null);
        RequestFutureHolder.getInstance().getRequestFutureTable().put(correlationId, future);
        org.apache.rocketmq.common.message.Message rocketMsg =
                new org.apache.rocketmq.common.message.Message(RocketmqTopics.RPC, mark.getBytes(StandardCharsets.UTF_8));
        String clientId = producer.getDefaultMQProducerImpl().getMqClientFactory().getClientId();
        MessageAccessor.putProperty(rocketMsg, MessageConst.PROPERTY_CORRELATION_ID, correlationId);
        MessageAccessor.putProperty(rocketMsg, MessageConst.PROPERTY_MESSAGE_REPLY_TO_CLIENT, clientId);
        MessageAccessor.putProperty(rocketMsg, MessageConst.PROPERTY_MESSAGE_TTL, "8000");
        try {
            producer.send(rocketMsg, 5000);
            org.apache.rocketmq.common.message.Message reply = future.waitResponseMessage(8000);
            if (reply == null) {
                throw new BusinessException(CommonErrorCode.BUSINESS_ERROR, "8 秒内没有收到请求回复");
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("caseId", "rpc");
            data.put("token", mark);
            data.put("correlationId", correlationId);
            data.put("reply", new String(reply.getBody(), StandardCharsets.UTF_8));
            return data;
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("[rocketmq] 请求-响应失败 token={}", mark, ex);
            throw new BusinessException(CommonErrorCode.BUSINESS_ERROR, "请求-响应失败: " + ex.getMessage());
        } finally {
            RequestFutureHolder.getInstance().getRequestFutureTable().remove(correlationId);
        }
    }

    /**
     * 事务消息。decision 只能是 COMMIT、ROLLBACK、UNKNOWN。
     * UNKNOWN 不会马上被消费，要等回查间隔。
     */
    public Map<String, Object> sendTransaction(String token, String decision) {
        String normalized = decision == null ? "" : decision.trim().toUpperCase();
        if (!TX_DECISIONS.contains(normalized)) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "decision 只能是 COMMIT、ROLLBACK、UNKNOWN");
        }
        String mark = mark(token);
        TransactionSendResult result = rocketMQTemplate.sendMessageInTransaction(
                RocketmqTopics.TX, message(mark + "|" + normalized, mark), normalized);
        Map<String, Object> data = sent("transaction", mark, result);
        data.put("decision", normalized);
        data.put("localState", result.getLocalTransactionState().name());
        return data;
    }

    /**
     * 收件箱查询。token 为空返回该案例全部记录。
     */
    public List<Delivery> inbox(String caseId, String token) {
        return deliveryLog.find(caseId, token);
    }

    private static Message<String> message(String body, String key) {
        return MessageBuilder.withPayload(body).setHeader(RocketMQHeaders.KEYS, key).build();
    }

    /**
     * SQL92 只认用户属性。amount 不能放进 KEYS 或正文就指望表达式能读到。
     */
    private static Message<String> sqlMessage(String mark, String amount) {
        return MessageBuilder.withPayload(mark + "|" + amount)
                .setHeader(RocketMQHeaders.KEYS, mark)
                .setHeader("amount", amount)
                .build();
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
        data.put("queueId", result.getMessageQueue().getQueueId());
        data.put("brokerName", result.getMessageQueue().getBrokerName());
        data.put("queueOffset", result.getQueueOffset());
        return data;
    }
}
