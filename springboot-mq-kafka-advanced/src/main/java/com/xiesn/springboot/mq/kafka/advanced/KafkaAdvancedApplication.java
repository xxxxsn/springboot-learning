package com.xiesn.springboot.mq.kafka.advanced;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * #122 Kafka 进阶：幂等生产者、分区顺序、事务可见性、消费-处理-生产（EOS）、消费端业务幂等。
 * <p>
 * 依赖 Boot 3.5.16 管理的 spring-kafka 3.3.16 / kafka-clients 3.9.2。
 * 该 BOM 不提供 spring-boot-starter-kafka 坐标，自动配置仍在 spring-boot-autoconfigure 里，
 * 只要 classpath 上有 KafkaTemplate 就会生效。
 * 分区和消费组在 #121，这里不再重复。
 * </p>
 */
@SpringBootApplication
public class KafkaAdvancedApplication {

    /**
     * 应用入口。端口 8122（8000 + 模块编号 122）。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(KafkaAdvancedApplication.class, args);
    }
}
