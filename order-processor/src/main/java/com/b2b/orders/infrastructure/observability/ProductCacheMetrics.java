package com.b2b.orders.infrastructure.observability;

import static com.b2b.orders.infrastructure.observability.MetricNames.*;

import com.b2b.orders.infrastructure.http.ProductCache;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;

/** Hit and miss counters of the product cache, read from the cache itself so any implementation reports the same way. */
public final class ProductCacheMetrics implements MeterBinder {

    private final ProductCache cache;

    public ProductCacheMetrics(ProductCache cache) {
        this.cache = cache;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        FunctionCounter.builder(PRODUCT_CACHE_REQUESTS, cache, ProductCache::hits).tag(TAG_RESULT, RESULT_HIT)
                .register(registry);
        FunctionCounter.builder(PRODUCT_CACHE_REQUESTS, cache, ProductCache::misses).tag(TAG_RESULT, RESULT_MISS)
                .register(registry);
    }
}
