package com.xiesn.springboot.mq.rabbitmq;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * RabbitMQ 五种模式与交换机演示。
 * <p>
 * 五种模式：简单队列、工作队列、发布订阅（fanout）、路由（direct）、主题（topic）。
 * 交换机再补上 headers，以及简单/工作模式用到的默认交换机（名字为空字符串）。
 * 生产者确认、死信、延迟、幂等在 #120，不放在本模块。
 */
@SpringBootApplication
public class RabbitMqApplication {

    /**
     * 应用入口。启动前本机 5672 需要有 RabbitMQ。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(RabbitMqApplication.class, args);
    }
}
