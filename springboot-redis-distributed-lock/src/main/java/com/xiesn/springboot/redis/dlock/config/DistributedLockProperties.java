package com.xiesn.springboot.redis.dlock.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 只配置锁 key 的前缀。租约和等待时间跟每次加锁走，不做成全局默认，避免注解上的数字被配置悄悄改掉。
 */
@ConfigurationProperties(prefix = "learning.dlock")
public class DistributedLockProperties {

    private String keyPrefix = "learning:dlock:{demo}:";

    /**
     * @return 以冒号结尾的前缀
     */
    public String getKeyPrefix() {
        if (keyPrefix == null || keyPrefix.isBlank()) {
            return "learning:dlock:{demo}:";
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
