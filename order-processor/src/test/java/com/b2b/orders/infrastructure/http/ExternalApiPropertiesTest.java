package com.b2b.orders.infrastructure.http;

import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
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

    @ParameterizedTest
    @CsvSource({"connect-timeout,0s", "backoff-base,0s", "retry-after-cap,-1s", "order-budget,0s", "max-attempts,0",
        "backoff-multiplier,6", "max-concurrent-product-calls,0", "max-concurrent-product-calls,65",
        "max-response-bytes,100"})
    void should_reject_each_invalid_setting(String key, String value) {
        assertThatThrownBy(() -> bind(Map.of(
                "order-processor.http.clients-base-url", "http://c",
                "order-processor.http.products-base-url", "http://p",
                "order-processor.http." + key, value))).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_reject_a_url_without_host() {
        assertThatThrownBy(() -> bind(Map.of(
                "order-processor.http.clients-base-url", "http:///x",
                "order-processor.http.products-base-url", "http://p"))).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_reject_missing_or_non_http_base_urls() {
        Duration d = Duration.ofSeconds(1);
        for (URI bad : new URI[] {null, URI.create("ftp://c"), URI.create("/relative")}) {
            assertThatThrownBy(() -> new ExternalApiProperties(bad, URI.create("http://p"), d, d, 3, d, 3, d, d, 8, 4096))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ExternalApiProperties(URI.create("http://c"), bad, d, d, 3, d, 3, d, d, 8, 4096))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new ExternalApiProperties(URI.create("http://c"), URI.create("http://p"), null, d, 3, d,
                3, d, d, 8, 4096)).isInstanceOf(IllegalArgumentException.class);
    }
}
