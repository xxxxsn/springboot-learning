package com.xiesn.springboot.redis.lua.script;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * 启动时读入三段脚本。结果类型声明成 {@link Long}：脚本 {@code return 1} 是 Redis 整数回复，
 * 驱动会把它收成数字。如果声明成 String，整数回复对不上字符串反序列化，调用直接失败。
 * 需要返回文本时，脚本里要 {@code return '1'}，那是另一条路径，本模块的业务码用整数。
 */
@Component
public class LuaScriptCatalog {

    private final RedisScript<Long> stockDeduct;
    private final RedisScript<Long> compareAndSet;
    private final RedisScript<Long> transfer;

    /**
     * 从 classpath 加载。读失败就中止启动，避免请求进来才发现脚本是空的。
     */
    public LuaScriptCatalog() {
        this.stockDeduct = load("lua/stock-deduct.lua");
        this.compareAndSet = load("lua/compare-and-set.lua");
        this.transfer = load("lua/transfer.lua");
    }

    /**
     * @return 扣库存脚本
     */
    public RedisScript<Long> stockDeduct() {
        return stockDeduct;
    }

    /**
     * @return 比较并设置脚本
     */
    public RedisScript<Long> compareAndSet() {
        return compareAndSet;
    }

    /**
     * @return 转账脚本
     */
    public RedisScript<Long> transfer() {
        return transfer;
    }

    /**
     * 读取脚本全文。注释也算正文：改一句注释，SHA 就会变，这是预期行为。
     *
     * @param path classpath 路径
     * @return 可执行脚本
     */
    private static RedisScript<Long> load(String path) {
        ClassPathResource resource = new ClassPathResource(path);
        try (InputStream in = resource.getInputStream()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            DefaultRedisScript<Long> script = new DefaultRedisScript<>();
            script.setScriptText(text);
            script.setResultType(Long.class);
            return script;
        } catch (IOException ex) {
            throw new UncheckedIOException("读取 Lua 脚本失败: " + path, ex);
        }
    }
}
