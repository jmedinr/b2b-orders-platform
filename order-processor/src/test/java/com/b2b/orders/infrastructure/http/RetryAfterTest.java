package com.b2b.orders.infrastructure.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RetryAfterTest {

    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");
    private static final Duration CAP = Duration.ofSeconds(2);

    @Test
    void should_honour_seconds_below_the_cap() {
        assertThat(RetryAfter.parse("1", NOW, CAP)).contains(Duration.ofSeconds(1));
    }

    @Test
    void should_cap_a_longer_wait() {
        assertThat(RetryAfter.parse("10", NOW, CAP)).contains(CAP);
    }

    @Test
    void should_read_an_http_date_and_cap_it() {
        assertThat(RetryAfter.parse("Thu, 03 Dec 2026 10:00:01 GMT", NOW, CAP)).contains(Duration.ofSeconds(1));
        assertThat(RetryAfter.parse("Thu, 03 Dec 2026 10:05:00 GMT", NOW, CAP)).contains(CAP);
    }

    @Test
    void should_treat_a_past_date_as_no_wait() {
        assertThat(RetryAfter.parse("Thu, 03 Dec 2026 09:00:00 GMT", NOW, CAP)).contains(Duration.ZERO);
    }

    @Test
    void should_ignore_garbage_negative_and_absent_values() {
        assertThat(RetryAfter.parse("soon", NOW, CAP)).isEmpty();
        assertThat(RetryAfter.parse("-5", NOW, CAP)).isEmpty();
        assertThat(RetryAfter.parse("99999999999999999999", NOW, CAP)).isEmpty();
        assertThat(RetryAfter.parse(null, NOW, CAP)).isEmpty();
    }
}
