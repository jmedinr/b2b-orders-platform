package com.b2b.orders.infrastructure.http;

import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductLookup;
import java.util.function.Supplier;

/**
 * Where product answers are remembered between orders. The HTTP adapter only knows this contract, so the in-process
 * Caffeine implementation can be replaced (a shared cache, for instance) by registering another bean.
 * An implementation keeps successful answers only: a failing loader must leave nothing behind.
 */
public interface ProductCache {

    ProductLookup get(String productId, Market market, Supplier<ProductLookup> loader);

    long hits();

    long misses();

    /** Cache disabled: every lookup goes to the products API. */
    ProductCache PASS_THROUGH = new ProductCache() {
        @Override
        public ProductLookup get(String productId, Market market, Supplier<ProductLookup> loader) {
            return loader.get();
        }

        @Override
        public long hits() {
            return 0;
        }

        @Override
        public long misses() {
            return 0;
        }
    };
}
