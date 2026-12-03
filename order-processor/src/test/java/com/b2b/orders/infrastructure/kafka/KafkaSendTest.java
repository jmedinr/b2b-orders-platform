package com.b2b.orders.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.b2b.orders.application.port.out.TransientInfrastructureException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

class KafkaSendTest {

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, byte[]> template = mock(KafkaTemplate.class);
    private final ProducerRecord<String, byte[]> record = new ProducerRecord<>("t", "k", new byte[0]);

    @Test
    void should_report_an_interruption_as_transient_infrastructure_so_the_message_is_redelivered() {
        when(template.send(any(ProducerRecord.class))).thenReturn(new CompletableFuture<SendResult<String, byte[]>>());
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> KafkaSend.confirmed(template, record, Duration.ofSeconds(5)))
                    .isInstanceOf(TransientInfrastructureException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void should_report_a_missing_confirmation_as_a_publish_failure() {
        when(template.send(any(ProducerRecord.class))).thenReturn(new CompletableFuture<SendResult<String, byte[]>>());

        assertThatThrownBy(() -> KafkaSend.confirmed(template, record, Duration.ofMillis(20)))
                .isInstanceOf(KafkaPublishException.class);
    }
}
