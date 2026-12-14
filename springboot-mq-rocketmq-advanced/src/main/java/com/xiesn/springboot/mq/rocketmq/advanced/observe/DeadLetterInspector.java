package com.xiesn.springboot.mq.rocketmq.advanced.observe;

import com.xiesn.springboot.mq.rocketmq.advanced.config.AdvancedTopics;
import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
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
 * 查看死信队列里的消息。
 * <p>演示：死信 Topic 是 {@code %DLQ%} 加上原消费组名。用一个全新的拉取组从最早位点读，读完就关。
 * 关键行为：只在原消费者已经把消息投进死信之后再订阅。订阅本身在 autoCreateTopicEnable=true 时会建 Topic，
 * 如果死信还没生成就订阅，会先得到一个普通 Topic，后面的死信可能对不上。
 * 容易错：用原来的推送消费组订阅死信。那个组的订阅关系是业务 Topic，改成死信会把原来的订阅冲掉。</p>
 */
@Component
public class DeadLetterInspector {

    private static final Logger log = LoggerFactory.getLogger(DeadLetterInspector.class);

    private final String nameServer;

    public DeadLetterInspector(@Value("${rocketmq.name-server}") String nameServer) {
        this.nameServer = nameServer;
    }

    /**
     * 在给定时间内反复拉取，直到看到消息或超时。
     *
     * @param consumerGroup 产生死信的原消费组
     * @param waitMillis    最长等待
     * @return 读到的死信。超时为空列表
     */
    public List<Map<String, Object>> inspect(String consumerGroup, long waitMillis) {
        String topic = AdvancedTopics.DLQ_PREFIX + consumerGroup;
        long deadline = System.currentTimeMillis() + waitMillis;
        List<Map<String, Object>> found = List.of();
        while (System.currentTimeMillis() < deadline) {
            found = pullOnce(topic);
            if (!found.isEmpty()) {
                return found;
            }
            try {
                Thread.sleep(400);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return found;
            }
        }
        return found;
    }

    private List<Map<String, Object>> pullOnce(String topic) {
        DefaultLitePullConsumer consumer = new DefaultLitePullConsumer("rmq125-dlq-pull-" + UUID.randomUUID());
        consumer.setNamesrvAddr(nameServer);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setVipChannelEnabled(false);
        List<Map<String, Object>> rows = new ArrayList<>();
        try {
            consumer.subscribe(topic, "*");
            consumer.start();
            long deadline = System.currentTimeMillis() + 2000;
            while (System.currentTimeMillis() < deadline) {
                List<MessageExt> batch = consumer.poll(500);
                if (batch == null || batch.isEmpty()) {
                    continue;
                }
                for (MessageExt message : batch) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("topic", topic);
                    row.put("msgId", message.getMsgId());
                    row.put("keys", message.getKeys());
                    row.put("reconsumeTimes", message.getReconsumeTimes());
                    row.put("body", new String(message.getBody(), StandardCharsets.UTF_8));
                    rows.add(row);
                }
                if (!rows.isEmpty()) {
                    break;
                }
            }
        } catch (Exception ex) {
            log.info("[rocketmq-advanced] 死信 Topic 还不可读 topic={} : {}", topic, ex.getMessage());
        } finally {
            consumer.shutdown();
        }
        return rows;
    }
}
