package com.b2b.orders.infrastructure.observability;

import com.b2b.orders.application.port.out.OrderRepositoryPort;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Mandatory gauge of Annex B: results persisted more than {@link #STUCK_AFTER} ago whose publication is still PENDING
 * ("alguno supera 60 s"). A PENDING younger than that is normal operation, so the alert rule is a plain {@code > 0}.
 * It is read from MongoDB at each scrape (the source of truth; a counter in memory would be lost on restart). If the
 * store cannot be read it reports NaN instead of a misleading 0, and a separate alert treats that as "no data". The
 * warning is logged only when the gauge becomes unavailable, not at every scrape.
 */
public final class PublicationPendingMetrics implements MeterBinder {

    public static final String NAME = "orders_publication_pending";
    public static final Duration STUCK_AFTER = Duration.ofSeconds(60);
    private static final Logger LOG = LoggerFactory.getLogger(PublicationPendingMetrics.class);

    private final OrderRepositoryPort repository;
    private final Clock clock;
    private final AtomicBoolean unavailable = new AtomicBoolean();

    public PublicationPendingMetrics(OrderRepositoryPort repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder(NAME, this, PublicationPendingMetrics::read)
                .description("Results persisted over 60 s ago whose publication is not confirmed yet")
                .register(registry);
    }

    private double read() {
        try {
            double count = repository.countPendingPublications(clock.instant().minus(STUCK_AFTER));
            unavailable.set(false);
            return count;
        } catch (RuntimeException e) {
            if (unavailable.compareAndSet(false, true)) {
                EventLog.warn(LOG, "PENDING_GAUGE_UNAVAILABLE", "pending publications could not be counted error={}",
                        e.getClass().getSimpleName());
            }
            return Double.NaN;
        }
    }
}
