package com.b2b.orders.infrastructure.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.application.port.out.ExternalTransientException;
import com.b2b.orders.application.port.out.ExternalTarget;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductLookup;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class CaffeineProductCacheTest {

    private static final Duration TTL = Duration.ofSeconds(60);

    private final AtomicLong nanos = new AtomicLong();
    private final AtomicInteger loads = new AtomicInteger();
    private final CaffeineProductCache cache = new CaffeineProductCache(TTL, 100, nanos::get);

    private ProductLookup load() {
        loads.incrementAndGet();
        return new ProductLookup.NotFound();
    }

    @Test
    void should_serve_the_second_lookup_from_the_cache() {
        cache.get("PRD-1", Market.MX, this::load);
        cache.get("PRD-1", Market.MX, this::load);

        assertThat(loads).hasValue(1);
        assertThat(cache.hits()).isEqualTo(1);
        assertThat(cache.misses()).isEqualTo(1);
    }

    @Test
    void should_load_again_once_the_ttl_has_passed() {
        cache.get("PRD-1", Market.MX, this::load);
        nanos.addAndGet(TTL.minusSeconds(1).toNanos());
        cache.get("PRD-1", Market.MX, this::load);
        assertThat(loads).hasValue(1);

        nanos.addAndGet(Duration.ofSeconds(2).toNanos());
        cache.get("PRD-1", Market.MX, this::load);

        assertThat(loads).hasValue(2);
    }

    @Test
    void should_keep_markets_apart() {
        cache.get("PRD-1", Market.MX, this::load);
        cache.get("PRD-1", Market.CO, this::load);

        assertThat(loads).hasValue(2);
    }

    @Test
    void should_never_cache_a_failure() {
        assertThatThrownBy(() -> cache.get("PRD-1", Market.MX, () -> {
            loads.incrementAndGet();
            throw new ExternalTransientException(ExternalTarget.PRODUCTS_API, "down", null);
        })).isInstanceOf(ExternalTransientException.class);

        cache.get("PRD-1", Market.MX, this::load);

        assertThat(loads).hasValue(2);
    }

    @Test
    void should_cache_a_business_not_found_like_any_other_answer() {
        cache.get("PRD-1", Market.MX, () -> new ProductLookup.NotAvailableInMarket());
        ProductLookup second = cache.get("PRD-1", Market.MX, this::load);

        assertThat(second).isInstanceOf(ProductLookup.NotAvailableInMarket.class);
        assertThat(loads).hasValue(0);
    }

    @Test
    void should_bound_its_size() {
        CaffeineProductCache small = new CaffeineProductCache(TTL, 2, nanos::get);
        for (int i = 0; i < 50; i++) {
            small.get("PRD-" + i, Market.MX, this::load);
        }

        assertThat(small.size()).isLessThanOrEqualTo(2);
    }
}
