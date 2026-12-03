package com.b2b.orders.infrastructure.observability;

import com.b2b.orders.application.port.out.OrderRepositoryPort;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Mandatory gauge of Annex B: results persisted whose publication is still PENDING. It is read from MongoDB at each
 * scrape (the source of truth; a counter in memory would be lost on restart). If the store cannot be read it reports
 * NaN instead of a misleading 0, and the alert rule treats that as "no data", not as "healthy".
 */
public final class PublicationPendingMetrics implements MeterBinder {

    public static final String NAME = "orders_publication_pending";
    private static final Logger LOG = LoggerFactory.getLogger(PublicationPendingMetrics.class);

    private final OrderRepositoryPort repository;

    public PublicationPendingMetrics(OrderRepositoryPort repository) {
        this.repository = repository;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder(NAME, this, PublicationPendingMetrics::read)
                .description("Results persisted whose publication is not confirmed yet")
                .register(registry);
    }

    private double read() {
        try {
            return repository.countPendingPublications();
        } catch (RuntimeException e) {
            EventLog.warn(LOG, "PENDING_GAUGE_UNAVAILABLE", "pending publications could not be counted error={}",
                    e.getClass().getSimpleName());
            return Double.NaN;
        }
    }
}
