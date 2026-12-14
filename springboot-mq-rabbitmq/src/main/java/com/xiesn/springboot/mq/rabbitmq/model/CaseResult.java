package com.xiesn.springboot.mq.rabbitmq.model;

import java.util.List;
import java.util.Map;

/**
 * 一次案例调用的观察结果。{@code matched} 表示实际消费队列和绑定规则算出的预期一致。
 *
 * @param caseId      案例名
 * @param explanation 这个案例在演示什么、消息怎么走
 * @param matched     实际消费是否与预期一致
 * @param detail      交换机、routing key、预期队列等
 * @param consumed    消费者记录
 */
public record CaseResult(
        String caseId,
        String explanation,
        boolean matched,
        Map<String, Object> detail,
        List<ConsumedRecord> consumed
) {
}
