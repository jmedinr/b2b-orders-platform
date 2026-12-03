package com.b2b.orders.application.support;

import com.b2b.orders.application.port.out.ClientDirectoryPort;
import com.b2b.orders.application.port.out.ProductCatalogPort;
import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.ProductLookup;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/** Configurable stand-ins for the clients and products APIs that count their calls. */
public class StubDirectories implements ClientDirectoryPort, ProductCatalogPort {

    private final Map<String, Supplier<Optional<Client>>> clients = new HashMap<>();
    private final Map<String, Supplier<ProductLookup>> products = new HashMap<>();
    private int clientCalls;
    private int productCalls;

    public StubDirectories client(String id, Supplier<Optional<Client>> answer) {
        clients.put(id, answer);
        return this;
    }

    public StubDirectories product(String id, Supplier<ProductLookup> answer) {
        products.put(id, answer);
        return this;
    }

    @Override
    public Optional<Client> find(String clientId) {
        clientCalls++;
        return clients.getOrDefault(clientId, Optional::empty).get();
    }

    @Override
    public ProductLookup find(String productId, Market market) {
        productCalls++;
        return products.getOrDefault(productId, ProductLookup.NotFound::new).get();
    }

    public int clientCalls() {
        return clientCalls;
    }

    public int productCalls() {
        return productCalls;
    }
}
