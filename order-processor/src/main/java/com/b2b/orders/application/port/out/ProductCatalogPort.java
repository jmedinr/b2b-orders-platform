package com.b2b.orders.application.port.out;

import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductLookup;

public interface ProductCatalogPort {

    /**
     * @throws com.b2b.orders.domain.failure.ExternalTransientException retries exhausted
     * @throws com.b2b.orders.domain.failure.ExternalDefinitiveException unusable answer
     */
    ProductLookup find(String productId, Market market);
}
