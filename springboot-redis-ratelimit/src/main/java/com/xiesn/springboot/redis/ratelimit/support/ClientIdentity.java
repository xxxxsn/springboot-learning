package com.xiesn.springboot.redis.ratelimit.support;

import com.xiesn.springboot.redis.ratelimit.annotation.RateLimitDimension;
import com.xiesn.springboot.redis.ratelimit.model.RateLimitRule;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 从当前请求解析限流身份。
 */
public final class ClientIdentity {

    private ClientIdentity() {
    }

    /**
     * 按规则取出身份片段。
     *
     * @param request 当前请求
     * @param rule    生效规则
     * @return 身份片段
     */
    public static String resolve(HttpServletRequest request, RateLimitRule rule) {
        if (rule.dimension() == RateLimitDimension.HEADER) {
            return RateLimitKeys.headerIdentity(rule.header(), request.getHeader(rule.header()));
        }
        return RateLimitKeys.ipIdentity(request.getRemoteAddr());
    }
}
