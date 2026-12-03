package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.application.port.out.IdGeneratorPort;
import com.b2b.orders.application.port.out.ProcessingMetrics;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.ContainerProperties;

/** Builds the Kafka pieces with the settings of architecture proposal sections 5 and 6; the config package registers them. */
public final class KafkaInfrastructure {

    private KafkaInfrastructure() {}

    public static KafkaTemplate<String, byte[]> template(OrderKafkaProperties properties) {
        Map<String, Object> config = new HashMap<>();
        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.bootstrapServers());
        config.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        config.put(ProducerConfig.ACKS_CONFIG, "all");
        config.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, (int) properties.requestTimeout().toMillis());
        config.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, (int) properties.deliveryTimeout().toMillis());
        config.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, properties.maxBlock().toMillis());
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class);
        ProducerFactory<String, byte[]> factory = new DefaultKafkaProducerFactory<>(config);
        return new KafkaTemplate<>(factory);
    }

    public static OrderCreatedListener listener(ProcessOrderUseCase useCase, KafkaTemplate<String, byte[]> template,
            OrderKafkaProperties properties, IdGeneratorPort ids, ProcessingMetrics metrics, Clock clock) {
        return new OrderCreatedListener(useCase, new OrderCreatedParser(),
                new DeadLetterPublisher(template, properties, metrics, clock), ids,
                properties.maxPayloadBytes());
    }

    public static KafkaResultPublisher resultPublisher(KafkaTemplate<String, byte[]> template,
            OrderKafkaProperties properties) {
        return new KafkaResultPublisher(template, properties);
    }

    /**
     * The container factory of the listener: bytes in, auto-commit off, the container commits each record when the
     * listener returns without an exception (AckMode.RECORD), and at most {@code max.poll.records} per poll so the
     * worst case per poll stays below {@code max.poll.interval.ms}.
     */
    public static ConcurrentKafkaListenerContainerFactory<byte[], byte[]> containerFactory(
            OrderKafkaProperties properties, KafkaTemplate<String, byte[]> template, IdGeneratorPort ids,
            ProcessingMetrics metrics, Clock clock) {
        ConcurrentKafkaListenerContainerFactory<byte[], byte[]> factory = new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory(properties));
        factory.setConcurrency(properties.concurrency());
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        factory.getContainerProperties().setDeliveryAttemptHeader(true);
        factory.setCommonErrorHandler(KafkaErrorHandling.create(properties, new OrderCreatedParser(),
                new DeadLetterPublisher(template, properties, metrics, clock), ids));
        return factory;
    }

    private static ConsumerFactory<byte[], byte[]> consumerFactory(OrderKafkaProperties properties) {
        Map<String, Object> config = new HashMap<>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.bootstrapServers());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, properties.groupId());
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, properties.maxPollRecords());
        config.put(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, (int) properties.maxPollInterval().toMillis());
        config.put(ConsumerConfig.MAX_PARTITION_FETCH_BYTES_CONFIG, properties.maxMessageBytes());
        config.put(ConsumerConfig.FETCH_MAX_BYTES_CONFIG, properties.maxMessageBytes());
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        return new DefaultKafkaConsumerFactory<>(config);
    }
}
