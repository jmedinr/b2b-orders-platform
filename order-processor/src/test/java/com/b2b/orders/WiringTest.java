package com.b2b.orders;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.infrastructure.kafka.OrderCreatedListener;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.test.context.ActiveProfiles;

/** RNF-02, RNF-03: the context assembles every adapter and the consumer carries the limits the time budget assumes. */
@SpringBootTest
@ActiveProfiles("web-only")
class WiringTest {

    @Autowired
    private ProcessOrderUseCase useCase;

    @Autowired
    private OrderCreatedListener listener;

    @Autowired
    private ConcurrentKafkaListenerContainerFactory<byte[], byte[]> orderCreatedContainerFactory;

    @Test
    void should_assemble_the_use_case_and_the_listener() {
        assertThat(useCase).isNotNull();
        assertThat(listener).isNotNull();
    }

    @Test
    void should_configure_the_consumer_for_manual_commit_by_record_and_the_poll_limits() {
        var config = orderCreatedContainerFactory.getConsumerFactory().getConfigurationProperties();

        assertThat(config.get(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG)).isEqualTo(false);
        assertThat(config.get(ConsumerConfig.MAX_POLL_RECORDS_CONFIG)).isEqualTo(3);
        assertThat(config.get(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG)).isEqualTo(300_000);
        assertThat(config.get(ConsumerConfig.MAX_PARTITION_FETCH_BYTES_CONFIG)).isEqualTo(1_048_576);
        assertThat(orderCreatedContainerFactory.getContainerProperties().getAckMode())
                .isEqualTo(ContainerProperties.AckMode.RECORD);
    }
}
