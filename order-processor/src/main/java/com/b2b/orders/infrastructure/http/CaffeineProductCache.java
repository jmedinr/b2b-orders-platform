package com.b2b.orders.infrastructure.http;

import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductLookup;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Time-bounded and size-bounded memory of product answers, keyed by product and market. The loader runs outside any
 * cache lock (a blocking call inside a map computation would pin a virtual thread's carrier), so two orders asking for
 * the same cold product may both call the API once; that is cheaper than serialising them. A product changed in the
 * catalog is seen as the old one for at most one TTL.
 */
public final class CaffeineProductCache implements ProductCache {

    private record Key(String productId, Market market) {}

    private final Cache<Key, ProductLookup> cache;
    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();

    public CaffeineProductCache(Duration ttl, long maxSize, LongSupplier nanoClock) {
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(ttl)
                .maximumSize(maxSize)
                .ticker(nanoClock::getAsLong)
                .build();
    }

    @Override
    public ProductLookup get(String productId, Market market, Supplier<ProductLookup> loader) {
        Key key = new Key(productId, market);
        ProductLookup cached = cache.getIfPresent(key);
        if (cached != null) {
            hits.increment();
            return cached;
        }
        misses.increment();
        ProductLookup loaded = loader.get();
        cache.put(key, loaded);
        return loaded;
    }

    @Override
    public long hits() {
        return hits.sum();
    }

    @Override
    public long misses() {
        return misses.sum();
    }

    long size() {
        cache.cleanUp();
        return cache.estimatedSize();
    }
}
