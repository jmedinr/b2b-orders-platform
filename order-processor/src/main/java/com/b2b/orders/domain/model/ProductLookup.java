package com.b2b.orders.domain.model;

/** Business answer of the product catalog: a product, or a definitive reason why there is none. */
public sealed interface ProductLookup {

    record Found(Product product) implements ProductLookup {}

    record NotFound() implements ProductLookup {}

    record NotAvailableInMarket() implements ProductLookup {}
}
