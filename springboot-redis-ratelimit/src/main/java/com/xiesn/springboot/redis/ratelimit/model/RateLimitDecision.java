package com.xiesn.springboot.redis.ratelimit.model;

import com.xiesn.springboot.redis.ratelimit.annotation.RateLimitAlgorithm;

/**
 * 一次限流判断的结果。
 *
 * @param allowed           是否放行
 * @param redisUnavailable  Redis 不可用。此时拒绝请求，而不是当成未超限
 * @param limit             规则额度
 * @param remaining         剩余次数，向下取整
 * @param resetMillis       距离恢复的毫秒数
 * @param algorithm         算法
 */
public record RateLimitDecision(
        boolean allowed,
        boolean redisUnavailable,
        int limit,
        int remaining,
        long resetMillis,
        RateLimitAlgorithm algorithm) {

    /**
     * Redis 故障时的拒绝结果。
     *
     * @param rule 当前规则
     * @return 拒绝决策
     */
    public static RateLimitDecision unavailable(RateLimitRule rule) {
        return new RateLimitDecision(false, true, rule.limit(), 0, 1_000L, rule.algorithm());
    }
}
