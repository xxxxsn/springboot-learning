package com.xiesn.springboot.redis.lua.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 只配置 key 前缀。脚本正文放在 classpath，不做成外置文件，避免换一份脚本却忘了它和 SHA 是绑在一起的。
 */
@ConfigurationProperties(prefix = "learning.redis-lua")
public class RedisLuaProperties {

    /**
     * 所有演示 key 的前缀，默认带哈希标签 {@code {demo}}，让多 key 脚本在 Cluster 上仍落在同一槽。
     */
    private String keyPrefix = "learning:lua:{demo}:";

    /**
     * @return 前缀，保证以冒号结尾，后面直接拼业务名
     */
    public String getKeyPrefix() {
        if (keyPrefix == null || keyPrefix.isBlank()) {
            return "learning:lua:{demo}:";
        }
        return keyPrefix.endsWith(":") ? keyPrefix : keyPrefix + ":";
    }

    /**
     * @param keyPrefix 前缀
     */
    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = keyPrefix;
    }
}
