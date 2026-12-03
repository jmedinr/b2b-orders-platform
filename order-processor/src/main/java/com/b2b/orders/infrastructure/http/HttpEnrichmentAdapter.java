package com.b2b.orders.infrastructure.http;

import com.b2b.orders.application.port.out.Enrichment;
import com.b2b.orders.application.port.out.OrderEnrichmentPort;
import com.b2b.orders.application.port.out.TransientInfrastructureException;
import com.b2b.orders.application.port.out.ExternalTarget;
import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import com.b2b.orders.domain.model.ProductLookup;
import com.b2b.orders.domain.validation.OrderLimits;
import java.net.URI;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import com.b2b.orders.infrastructure.observability.EventLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Client and products in parallel on virtual threads (ADR-001), at most {@code maxConcurrentProductCalls} product
 * calls in flight per order, all under one hard deadline. The first failure cancels the calls still running and is
 * the one reported: there are no partial answers (architecture proposal section 5, "Respuesta parcial").
 */
public final class HttpEnrichmentAdapter implements OrderEnrichmentPort, AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(HttpEnrichmentAdapter.class);

    private final ExternalApiProperties settings;
    private final ApiCaller caller;
    private final ProductCache productCache;

    public HttpEnrichmentAdapter(ExternalApiProperties settings, ProductCache productCache) {
        this.settings = settings;
        this.productCache = productCache;
        this.caller = new ApiCaller(settings);
    }

    private sealed interface Fetched {
        record OfClient(Optional<Client> client) implements Fetched {}

        record OfProduct(String productId, ProductLookup lookup) implements Fetched {}
    }

    @Override
    public Enrichment enrich(Order order) {
        Deadline deadline = Deadline.after(settings.orderBudget());
        Semaphore productPermits = new Semaphore(settings.maxConcurrentProductCalls());
        ApiCaller.Trace trace = new ApiCaller.Trace(order.eventId(), order.orderId());
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            CompletionService<Fetched> completion = new ExecutorCompletionService<>(executor);
            completion.submit(withMdc(mdc, () -> new Fetched.OfClient(fetchClient(order, trace, deadline))));
            for (OrderLine line : order.items()) {
                completion.submit(withMdc(mdc, () -> new Fetched.OfProduct(
                        line.productId(), fetchProduct(order, line.productId(), trace, productPermits, deadline))));
            }
            return collect(order, completion, executor);
        }
    }

    private Enrichment collect(Order order, CompletionService<Fetched> completion, ExecutorService executor) {
        Optional<Client> client = Optional.empty();
        Map<String, ProductLookup> found = new HashMap<>();
        try {
            for (int pending = order.items().size() + 1; pending > 0; pending--) {
                switch (completion.take().get()) {
                    case Fetched.OfClient c -> client = c.client();
                    case Fetched.OfProduct p -> found.put(p.productId(), p.lookup());
                }
            }
        } catch (ExecutionException e) {
            executor.shutdownNow();
            throw e.getCause() instanceof RuntimeException failure ? failure : new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
            throw new TransientInfrastructureException("enrichment interrupted: the process is stopping");
        }
        Map<String, ProductLookup> ordered = new LinkedHashMap<>();
        order.items().forEach(line -> ordered.put(line.productId(), found.get(line.productId())));
        EventLog.info(LOG, "ENRICHED", "client and {} products resolved", ordered.size());
        return new Enrichment(client, ordered);
    }

    private Optional<Client> fetchClient(Order order, ApiCaller.Trace trace, Deadline deadline) {
        URI uri = URI.create(base(settings.clientsBaseUrl()) + "/clients/" + safeId(order.clientId()));
        return caller.call(ExternalTarget.CLIENTS_API, uri, trace, new Semaphore(1), deadline,
                CatalogMappers.client(order.clientId(), settings.retryAfterCap()));
    }

    private ProductLookup fetchProduct(Order order, String productId, ApiCaller.Trace trace, Semaphore permits,
            Deadline deadline) {
        URI uri = URI.create(base(settings.productsBaseUrl()) + "/products/" + safeId(productId) + "?market=" + order.market());
        return productCache.get(productId, order.market(), () -> caller.call(ExternalTarget.PRODUCTS_API, uri, trace,
                permits, deadline, CatalogMappers.product(productId, settings.retryAfterCap())));
    }

    /** The order was validated already; this keeps a path segment from ever being built from an unchecked value. */
    private static String safeId(String id) {
        if (id == null || !OrderLimits.IDENTIFIER.matcher(id).matches()) {
            throw new IllegalArgumentException("identifier does not match the contract pattern");
        }
        return id;
    }

    private static String base(URI url) {
        String text = url.toString();
        return text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
    }

    /** Virtual threads do not inherit the MDC: the log lines of the calls keep the order context. */
    private static <T> Callable<T> withMdc(Map<String, String> mdc, Callable<T> task) {
        return () -> {
            if (mdc != null) {
                MDC.setContextMap(mdc);
            }
            try {
                return task.call();
            } finally {
                MDC.clear();
            }
        };
    }

    @Override
    public void close() {
        caller.close();
    }
}
