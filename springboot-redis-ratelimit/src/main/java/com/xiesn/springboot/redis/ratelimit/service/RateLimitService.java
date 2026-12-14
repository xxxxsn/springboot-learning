package com.xiesn.springboot.redis.ratelimit.service;

import com.xiesn.springboot.redis.ratelimit.annotation.RateLimitAlgorithm;
import com.xiesn.springboot.redis.ratelimit.config.RateLimitProperties;
import com.xiesn.springboot.redis.ratelimit.model.RateLimitDecision;
import com.xiesn.springboot.redis.ratelimit.model.RateLimitRule;
import com.xiesn.springboot.redis.ratelimit.support.RateLimitKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * 用 Redis Lua 做原子限流。Redis 不可用时拒绝请求，避免故障期间额度失效。
 */
@Service
public class RateLimitService {

    private static final Logger log = LoggerFactory.getLogger(RateLimitService.class);

    private final StringRedisTemplate redis;
    private final RateLimitScripts scripts;
    private final RateLimitProperties properties;
    private final Clock clock;

    /**
     * 注入 Redis、脚本和时钟。测试可以提供可拨动的 {@link Clock}。
     *
     * @param redis      Redis 客户端
     * @param scripts    Lua 脚本
     * @param properties 前缀配置
     * @param clocks     可选时钟，缺省用系统 UTC
     */
    public RateLimitService(StringRedisTemplate redis,
                            RateLimitScripts scripts,
                            RateLimitProperties properties,
                            ObjectProvider<Clock> clocks) {
        this.redis = redis;
        this.scripts = scripts;
        this.properties = properties;
        this.clock = clocks.getIfAvailable(Clock::systemUTC);
    }

    /**
     * 申请一次额度。
     *
     * @param rule       规则
     * @param httpMethod 请求方法
     * @param uri        请求路径
     * @param identity   身份片段
     * @return 判断结果
     */
    public RateLimitDecision acquire(RateLimitRule rule, String httpMethod, String uri, String identity) {
        long windowMs = rule.windowMillis();
        String key = RateLimitKeys.redisKey(properties.getKeyPrefix(), rule.algorithm(), httpMethod, uri, identity);
        try {
            String raw = execute(rule, key, windowMs);
            if (raw == null) {
                log.error("[ratelimit] 脚本没有返回 key={}", key);
                return RateLimitDecision.unavailable(rule);
            }
            return parse(raw, rule);
        } catch (DataAccessException ex) {
            log.error("[ratelimit] Redis 不可用，拒绝请求 key={}", key, ex);
            return RateLimitDecision.unavailable(rule);
        }
    }

    /**
     * 按算法执行对应脚本。
     *
     * @param rule     规则
     * @param key      Redis key
     * @param windowMs 窗口毫秒
     * @return 脚本原文
     */
    private String execute(RateLimitRule rule, String key, long windowMs) {
        List<String> keys = List.of(key);
        return switch (rule.algorithm()) {
            case FIXED_WINDOW -> redis.execute(
                    scripts.fixedWindow(), keys, Integer.toString(rule.limit()), Long.toString(windowMs));
            case SLIDING_WINDOW -> redis.execute(
                    scripts.slidingWindow(),
                    keys,
                    Integer.toString(rule.limit()),
                    Long.toString(windowMs),
                    Long.toString(clock.millis()),
                    clock.millis() + "-" + UUID.randomUUID());
            case TOKEN_BUCKET -> redis.execute(
                    scripts.tokenBucket(),
                    keys,
                    Integer.toString(rule.limit()),
                    Long.toString(windowMs),
                    Long.toString(clock.millis()),
                    Long.toString(tokenTtlSeconds(windowMs)));
        };
    }

    /**
     * 解析 {@code allowed|remaining|resetMs}。
     *
     * @param raw  脚本返回
     * @param rule 规则
     * @return 决策
     */
    private static RateLimitDecision parse(String raw, RateLimitRule rule) {
        String[] parts = raw.split("\\|", -1);
        if (parts.length != 3) {
            throw new IllegalStateException("限流脚本返回无法识别: " + raw);
        }
        boolean allowed = "1".equals(parts[0]);
        int remaining = Integer.parseInt(parts[1]);
        long resetMillis = Long.parseLong(parts[2]);
        return new RateLimitDecision(allowed, false, rule.limit(), remaining, resetMillis, rule.algorithm());
    }

    /**
     * 令牌桶 key 的过期时间，至少 2 秒，避免空桶永久占用。
     *
     * @param windowMs 窗口毫秒
     * @return 秒
     */
    private static long tokenTtlSeconds(long windowMs) {
        long seconds = (windowMs + 999) / 1000 * 2;
        return Math.max(2L, seconds);
    }

    /**
     * 供日志和测试复用的 key。
     *
     * @param algorithm  算法
     * @param httpMethod 方法
     * @param uri        路径
     * @param identity   身份
     * @return Redis key
     */
    public String key(RateLimitAlgorithm algorithm, String httpMethod, String uri, String identity) {
        return RateLimitKeys.redisKey(properties.getKeyPrefix(), algorithm, httpMethod, uri, identity);
    }
}
