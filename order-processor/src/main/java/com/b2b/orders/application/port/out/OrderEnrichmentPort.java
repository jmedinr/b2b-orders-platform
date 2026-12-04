package com.b2b.orders.application.port.out;

import com.b2b.orders.domain.model.Order;

/**
 * Obtains the client and every product of the order. The adapter owns how: parallelism, the per-order concurrency
 * limit, retries and the shared time budget. The use case sees one result or one failure.
 */
public interface OrderEnrichmentPort {

    /**
     * @throws com.b2b.orders.application.port.out.ExternalTransientException retries or the budget were exhausted
     * @throws com.b2b.orders.application.port.out.ExternalDefinitiveException any call gave an unusable answer
     */
    Enrichment enrich(Order order);
}
