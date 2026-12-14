package com.xiesn.springboot.mq.rabbitmq.advanced;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * RabbitMQ 可靠性演示：生产者确认、消费者手动确认、死信、延迟、消费幂等。
 * <p>
 * 五种路由模式在 #119。这里每条案例都回答「失败时消息去哪」：
 * broker 没收下、路由不到队列、消费者拒绝、过期、队列满、重复投递。
 */
@SpringBootApplication
public class RabbitMqAdvancedApplication {

    /**
     * 应用入口。启动前本机 5672 需要有 RabbitMQ。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(RabbitMqAdvancedApplication.class, args);
    }
}
