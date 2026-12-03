package com.b2b.orders.infrastructure.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.b2b.orders.application.port.out.OrderRepositoryPort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class PublicationPendingMetricsTest {

    private static final Instant NOW = Instant.parse("2026-09-18T15:42:10Z");

    private final OrderRepositoryPort repository = mock(OrderRepositoryPort.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private double gauge() {
        new PublicationPendingMetrics(repository, Clock.fixed(NOW, ZoneOffset.UTC)).bindTo(registry);
        return registry.get(MetricNames.PUBLICATION_PENDING).gauge().value();
    }

    @Test
    void should_count_only_results_pending_for_more_than_sixty_seconds() {
        when(repository.countPendingPublications(NOW.minusSeconds(60))).thenReturn(2L);

        assertThat(gauge()).isEqualTo(2.0);
    }

    @Test
    void should_report_not_a_number_when_the_store_cannot_be_read() {
        when(repository.countPendingPublications(NOW.minusSeconds(60))).thenThrow(new IllegalStateException("down"));

        assertThat(gauge()).isNaN();
    }
}
