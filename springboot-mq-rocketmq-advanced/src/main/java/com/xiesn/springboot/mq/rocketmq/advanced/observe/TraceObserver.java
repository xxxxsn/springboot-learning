package com.xiesn.springboot.mq.rocketmq.advanced.observe;

import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
import org.apache.rocketmq.client.trace.TraceBean;
import org.apache.rocketmq.client.trace.TraceContext;
import org.apache.rocketmq.client.trace.TraceDataEncoder;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 从 RMQ_SYS_TRACE_TOPIC 读轨迹。
 * <p>演示：轨迹消息的正文可以用 {@link TraceDataEncoder#decoderFromTraceDataString(String)} 解开，
 * 里面有 Pub、SubBefore、SubAfter。msgId 对得上业务消息，才说明这条轨迹属于它。
 * 关键行为：轨迹由客户端异步发出，刚消费完立刻查可能是空的。这里最多等 10 秒。
 * 容易错：用业务消费组去订阅轨迹 Topic，把轨迹和业务消息混在一个监听器里；
 * 每次查询用新的消费组并从第一条开始拉，是为了不依赖上次的位点。Broker 上要允许创建这个系统 Topic，
 * broker.conf 里的 traceTopicEnable=true 就是为这个准备的。</p>
 */
@Component
public class TraceObserver {

    private static final Logger log = LoggerFactory.getLogger(TraceObserver.class);
    private static final String TRACE_TOPIC = "RMQ_SYS_TRACE_TOPIC";

    private final String nameServer;

    public TraceObserver(@Value("${rocketmq.name-server}") String nameServer) {
        this.nameServer = nameServer;
    }

    /**
     * @param msgId       SendResult.getMsgId()
     * @param offsetMsgId SendResult.getOffsetMsgId()，轨迹里有时记的是这个
     * @return 命中的轨迹行。10 秒内没有就返回空列表，不假装有轨迹
     */
    public List<Map<String, Object>> query(String msgId, String offsetMsgId) {
        DefaultLitePullConsumer consumer = new DefaultLitePullConsumer("rmq125-trace-pull-" + UUID.randomUUID());
        consumer.setNamesrvAddr(nameServer);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setVipChannelEnabled(false);
        List<Map<String, Object>> hits = new ArrayList<>();
        try {
            consumer.subscribe(TRACE_TOPIC, "*");
            consumer.start();
            long deadline = System.currentTimeMillis() + 10000;
            while (System.currentTimeMillis() < deadline && !hasPubAndConsume(hits)) {
                List<MessageExt> batch = consumer.poll(1000);
                if (batch == null || batch.isEmpty()) {
                    continue;
                }
                for (MessageExt message : batch) {
                    collect(message, msgId, offsetMsgId, hits);
                }
            }
        } catch (Exception ex) {
            log.warn("[rocketmq-advanced] 读取轨迹失败 msgId={}", msgId, ex);
        } finally {
            consumer.shutdown();
        }
        return hits;
    }

    private static void collect(MessageExt message, String msgId, String offsetMsgId, List<Map<String, Object>> hits) {
        String text = new String(message.getBody(), StandardCharsets.UTF_8);
        List<TraceContext> contexts;
        try {
            contexts = TraceDataEncoder.decoderFromTraceDataString(text);
        } catch (RuntimeException ex) {
            return;
        }
        for (TraceContext context : contexts) {
            if (context.getTraceBeans() == null) {
                continue;
            }
            for (TraceBean bean : context.getTraceBeans()) {
                if (!sameMessage(bean, msgId, offsetMsgId)) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("traceType", context.getTraceType() == null ? "" : context.getTraceType().name());
                row.put("group", context.getGroupName());
                row.put("success", context.isSuccess());
                row.put("costTime", context.getCostTime());
                row.put("topic", bean.getTopic());
                row.put("msgId", bean.getMsgId());
                row.put("retryTimes", bean.getRetryTimes());
                hits.add(row);
            }
        }
    }

    private static boolean sameMessage(TraceBean bean, String msgId, String offsetMsgId) {
        return equalsId(bean.getMsgId(), msgId)
                || equalsId(bean.getMsgId(), offsetMsgId)
                || equalsId(bean.getOffsetMsgId(), msgId)
                || equalsId(bean.getOffsetMsgId(), offsetMsgId);
    }

    private static boolean equalsId(String left, String right) {
        return left != null && right != null && !right.isBlank() && left.equals(right);
    }

    private static boolean hasPubAndConsume(List<Map<String, Object>> hits) {
        boolean pub = hits.stream().anyMatch(row -> "Pub".equals(row.get("traceType")));
        boolean sub = hits.stream().anyMatch(row -> "SubAfter".equals(row.get("traceType")));
        return pub && sub;
    }
}
