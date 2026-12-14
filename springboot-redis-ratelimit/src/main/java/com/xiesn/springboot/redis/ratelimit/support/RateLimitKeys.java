package com.xiesn.springboot.redis.ratelimit.support;

import com.xiesn.springboot.redis.ratelimit.annotation.RateLimitAlgorithm;

/**
 * 组装 Redis 限流 key。查询串不参与 key，避免调用方用随机参数绕过额度。
 */
public final class RateLimitKeys {

    private static final int IDENTITY_MAX = 128;

    private RateLimitKeys() {
    }

    /**
     * 拼出限流 key。
     *
     * @param prefix     前缀
     * @param algorithm  算法
     * @param httpMethod 请求方法
     * @param uri        不含查询串的路径
     * @param identity   已经规范化的身份
     * @return Redis key
     */
    public static String redisKey(String prefix, RateLimitAlgorithm algorithm,
                                  String httpMethod, String uri, String identity) {
        return prefix + ':' + algorithm.name() + ':' + httpMethod + ':' + uri + ':' + identity;
    }

    /**
     * 按请求头区分调用方。头缺失时归到 anonymous，仍然限流，而不是放行。
     *
     * @param headerName  头名称
     * @param headerValue 头的值，可以空
     * @return 身份片段
     */
    public static String headerIdentity(String headerName, String headerValue) {
        String name = clip(headerName == null || headerName.isBlank() ? RateLimitHeaders.USER : headerName);
        String value = headerValue == null || headerValue.isBlank() ? "anonymous" : clip(headerValue.trim());
        return "header:" + name + ':' + value;
    }

    /**
     * 按远端地址区分调用方。
     *
     * @param remoteAddr {@code getRemoteAddr()} 的结果
     * @return 身份片段
     */
    public static String ipIdentity(String remoteAddr) {
        String ip = remoteAddr == null || remoteAddr.isBlank() ? "unknown" : clip(remoteAddr.trim());
        return "ip:" + ip;
    }

    /**
     * 去掉换行并截断，避免把超长头写进 Redis key。
     *
     * @param raw 原始文本
     * @return 截断后的文本
     */
    private static String clip(String raw) {
        String cleaned = raw.replace("\r", "").replace("\n", "");
        if (cleaned.length() <= IDENTITY_MAX) {
            return cleaned;
        }
        return cleaned.substring(0, IDENTITY_MAX);
    }
}
