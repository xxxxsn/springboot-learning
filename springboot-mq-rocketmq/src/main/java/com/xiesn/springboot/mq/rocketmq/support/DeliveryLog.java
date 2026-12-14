package com.xiesn.springboot.mq.rocketmq.support;

import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 进程内收件箱。
 * <p>只为了把「发出去」和「监听器真正执行」对上，重启就没了。
 * 不能当作消费位点或幂等库。</p>
 */
@Component
public class DeliveryLog {

    private static final Logger log = LoggerFactory.getLogger(DeliveryLog.class);

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<Delivery>> buckets = new ConcurrentHashMap<>();

    /**
     * 记录一次投递。并发监听器会同时调用，用 CopyOnWriteArrayList 保证遍历不抛异常。
     *
     * @param caseId  案例名
     * @param message 原始消息。重试次数、队列都在这里，String 监听器拿不到
     */
    public void append(String caseId, MessageExt message) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        Delivery delivery = new Delivery(
                caseId,
                body,
                message.getMsgId(),
                message.getKeys() == null ? "" : message.getKeys(),
                message.getTags() == null ? "" : message.getTags(),
                message.getQueueId(),
                message.getReconsumeTimes(),
                message.getBornTimestamp(),
                System.currentTimeMillis()
        );
        buckets.computeIfAbsent(caseId, key -> new CopyOnWriteArrayList<>()).add(delivery);
        log.info("[rocketmq] case={} msgId={} tag={} queueId={} reconsumeTimes={} body={}",
                caseId, delivery.msgId(), delivery.tags(), delivery.queueId(), delivery.reconsumeTimes(), body);
    }

    /**
     * 按案例和正文片段过滤。token 为空时返回该案例全部记录。
     *
     * @param caseId 案例名
     * @param token  正文里要包含的片段，可空
     * @return 到达顺序的快照
     */
    public List<Delivery> find(String caseId, String token) {
        List<Delivery> all = buckets.getOrDefault(caseId, new CopyOnWriteArrayList<>());
        if (token == null || token.isBlank()) {
            return List.copyOf(all);
        }
        return all.stream().filter(item -> item.body().contains(token)).toList();
    }
}
