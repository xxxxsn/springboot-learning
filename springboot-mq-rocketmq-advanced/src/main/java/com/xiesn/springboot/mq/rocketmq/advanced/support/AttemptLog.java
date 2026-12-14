package com.xiesn.springboot.mq.rocketmq.advanced.support;

import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 消费尝试日志。进程内，重启清空。
 * <p>重试案例要同时看到失败那一次和后来成功的那一次，所以失败也记。</p>
 */
@Component
public class AttemptLog {

    private static final Logger log = LoggerFactory.getLogger(AttemptLog.class);

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<Attempt>> buckets = new ConcurrentHashMap<>();

    /**
     * @param caseId  案例名
     * @param message 原始消息
     * @param failed  这次调用稍后是否会抛异常
     */
    public void append(String caseId, MessageExt message, boolean failed) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        Attempt attempt = new Attempt(
                caseId,
                body,
                message.getMsgId(),
                message.getReconsumeTimes(),
                message.getQueueId(),
                System.currentTimeMillis(),
                failed
        );
        buckets.computeIfAbsent(caseId, key -> new CopyOnWriteArrayList<>()).add(attempt);
        log.info("[rocketmq-advanced] case={} msgId={} reconsumeTimes={} failed={} queueId={} body={}",
                caseId, attempt.msgId(), attempt.reconsumeTimes(), failed, attempt.queueId(), body);
    }

    /**
     * @param caseId 案例名
     * @param token  正文片段，可空
     * @return 尝试列表
     */
    public List<Attempt> find(String caseId, String token) {
        List<Attempt> all = buckets.getOrDefault(caseId, new CopyOnWriteArrayList<>());
        if (token == null || token.isBlank()) {
            return List.copyOf(all);
        }
        return all.stream().filter(item -> item.body().contains(token)).toList();
    }
}
