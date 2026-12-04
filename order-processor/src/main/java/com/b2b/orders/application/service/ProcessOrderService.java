package com.b2b.orders.application.service;

import com.b2b.orders.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.application.port.in.ProcessingOutcome;
import com.b2b.orders.application.port.out.DecisionObserver;
import com.b2b.orders.application.port.out.Enrichment;
import com.b2b.orders.application.port.out.FailureSaveOutcome;
import com.b2b.orders.application.port.out.IdGeneratorPort;
import com.b2b.orders.application.port.out.OrderEnrichmentPort;
import com.b2b.orders.application.port.out.OrderRepositoryPort;
import com.b2b.orders.application.port.out.ProcessingMetrics;
import com.b2b.orders.application.port.out.ResultPublisherPort;
import com.b2b.orders.application.port.out.SaveOutcome;
import com.b2b.orders.domain.eligibility.EligibilityPolicy;
import com.b2b.orders.application.port.out.ExternalDefinitiveException;
import com.b2b.orders.application.port.out.ExternalTransientException;
import com.b2b.orders.domain.idempotency.ReceivedEventClassifier;
import com.b2b.orders.domain.model.Decision;
import com.b2b.orders.domain.model.FailureCategory;
import com.b2b.orders.domain.model.MessageTrace;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.domain.model.Product;
import com.b2b.orders.domain.model.ProductLookup;
import com.b2b.orders.domain.model.RejectionReason;
import com.b2b.orders.domain.model.StoredResult;
import com.b2b.orders.domain.pricing.OrderPricer;
import com.b2b.orders.domain.validation.OrderDraft;
import com.b2b.orders.domain.validation.OrderValidator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * validate, classify against the stored state, enrich, decide, persist, publish. A failure of the internal APIs is
 * a TECHNICAL_FAILURE of the whole order whatever the client status: there are no partial decisions. Retries live in
 * the adapters (HTTP) and in the consumer error handler (infrastructure), not here.
 */
public class ProcessOrderService implements ProcessOrderUseCase {

    private final OrderValidator validator;
    private final ReceivedEventClassifier classifier;
    private final EligibilityPolicy eligibility;
    private final OrderPricer pricer;
    private final OrderEnrichmentPort enrichment;
    private final OrderRepositoryPort repository;
    private final ResultPublisherPort publisher;
    private final IdGeneratorPort ids;
    private final DecisionObserver observer;
    private final ProcessingMetrics metrics;
    private final Clock clock;

    public ProcessOrderService(OrderValidator validator, ReceivedEventClassifier classifier,
            EligibilityPolicy eligibility, OrderPricer pricer, OrderEnrichmentPort enrichment,
            OrderRepositoryPort repository, ResultPublisherPort publisher, IdGeneratorPort ids,
            DecisionObserver observer, ProcessingMetrics metrics, Clock clock) {
        this.validator = validator;
        this.classifier = classifier;
        this.eligibility = eligibility;
        this.pricer = pricer;
        this.enrichment = enrichment;
        this.repository = repository;
        this.publisher = publisher;
        this.ids = ids;
        this.observer = observer;
        this.metrics = metrics;
        this.clock = clock;
    }

    @Override
    public ProcessingOutcome process(OrderDraft draft, MessageTrace trace) {
        Instant receivedAt = clock.instant();
        ProcessingOutcome outcome = handle(draft, trace, receivedAt);
        metrics.processed(outcome, Duration.between(receivedAt, clock.instant()));
        return outcome;
    }

    private ProcessingOutcome handle(OrderDraft draft, MessageTrace trace, Instant receivedAt) {
        Order order = validator.validate(draft);
        Optional<StoredResult> current = repository.findCurrent(order.orderId());
        return switch (classifier.classify(order, current)) {
            case DUPLICATE -> ProcessingOutcome.DUPLICATE;
            case STALE -> ProcessingOutcome.STALE;
            case VERSION_CONFLICT -> ProcessingOutcome.VERSION_CONFLICT;
            case REPUBLISH_PENDING -> {
                publishAndConfirm(current.orElseThrow().processed());
                yield ProcessingOutcome.DUPLICATE;
            }
            case PROCESS -> processNew(order, receivedAt, trace);
        };
    }

    private ProcessingOutcome processNew(Order order, Instant receivedAt, MessageTrace trace) {
        ProcessedOrder processed = evaluate(order, receivedAt, trace);
        observer.decided(processed);
        if (processed.decision() instanceof Decision.TechnicalFailure failure) {
            return persistFailure(processed, failure);
        }
        return persistResult(processed);
    }

    private ProcessedOrder evaluate(Order order, Instant receivedAt, MessageTrace trace) {
        try {
            Enrichment enriched = enrichment.enrich(order);
            Decision decision = decide(order, enriched);
            return new ProcessedOrder(order, enriched.client(), decision, receivedAt, clock.instant(),
                    Optional.of(ids.newEventId()), trace);
        } catch (ExternalTransientException e) {
            return failed(order, receivedAt, trace, FailureCategory.EXTERNAL_TRANSIENT_EXHAUSTED,
                    e.target() + " unavailable after retries");
        } catch (ExternalDefinitiveException e) {
            return failed(order, receivedAt, trace, FailureCategory.EXTERNAL_DEFINITIVE_ERROR,
                    e.target() + " returned an unusable response");
        }
    }

    private ProcessedOrder failed(Order order, Instant receivedAt, MessageTrace trace, FailureCategory category, String summary) {
        return new ProcessedOrder(order, Optional.empty(), new Decision.TechnicalFailure(category, summary),
                receivedAt, clock.instant(), Optional.empty(), trace);
    }

    private Decision decide(Order order, Enrichment enriched) {
        Optional<RejectionReason> clientRejection = eligibility.checkClient(order, enriched.client());
        if (clientRejection.isPresent()) {
            return new Decision.Rejected(clientRejection.get());
        }
        Optional<RejectionReason> productRejection = eligibility.checkProducts(order, enriched.products());
        if (productRejection.isPresent()) {
            return new Decision.Rejected(productRejection.get());
        }
        return new Decision.Approved(
                pricer.price(order, enriched.client().orElseThrow(), foundProducts(enriched.products())));
    }

    private Map<String, Product> foundProducts(Map<String, ProductLookup> lookups) {
        Map<String, Product> found = new LinkedHashMap<>();
        lookups.forEach((id, lookup) -> {
            if (lookup instanceof ProductLookup.Found hit) {
                found.put(id, hit.product());
            }
        });
        return found;
    }

    private ProcessingOutcome persistResult(ProcessedOrder processed) {
        return switch (repository.save(processed)) {
            case SaveOutcome.Saved saved -> {
                publishAndConfirm(saved.stored());
                yield outcomeOf(saved.stored().decision());
            }
            case SaveOutcome.DuplicatePendingPublication pending -> {
                publishAndConfirm(pending.stored());
                yield ProcessingOutcome.DUPLICATE;
            }
            case SaveOutcome.DuplicatePublished published -> ProcessingOutcome.DUPLICATE;
            case SaveOutcome.Stale stale -> ProcessingOutcome.STALE;
            case SaveOutcome.VersionConflict conflict -> ProcessingOutcome.VERSION_CONFLICT;
        };
    }

    private ProcessingOutcome persistFailure(ProcessedOrder failed, Decision.TechnicalFailure failure) {
        return switch (repository.saveTechnicalFailure(failed)) {
            case FailureSaveOutcome.Saved saved -> outcomeOf(failure);
            case FailureSaveOutcome.AnnotatedExistingResult annotated -> outcomeOf(failure);
            case FailureSaveOutcome.Duplicate duplicate -> ProcessingOutcome.DUPLICATE;
            case FailureSaveOutcome.Stale stale -> ProcessingOutcome.STALE;
            case FailureSaveOutcome.VersionConflict conflict -> ProcessingOutcome.VERSION_CONFLICT;
        };
    }

    private ProcessingOutcome outcomeOf(Decision decision) {
        return switch (decision) {
            case Decision.Approved approved -> ProcessingOutcome.APPROVED;
            case Decision.Rejected rejected -> ProcessingOutcome.REJECTED;
            case Decision.TechnicalFailure failure ->
                new ProcessingOutcome.TechnicalFailure(failure.category(), failure.summary());
        };
    }

    private void publishAndConfirm(ProcessedOrder stored) {
        String resultEventId = stored.resultEventId().orElseThrow();
        publisher.publish(stored);
        repository.markPublished(stored.order().orderId(), resultEventId);
    }
}
