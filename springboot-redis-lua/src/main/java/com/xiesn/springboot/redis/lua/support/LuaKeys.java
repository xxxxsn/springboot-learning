package com.xiesn.springboot.redis.lua.support;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.redis.lua.config.RedisLuaProperties;
import com.xiesn.springboot.redis.lua.error.LuaErrorCode;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * 拼演示用的 Redis key。字符集收紧，是为了业务名里的 {@code *} 或空格不会把按前缀清理变成全库扫描。
 */
@Component
public class LuaKeys {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_\\-]{1,32}");

    private final RedisLuaProperties properties;

    /**
     * @param properties key 前缀
     */
    public LuaKeys(RedisLuaProperties properties) {
        this.properties = properties;
    }

    /**
     * @param sku 商品名
     * @return 库存 key
     */
    public String stock(String sku) {
        return properties.getKeyPrefix() + "stock:" + requireName(sku, "sku");
    }

    /**
     * @param name 账户名
     * @return 余额 key
     */
    public String account(String name) {
        return properties.getKeyPrefix() + "acct:" + requireName(name, "account");
    }

    /**
     * @param name 演示名
     * @return 比较并设置的 key
     */
    public String cas(String name) {
        return properties.getKeyPrefix() + "cas:" + requireName(name, "name");
    }

    /**
     * @return 清理用的前缀。调用方只能删这个前缀下的 key
     */
    public String prefix() {
        return properties.getKeyPrefix();
    }

    /**
     * 拒绝空名和通配符。哈希标签已经在前缀里，业务名再带 {@code {}} 会再切出一个槽。
     *
     * @param raw   原始名字
     * @param label 报错时用的字段名
     * @return 去掉首尾空白后的名字
     */
    public static String requireName(String raw, String label) {
        if (raw == null || !NAME.matcher(raw.trim()).matches()) {
            throw new BusinessException(LuaErrorCode.BAD_REQUEST, label + " 只能是 1 到 32 位字母、数字、下划线或连字符");
        }
        return raw.trim();
    }
}
