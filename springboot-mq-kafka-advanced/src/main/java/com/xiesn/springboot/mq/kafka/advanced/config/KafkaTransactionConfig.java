package com.xiesn.springboot.mq.kafka.advanced.config;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.ProducerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * 给 {@code KafkaTemplate.executeInTransaction} 用的事务生产者工厂。
 * <p>
 * {@code ProducerFactory.transactionCapable()} 为 true 的条件是调用过
 * {@link DefaultKafkaProducerFactory#setTransactionIdPrefix(String)}。
 * Boot 的 {@code spring.kafka.producer.transaction-id-prefix} 最终也是设这个前缀；
 * 这里自己建工厂，是为了在代码里看见前缀，而不是只留在自动配置里。
 * 有这个 Bean 时，Boot 不再创建另一份 {@code ProducerFactory}。
 * </p>
 * <p>
 * 每个事务生产者的 {@code transactional.id} 是「前缀 + 序号」。多实例部署时前缀必须各不相同，
 * 否则后启动的实例会把先启动的围栏掉（{@code ProducerFencedException}）。
 * </p>
 */
@Configuration
public class KafkaTransactionConfig {

    /**
     * @param bootstrapServers    broker 地址
     * @param transactionIdPrefix 事务 id 前缀，来自配置，缺省 kafka-adv-
     * @return 支持本地事务的生产者工厂
     */
    @Bean
    public ProducerFactory<Object, Object> kafkaProducerFactory(
            @Value("${spring.kafka.bootstrap-servers}") String bootstrapServers,
            @Value("${spring.kafka.producer.transaction-id-prefix:kafka-adv-}") String transactionIdPrefix) {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        // 泛型用 Object，才能替换 Boot 自动配置要注入的 ProducerFactory<Object, Object>。
        DefaultKafkaProducerFactory<Object, Object> factory = new DefaultKafkaProducerFactory<>(props);
        factory.setTransactionIdPrefix(transactionIdPrefix);
        return factory;
    }
}
