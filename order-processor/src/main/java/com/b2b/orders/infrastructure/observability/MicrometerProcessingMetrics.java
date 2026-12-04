package com.b2b.orders.infrastructure.observability;

import static com.b2b.orders.infrastructure.observability.MetricNames.*;

import com.b2b.orders.application.port.in.ProcessingOutcome;
import com.b2b.orders.application.port.out.ProcessingMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.Locale;

/** Micrometer implementation of the processing metrics: the only place that maps outcomes to metric labels. */
public final class MicrometerProcessingMetrics implements ProcessingMetrics {

    private final MeterRegistry registry;

    public MicrometerProcessingMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void processed(ProcessingOutcome outcome, Duration duration) {
        switch (outcome) {
            case ProcessingOutcome.Approved approved -> decided(STATUS_APPROVED, duration);
            case ProcessingOutcome.Rejected rejected -> decided(STATUS_REJECTED, duration);
            case ProcessingOutcome.TechnicalFailure failure -> decided(STATUS_TECHNICAL_FAILURE, duration);
            case ProcessingOutcome.Duplicate duplicate -> registry.counter(ORDERS_DUPLICATES, TAG_TYPE, TYPE_DUPLICATE).increment();
            case ProcessingOutcome.Stale stale -> registry.counter(ORDERS_DUPLICATES, TAG_TYPE, TYPE_STALE).increment();
            case ProcessingOutcome.VersionConflict conflict ->
                registry.counter(ORDERS_DUPLICATES, TAG_TYPE, TYPE_VERSION_CONFLICT).increment();
        }
    }

    @Override
    public void deadLettered(String category) {
        registry.counter(ORDERS_DLT, TAG_CATEGORY, category.toLowerCase(Locale.ROOT)).increment();
    }

    private void decided(String status, Duration duration) {
        registry.counter(ORDERS_PROCESSED, TAG_STATUS, status).increment();
        Timer.builder(PROCESSING_DURATION).tag(TAG_STATUS, status).register(registry).record(duration);
    }
}
