package com.xiesn.springboot.mq.rocketmq.advanced;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * RocketMQ 重试、死信和轨迹。
 * <p>普通发送、过滤、顺序和事务在 #124。这里只看消费失败之后 Broker 和客户端怎么处理。</p>
 */
@SpringBootApplication
public class RocketmqAdvancedApplication {

    /**
     * 应用入口。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(RocketmqAdvancedApplication.class, args);
    }
}
