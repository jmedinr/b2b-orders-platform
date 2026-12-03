package com.b2b.orders.infrastructure.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class ProductCachePropertiesTest {

    @Test
    void should_treat_a_zero_ttl_as_disabled() {
        assertThat(new ProductCacheProperties(Duration.ZERO, 10).enabled()).isFalse();
        assertThat(new ProductCacheProperties(Duration.ofSeconds(60), 10).enabled()).isTrue();
    }

    @Test
    void should_reject_a_negative_ttl_and_an_empty_cache() {
        assertThatThrownBy(() -> new ProductCacheProperties(Duration.ofSeconds(-1), 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProductCacheProperties(Duration.ofSeconds(1), 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_reject_a_missing_ttl() {
        assertThatThrownBy(() -> new ProductCacheProperties(null, 10)).isInstanceOf(IllegalArgumentException.class);
    }
}
