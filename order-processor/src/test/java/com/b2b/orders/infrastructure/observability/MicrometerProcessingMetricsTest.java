package com.b2b.orders.infrastructure.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.port.in.ProcessingOutcome;
import com.b2b.orders.domain.model.FailureCategory;
import com.b2b.orders.infrastructure.http.ProductCache;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class MicrometerProcessingMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerProcessingMetrics metrics = new MicrometerProcessingMetrics(registry);

    private double count(String name, String tag, String value) {
        return registry.get(name).tag(tag, value).counter().count();
    }

    @Test
    void should_count_decisions_by_status_and_time_them() {
        metrics.processed(ProcessingOutcome.APPROVED, Duration.ofMillis(40));
        metrics.processed(ProcessingOutcome.APPROVED, Duration.ofMillis(60));
        metrics.processed(ProcessingOutcome.REJECTED, Duration.ofMillis(5));
        metrics.processed(new ProcessingOutcome.TechnicalFailure(FailureCategory.EXTERNAL_TRANSIENT_EXHAUSTED, "x"),
                Duration.ofSeconds(1));

        assertThat(count("orders_processed_total", "status", "approved")).isEqualTo(2);
        assertThat(count("orders_processed_total", "status", "rejected")).isEqualTo(1);
        assertThat(count("orders_processed_total", "status", "technical_failure")).isEqualTo(1);
        assertThat(registry.get("order_processing_duration").tag("status", "approved").timer().count()).isEqualTo(2);
    }

    @Test
    void should_count_duplicates_stale_and_version_conflicts_without_timing_them() {
        metrics.processed(ProcessingOutcome.DUPLICATE, Duration.ZERO);
        metrics.processed(ProcessingOutcome.STALE, Duration.ZERO);
        metrics.processed(ProcessingOutcome.VERSION_CONFLICT, Duration.ZERO);

        assertThat(count("orders_duplicates_total", "type", "duplicate")).isEqualTo(1);
        assertThat(count("orders_duplicates_total", "type", "stale")).isEqualTo(1);
        assertThat(count("orders_duplicates_total", "type", "version_conflict")).isEqualTo(1);
        assertThat(registry.find("order_processing_duration").timer()).isNull();
    }

    @Test
    void should_count_dead_letters_by_lower_case_category() {
        metrics.deadLettered("VALIDATION_ERROR");
        metrics.deadLettered("VALIDATION_ERROR");

        assertThat(count("orders_dlt_total", "category", "validation_error")).isEqualTo(2);
    }

    @Test
    void should_report_cache_hits_and_misses_read_from_the_cache() {
        ProductCache cache = new ProductCache() {
            @Override
            public com.b2b.orders.domain.model.ProductLookup get(String id, com.b2b.orders.domain.model.Market m,
                    java.util.function.Supplier<com.b2b.orders.domain.model.ProductLookup> loader) {
                return loader.get();
            }

            @Override
            public long hits() {
                return 7;
            }

            @Override
            public long misses() {
                return 3;
            }
        };

        new ProductCacheMetrics(cache).bindTo(registry);

        assertThat(registry.get("orders_product_cache_requests_total").tag("result", "hit").functionCounter().count())
                .isEqualTo(7);
        assertThat(registry.get("orders_product_cache_requests_total").tag("result", "miss").functionCounter().count())
                .isEqualTo(3);
        assertThat(registry.getMeters()).allSatisfy(m -> assertThat(tagKeys(m)).doesNotContain("orderId"));
    }

    private static java.util.List<String> tagKeys(Meter meter) {
        return meter.getId().getTags().stream().map(t -> t.getKey()).toList();
    }
}
