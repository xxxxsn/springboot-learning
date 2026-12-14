package com.xiesn.springboot.redis.ratelimit.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.redis.ratelimit.annotation.RateLimit;
import com.xiesn.springboot.redis.ratelimit.config.RateLimitProperties;
import com.xiesn.springboot.redis.ratelimit.error.RateLimitErrorCode;
import com.xiesn.springboot.redis.ratelimit.model.RateLimitDecision;
import com.xiesn.springboot.redis.ratelimit.model.RateLimitRule;
import com.xiesn.springboot.redis.ratelimit.service.RateLimitService;
import com.xiesn.springboot.redis.ratelimit.support.ClientIdentity;
import com.xiesn.springboot.redis.ratelimit.support.RateLimitHeaders;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

/**
 * 在进控制器之前扣额度。拒绝时直接写 429 或 503，不把请求交给业务方法。
 * <p>common 的全局异常默认仍是 HTTP 200 信封，限流要让网关看见真实状态码，所以在这里写响应。</p>
 */
@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(RateLimitInterceptor.class);

    private final RateLimitService rateLimitService;
    private final RateLimitProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * 注入限流服务和 JSON 写出器。
     *
     * @param rateLimitService 限流服务
     * @param properties       开关
     * @param objectMapper     JSON
     */
    public RateLimitInterceptor(RateLimitService rateLimitService,
                                RateLimitProperties properties,
                                ObjectMapper objectMapper) {
        this.rateLimitService = rateLimitService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    /**
     * 没有注解或开关关闭时放行。
     *
     * @param request  请求
     * @param response 响应
     * @param handler  处理器
     * @return 是否继续进入控制器
     */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (!properties.isEnabled() || !(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        RateLimit annotation = resolveAnnotation(handlerMethod);
        if (annotation == null) {
            return true;
        }
        RateLimitRule rule = RateLimitRule.from(annotation);
        String identity = ClientIdentity.resolve(request, rule);
        RateLimitDecision decision = rateLimitService.acquire(
                rule, request.getMethod(), request.getRequestURI(), identity);
        writeLimitHeaders(response, decision);
        if (decision.allowed()) {
            return true;
        }
        HttpStatus status = decision.redisUnavailable()
                ? HttpStatus.SERVICE_UNAVAILABLE
                : HttpStatus.TOO_MANY_REQUESTS;
        RateLimitErrorCode error = decision.redisUnavailable()
                ? RateLimitErrorCode.REDIS_UNAVAILABLE
                : RateLimitErrorCode.TOO_MANY_REQUESTS;
        log.info("[ratelimit] reject algo={} identity={} status={} remaining={} resetMs={}",
                decision.algorithm(), identity, status.value(), decision.remaining(), decision.resetMillis());
        response.setStatus(status.value());
        response.setHeader("Retry-After", Long.toString(retryAfterSeconds(decision.resetMillis())));
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), R.fail(error));
        return false;
    }

    /**
     * 方法注解优先于类注解。
     *
     * @param handlerMethod 当前处理器
     * @return 注解，没有则 null
     */
    private static RateLimit resolveAnnotation(HandlerMethod handlerMethod) {
        RateLimit method = handlerMethod.getMethodAnnotation(RateLimit.class);
        if (method != null) {
            return method;
        }
        return handlerMethod.getBeanType().getAnnotation(RateLimit.class);
    }

    /**
     * 无论放行还是拒绝都写额度头，调用方可以在撞限额之前减速。
     *
     * @param response 响应
     * @param decision 决策
     */
    private static void writeLimitHeaders(HttpServletResponse response, RateLimitDecision decision) {
        response.setHeader(RateLimitHeaders.LIMIT, Integer.toString(decision.limit()));
        response.setHeader(RateLimitHeaders.REMAINING, Integer.toString(decision.remaining()));
        response.setHeader(RateLimitHeaders.RESET_MS, Long.toString(Math.max(0L, decision.resetMillis())));
        response.setHeader(RateLimitHeaders.ALGORITHM, decision.algorithm().name());
    }

    /**
     * {@code Retry-After} 以秒为单位，至少 1 秒。
     *
     * @param resetMillis 剩余毫秒
     * @return 秒
     */
    private static long retryAfterSeconds(long resetMillis) {
        long millis = Math.max(1L, resetMillis);
        return (millis + 999) / 1000;
    }
}
