package com.b2b.orders.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** RNF-03: the polling and producer limits are the ones the worst-case budget was computed with. */
class OrderKafkaPropertiesTest {

    private static OrderKafkaProperties bind(Map<String, String> extra) {
        java.util.HashMap<String, String> source = new java.util.HashMap<>(extra);
        source.putIfAbsent("order-processor.kafka.bootstrap-servers", "kafka:9092");
        return new Binder(new MapConfigurationPropertySource(source))
                .bind("order-processor.kafka", OrderKafkaProperties.class).get();
    }

    @Test
    void should_default_to_the_documented_limits() {
        OrderKafkaProperties properties = bind(Map.of());

        assertThat(properties.maxPollRecords()).isEqualTo(3);
        assertThat(properties.maxPollInterval()).isEqualTo(Duration.ofMillis(300_000));
        assertThat(properties.requestTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(properties.deliveryTimeout()).isEqualTo(Duration.ofSeconds(12));
        assertThat(properties.sendTimeout()).isEqualTo(Duration.ofSeconds(15));
        assertThat(properties.infraBackoffMax()).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.unexpectedAttempts()).isEqualTo(3);
        assertThat(properties.concurrency()).isEqualTo(3);
        assertThat(properties.maxMessageBytes()).isEqualTo(1_048_576);
        assertThat(properties.maxPayloadBytes()).isEqualTo(262_144);
    }

    @Test
    void should_fail_fast_on_inconsistent_values() {
        assertThatThrownBy(() -> bind(Map.of("order-processor.kafka.send-timeout", "12s")))
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bind(Map.of("order-processor.kafka.infra-backoff-max", "301s")))
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bind(Map.of("order-processor.kafka.concurrency", "0")))
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Binder(new MapConfigurationPropertySource(Map.of()))
                .bind("order-processor.kafka", OrderKafkaProperties.class).get())
                .isInstanceOf(java.util.NoSuchElementException.class);
    }
}
