package com.xiesn.springboot.redis.ratelimit.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 限流开关与 Redis key 前缀。
 */
@ConfigurationProperties(prefix = "learning.ratelimit")
public class RateLimitProperties {

    /** 关闭后注解仍在，但拦截器直接放行 */
    private boolean enabled = true;

    /** Redis key 前缀，避免和别的业务串 key */
    private String keyPrefix = "rl";

    /**
     * 是否启用限流。
     *
     * @return 启用则为 true
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 设置是否启用限流。
     *
     * @param enabled 启用则为 true
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * 获取 key 前缀。空白时回落到 {@code rl}。
     *
     * @return 前缀
     */
    public String getKeyPrefix() {
        if (keyPrefix == null || keyPrefix.isBlank()) {
            return "rl";
        }
        return keyPrefix;
    }

    /**
     * 设置 key 前缀。
     *
     * @param keyPrefix 前缀
     */
    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = keyPrefix;
    }
}
