package com.xiesn.springboot.mq.kafka;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * #121 Kafka 基础案例：分区、消费组、offset。
 * <p>
 * 案例本身用 {@link org.apache.kafka.clients.producer.KafkaProducer} /
 * {@link org.apache.kafka.clients.consumer.KafkaConsumer} 写，是为了把分区分配、
 * 提交点、seek 的时机暴露出来。依赖 {@code spring-kafka} 3.3.16（Boot 3.5.16 管理，
 * 传递 kafka-clients 3.9.2）。这个版本的 BOM 里没有 {@code spring-boot-starter-kafka} 坐标。
 * 幂等、事务、EOS 在 #122，不在本模块里混。
 * </p>
 */
@SpringBootApplication
public class KafkaLearningApplication {

    /**
     * 应用入口。端口 8121（8000 + 模块编号 121）。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(KafkaLearningApplication.class, args);
    }
}
