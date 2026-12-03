package com.b2b.orders.application.service;

import com.b2b.orders.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.application.port.in.ProcessingOutcome;
import com.b2b.orders.application.port.out.ClientDirectoryPort;
import com.b2b.orders.application.port.out.IdGeneratorPort;
import com.b2b.orders.application.port.out.OrderRepositoryPort;
import com.b2b.orders.application.port.out.ProductCatalogPort;
import com.b2b.orders.application.port.out.ResultPublisherPort;
import com.b2b.orders.application.port.out.SaveOutcome;
import com.b2b.orders.domain.eligibility.EligibilityPolicy;
import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.Decision;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.domain.model.Product;
import com.b2b.orders.domain.model.ProductLookup;
import com.b2b.orders.domain.model.RejectionReason;
import com.b2b.orders.domain.pricing.OrderPricer;
import com.b2b.orders.domain.validation.OrderDraft;
import com.b2b.orders.domain.validation.OrderValidator;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * validate, enrich, decide, persist, publish. Any port failure aborts before persisting: there is never a partial
 * approval. Retries live in the adapters (HTTP) and in the consumer error handler (infrastructure), not here.
 */
public class ProcessOrderService implements ProcessOrderUseCase {

    private final OrderValidator validator;
    private final EligibilityPolicy eligibility;
    private final OrderPricer pricer;
    private final ClientDirectoryPort clients;
    private final ProductCatalogPort products;
    private final OrderRepositoryPort repository;
    private final ResultPublisherPort publisher;
    private final IdGeneratorPort ids;
    private final Clock clock;

    public ProcessOrderService(OrderValidator validator, EligibilityPolicy eligibility, OrderPricer pricer,
            ClientDirectoryPort clients, ProductCatalogPort products, OrderRepositoryPort repository,
            ResultPublisherPort publisher, IdGeneratorPort ids, Clock clock) {
        this.validator = validator;
        this.eligibility = eligibility;
        this.pricer = pricer;
        this.clients = clients;
        this.products = products;
        this.repository = repository;
        this.publisher = publisher;
        this.ids = ids;
        this.clock = clock;
    }

    @Override
    public ProcessingOutcome process(OrderDraft draft) {
        Instant receivedAt = clock.instant();
        Order order = validator.validate(draft);
        Optional<Client> client = clients.find(order.clientId());
        Decision decision = decide(order, client);
        ProcessedOrder processed =
                new ProcessedOrder(order, client, decision, receivedAt, clock.instant(), ids.newEventId());
        return complete(repository.save(processed));
    }

    private Decision decide(Order order, Optional<Client> client) {
        Optional<RejectionReason> clientRejection = eligibility.checkClient(order, client);
        if (clientRejection.isPresent()) {
            return new Decision.Rejected(clientRejection.get());
        }
        Map<String, ProductLookup> lookups = fetchProducts(order);
        Optional<RejectionReason> productRejection = eligibility.checkProducts(order, lookups);
        if (productRejection.isPresent()) {
            return new Decision.Rejected(productRejection.get());
        }
        return new Decision.Approved(pricer.price(order, client.orElseThrow(), activeProducts(lookups)));
    }

    private Map<String, ProductLookup> fetchProducts(Order order) {
        Map<String, ProductLookup> lookups = new LinkedHashMap<>();
        for (OrderLine line : order.items()) {
            lookups.put(line.productId(), products.find(line.productId(), order.market()));
        }
        return lookups;
    }

    private Map<String, Product> activeProducts(Map<String, ProductLookup> lookups) {
        Map<String, Product> found = new LinkedHashMap<>();
        lookups.forEach((id, lookup) -> found.put(id, ((ProductLookup.Found) lookup).product()));
        return found;
    }

    private ProcessingOutcome complete(SaveOutcome saved) {
        return switch (saved) {
            case SaveOutcome.Saved s -> {
                publishAndConfirm(s.stored());
                yield ProcessingOutcome.valueOf(s.stored().status().name());
            }
            case SaveOutcome.DuplicatePendingPublication d -> {
                publishAndConfirm(d.stored());
                yield ProcessingOutcome.DUPLICATE;
            }
            case SaveOutcome.DuplicatePublished d -> ProcessingOutcome.DUPLICATE;
            case SaveOutcome.Stale s -> ProcessingOutcome.STALE;
            case SaveOutcome.VersionConflict v -> ProcessingOutcome.VERSION_CONFLICT;
        };
    }

    private void publishAndConfirm(ProcessedOrder stored) {
        publisher.publish(stored);
        repository.markPublished(stored.order().orderId(), stored.resultEventId());
    }
}
