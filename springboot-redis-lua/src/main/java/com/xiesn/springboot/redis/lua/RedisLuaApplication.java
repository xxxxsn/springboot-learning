package com.xiesn.springboot.redis.lua;

import com.xiesn.springboot.redis.lua.config.RedisLuaProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * Redis Lua 演示启动类。
 * <p>脚本在 Redis 里原子执行：扣库存、比较并设置、两个余额一起改。
 * 用来对照「客户端先 GET 再 SET」在并发下会丢更新。分布式锁和限流各自有模块，这里不重复做。</p>
 */
@SpringBootApplication
@EnableConfigurationProperties(RedisLuaProperties.class)
public class RedisLuaApplication {

    /**
     * 应用入口。启动时会向当前 Redis 加载脚本，连不上就直接失败，而不是带着空脚本继续服务。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(RedisLuaApplication.class, args);
    }
}
