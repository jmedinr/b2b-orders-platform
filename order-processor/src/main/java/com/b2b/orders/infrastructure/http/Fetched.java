package com.b2b.orders.infrastructure.http;

import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.ProductLookup;
import java.util.Optional;

/** One answer of the parallel calls of an order. */
sealed interface Fetched {

    record OfClient(Optional<Client> client) implements Fetched {}

    record OfProduct(String productId, ProductLookup lookup) implements Fetched {}
}
