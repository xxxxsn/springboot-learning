package com.xiesn.springboot.mq.rabbitmq.advanced.model;

import java.util.List;
import java.util.Map;

/**
 * 一次可靠性案例的观察结果。
 *
 * @param caseId      案例名
 * @param explanation 确认 / 拒绝 / 死信 / 延迟 / 幂等分别在什么条件下发生
 * @param matched     实际行为是否符合这个案例的预期
 * @param detail      broker confirm、退回原因、耗时、重试次数等
 * @param consumed    账本记录
 */
public record CaseResult(
        String caseId,
        String explanation,
        boolean matched,
        Map<String, Object> detail,
        List<ConsumedRecord> consumed
) {
}
