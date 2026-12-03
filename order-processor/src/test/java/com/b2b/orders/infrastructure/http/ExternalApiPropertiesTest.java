package com.b2b.orders.infrastructure.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import java.util.Map;

class ExternalApiPropertiesTest {

    private static ExternalApiProperties bind(Map<String, String> source) {
        return new Binder(new MapConfigurationPropertySource(source))
                .bind("order-processor.http", ExternalApiProperties.class).get();
    }

    @Test
    void should_default_to_the_documented_timeouts_retries_and_limits() {
        ExternalApiProperties settings = bind(Map.of(
                "order-processor.http.clients-base-url", "http://clients-api:8082",
                "order-processor.http.products-base-url", "http://products-api:8081"));

        assertThat(settings.connectTimeout()).isEqualTo(Duration.ofMillis(500));
        assertThat(settings.readTimeout()).isEqualTo(Duration.ofMillis(1500));
        assertThat(settings.maxAttempts()).isEqualTo(3);
        assertThat(settings.backoffBase()).isEqualTo(Duration.ofMillis(200));
        assertThat(settings.backoffMultiplier()).isEqualTo(3);
        assertThat(settings.retryAfterCap()).isEqualTo(Duration.ofSeconds(2));
        assertThat(settings.orderBudget()).isEqualTo(Duration.ofSeconds(10));
        assertThat(settings.maxConcurrentProductCalls()).isEqualTo(8);
        assertThat(settings.maxResponseBytes()).isEqualTo(64 * 1024);
    }

    @Test
    void should_fail_fast_without_base_urls_or_with_a_non_http_scheme() {
        assertThatThrownBy(() -> bind(Map.of("order-processor.http.clients-base-url", "http://clients-api:8082")))
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExternalApiProperties(URI.create("file:///etc"), URI.create("http://p"),
                Duration.ofMillis(1), Duration.ofMillis(1), 3, Duration.ofMillis(1), 3, Duration.ofSeconds(2),
                Duration.ofSeconds(10), 8, 4096)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_reject_non_positive_durations_and_out_of_range_numbers() {
        assertThatThrownBy(() -> bind(Map.of(
                "order-processor.http.clients-base-url", "http://c",
                "order-processor.http.products-base-url", "http://p",
                "order-processor.http.read-timeout", "0s"))).hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bind(Map.of(
                "order-processor.http.clients-base-url", "http://c",
                "order-processor.http.products-base-url", "http://p",
                "order-processor.http.max-attempts", "50"))).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }
}
