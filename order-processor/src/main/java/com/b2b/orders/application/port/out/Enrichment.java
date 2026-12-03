package com.b2b.orders.application.port.out;

import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.ProductLookup;
import java.util.Map;
import java.util.Optional;

/** Everything the decision needs from the internal APIs: the client (empty if unknown) and one answer per product. */
public record Enrichment(Optional<Client> client, Map<String, ProductLookup> products) {

    public Enrichment {
        products = Map.copyOf(products);
    }
}
