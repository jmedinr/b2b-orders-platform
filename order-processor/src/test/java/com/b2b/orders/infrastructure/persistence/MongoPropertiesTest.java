package com.b2b.orders.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import java.util.Map;

class MongoPropertiesTest {

    private static MongoProperties bind(Map<String, String> source) {
        return new Binder(new MapConfigurationPropertySource(source))
                .bind("order-processor.mongodb", MongoProperties.class).get();
    }

    @Test
    void should_default_to_the_documented_timeouts() {
        MongoProperties properties = bind(Map.of("order-processor.mongodb.uri", "mongodb://mongodb:27017/?replicaSet=rs0"));

        assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(properties.serverSelectionTimeout()).isEqualTo(Duration.ofSeconds(3));
        assertThat(properties.operationTimeout()).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void should_fail_fast_without_uri_or_with_invalid_names_and_durations() {
        assertThatThrownBy(() -> bind(Map.of("order-processor.mongodb.database", "orders")))
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bind(Map.of("order-processor.mongodb.uri", "mongodb://m",
                "order-processor.mongodb.collection", "a.b"))).hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bind(Map.of("order-processor.mongodb.uri", "mongodb://m",
                "order-processor.mongodb.operation-timeout", "0s"))).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_not_print_the_uri_because_it_may_carry_credentials() {
        assertThat(new MongoProperties("mongodb://user:secret@mongodb/", "orders", "orders", Duration.ofSeconds(2),
                Duration.ofSeconds(3), Duration.ofSeconds(5)).toString()).doesNotContain("secret");
    }
}
