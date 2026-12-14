package com.xiesn.springboot.mq.rocketmq;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * RocketMQ 5 基础案例启动类。
 * <p>使用 {@code rocketmq-spring-boot-starter} 2.3.6 的 Remoting 客户端，对接 5.3.x Broker。
 * 重试、死信和轨迹在 #125；本地消息表在 #123，本模块只演示 RocketMQ 自己的事务消息。</p>
 */
@SpringBootApplication
public class RocketmqApplication {

    /**
     * 应用入口。NameServer 未就绪时消费者会反复重连，发送接口会失败。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(RocketmqApplication.class, args);
    }
}
