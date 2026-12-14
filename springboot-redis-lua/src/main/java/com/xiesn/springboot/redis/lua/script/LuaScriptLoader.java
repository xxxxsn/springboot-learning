package com.xiesn.springboot.redis.lua.script;

import com.xiesn.springboot.redis.lua.support.LuaKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动时把三段脚本装进 Redis。装不进去就让启动失败：后面的接口都依赖 SHA，晚失败会变成第一笔请求才爆。
 */
@Component
public class LuaScriptLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LuaScriptLoader.class);

    private final LuaScriptCatalog catalog;
    private final LuaScriptExecutor executor;
    private final LuaKeys keys;

    /**
     * @param catalog  脚本正文
     * @param executor 负责 SCRIPT LOAD
     * @param keys     打出前缀，方便 redis-cli 里对照
     */
    public LuaScriptLoader(LuaScriptCatalog catalog, LuaScriptExecutor executor, LuaKeys keys) {
        this.catalog = catalog;
        this.executor = executor;
        this.keys = keys;
    }

    /**
     * 加载扣库存、CAS、转账三份脚本。
     *
     * @param args 启动参数，这里不用
     */
    @Override
    public void run(ApplicationArguments args) {
        executor.load(catalog.stockDeduct());
        executor.load(catalog.compareAndSet());
        executor.load(catalog.transfer());
        log.info("[redis-lua] 脚本已加载，key 前缀 {}", keys.prefix());
    }
}
