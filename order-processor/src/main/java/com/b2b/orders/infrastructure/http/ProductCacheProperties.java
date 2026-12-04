package com.b2b.orders.infrastructure.http;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** TTL {@code 0s} disables the cache. A product is never stale for longer than one TTL (implementation notes). */
@ConfigurationProperties(prefix = "order-processor.cache.products")
public record ProductCacheProperties(
        @DefaultValue("60s") Duration ttl,
        @DefaultValue("10000") long maxSize) {

    public ProductCacheProperties {
        if (ttl == null || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be zero (disabled) or a positive duration");
        }
        if (maxSize < 1) {
            throw new IllegalArgumentException("max-size must be at least 1");
        }
    }

    public boolean enabled() {
        return !ttl.isZero();
    }
}
