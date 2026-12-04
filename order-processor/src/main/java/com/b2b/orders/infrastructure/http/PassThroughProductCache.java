package com.b2b.orders.infrastructure.http;

import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductLookup;
import java.util.function.Supplier;

/** Cache disabled: every lookup goes to the products API. */
public final class PassThroughProductCache implements ProductCache {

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
}
