package com.b2b.orders.application.support;

import com.b2b.orders.application.port.out.Enrichment;
import com.b2b.orders.application.port.out.OrderEnrichmentPort;
import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import com.b2b.orders.domain.model.ProductLookup;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/** Configurable stand-in for the enrichment adapter that counts calls; a supplier may throw to simulate failures. */
public class StubEnrichment implements OrderEnrichmentPort {

    private Supplier<Optional<Client>> client = Optional::empty;
    private final Map<String, Supplier<ProductLookup>> products = new HashMap<>();
    private int calls;

    public StubEnrichment client(Supplier<Optional<Client>> answer) {
        this.client = answer;
        return this;
    }

    public StubEnrichment product(String id, Supplier<ProductLookup> answer) {
        products.put(id, answer);
        return this;
    }

    @Override
    public Enrichment enrich(Order order) {
        calls++;
        Optional<Client> found = client.get();
        Map<String, ProductLookup> lookups = new LinkedHashMap<>();
        for (OrderLine line : order.items()) {
            lookups.put(line.productId(), products.getOrDefault(line.productId(), ProductLookup.NotFound::new).get());
        }
        return new Enrichment(found, lookups);
    }

    public int calls() {
        return calls;
    }
}
