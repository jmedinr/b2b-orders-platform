package com.b2b.orders.infrastructure.observability;

import static com.b2b.orders.infrastructure.observability.MetricNames.*;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.util.function.LongSupplier;

/** Hit and miss counters of a cache, read from suppliers so any cache implementation reports the same way. */
public final class ProductCacheMetrics implements MeterBinder {

    private final LongSupplier hits;
    private final LongSupplier misses;

    public ProductCacheMetrics(LongSupplier hits, LongSupplier misses) {
        this.hits = hits;
        this.misses = misses;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        FunctionCounter.builder(PRODUCT_CACHE_REQUESTS, hits, LongSupplier::getAsLong).tag(TAG_RESULT, RESULT_HIT)
                .register(registry);
        FunctionCounter.builder(PRODUCT_CACHE_REQUESTS, misses, LongSupplier::getAsLong).tag(TAG_RESULT, RESULT_MISS)
                .register(registry);
    }
}
