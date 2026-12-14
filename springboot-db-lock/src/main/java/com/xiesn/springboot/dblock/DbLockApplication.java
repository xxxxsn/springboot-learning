package com.xiesn.springboot.dblock;

import com.xiesn.springboot.dblock.config.DbLockProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * 数据库锁演示启动类。
 * <p>用嵌入式 H2 把四种扣库存写法和一次真正的死锁放在同一进程里：
 * 读改写覆盖、单条条件更新、乐观锁版本号、{@code SELECT ... FOR UPDATE}。
 * 不引入 MyBatis / JPA，是为了让锁出现在能直接看见的 SQL 里，而不是藏在注解生成的语句中。</p>
 */
@SpringBootApplication
@EnableConfigurationProperties(DbLockProperties.class)
public class DbLockApplication {

    /**
     * 应用入口。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(DbLockApplication.class, args);
    }
}
