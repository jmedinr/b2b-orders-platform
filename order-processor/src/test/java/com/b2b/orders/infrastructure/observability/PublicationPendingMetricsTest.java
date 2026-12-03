package com.b2b.orders.infrastructure.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.b2b.orders.application.port.out.OrderRepositoryPort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class PublicationPendingMetricsTest {

    private final OrderRepositoryPort repository = mock(OrderRepositoryPort.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private double gauge() {
        return registry.get(PublicationPendingMetrics.NAME).gauge().value();
    }

    @Test
    void should_report_the_number_of_results_persisted_but_not_published() {
        new PublicationPendingMetrics(repository).bindTo(registry);
        when(repository.countPendingPublications()).thenReturn(2L, 0L);

        assertThat(gauge()).isEqualTo(2.0);
        assertThat(gauge()).isZero();
    }

    @Test
    void should_report_not_a_number_when_the_store_cannot_be_read() {
        new PublicationPendingMetrics(repository).bindTo(registry);
        when(repository.countPendingPublications()).thenThrow(new IllegalStateException("mongodb down"));

        assertThat(gauge()).isNaN();
    }
}
