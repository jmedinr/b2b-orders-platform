package com.b2b.orders.infrastructure.persistence;

import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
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

    @ParameterizedTest
    @CsvSource({"database,a b", "database,''", "collection,x.y", "connect-timeout,0s", "server-selection-timeout,0s",
        "operation-timeout,-1s"})
    void should_reject_each_invalid_setting(String key, String value) {
        Map<String, String> source = new java.util.HashMap<>(Map.of("order-processor.mongodb.uri", "mongodb://m"));
        source.put("order-processor.mongodb." + key, value);

        assertThatThrownBy(() -> bind(source)).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_reject_missing_values_when_built_directly() {
        Duration d = Duration.ofSeconds(1);
        assertThatThrownBy(() -> new MongoProperties(null, "orders", "orders", d, d, d))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MongoProperties("mongodb://m", null, "orders", d, d, d))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MongoProperties("mongodb://m", "orders", "orders", null, d, d))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
