package com.xiesn.springboot.redis.dlock;

import com.xiesn.springboot.redis.dlock.config.DistributedLockProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * Redis 分布式锁演示。
 * <p>自己实现令牌校验的获取和释放、看门狗续期，以及 {@code @DistributedLock}。
 * 不引入 Redisson：#94 才是那条封装好的路径。这里把「为什么不能直接 DEL」和「租约到了谁来续」留在能读到的脚本里。</p>
 */
@SpringBootApplication
@EnableConfigurationProperties(DistributedLockProperties.class)
public class RedisDistributedLockApplication {

    /**
     * 应用入口。需要本机 redis-server。测试会另起一个临时实例。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(RedisDistributedLockApplication.class, args);
    }
}
