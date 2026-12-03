package com.b2b.orders.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.application.port.in.ProcessingOutcome;
import com.b2b.orders.application.service.ProcessOrderService;
import com.b2b.orders.application.support.InMemoryOrderRepository;
import com.b2b.orders.application.support.RecordingMetrics;
import com.b2b.orders.application.support.RecordingResultPublisher;
import com.b2b.orders.application.support.StubEnrichment;
import com.b2b.orders.domain.eligibility.EligibilityPolicy;
import com.b2b.orders.domain.idempotency.ReceivedEventClassifier;
import com.b2b.orders.application.port.out.ExternalDefinitiveException;
import com.b2b.orders.application.port.out.ExternalTarget;
import com.b2b.orders.application.port.out.ExternalTransientException;
import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.ClientStatus;
import com.b2b.orders.domain.model.Decision;
import com.b2b.orders.domain.model.FailureCategory;
import com.b2b.orders.domain.model.MessageTrace;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.OrderStatus;
import com.b2b.orders.domain.model.OrderTotals;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.domain.model.Product;
import com.b2b.orders.domain.model.ProductLookup;
import com.b2b.orders.domain.model.ProductStatus;
import com.b2b.orders.domain.model.PublicationState;
import com.b2b.orders.domain.model.ReasonCode;
import com.b2b.orders.domain.model.Segment;
import com.b2b.orders.domain.model.TaxCategory;
import com.b2b.orders.domain.model.TaxRegime;
import com.b2b.orders.domain.pricing.DiscountPolicy;
import com.b2b.orders.domain.pricing.LinePricer;
import com.b2b.orders.domain.pricing.OrderPricer;
import com.b2b.orders.domain.pricing.TaxPolicy;
import com.b2b.orders.domain.validation.InvalidOrderException;
import com.b2b.orders.domain.validation.ItemDraft;
import com.b2b.orders.domain.validation.OrderDraft;
import com.b2b.orders.domain.validation.OrderValidator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ProcessOrderServiceTest {

    private static final String ORDER_ID = "ORD-MX-000147";

    private final StubEnrichment directories = new StubEnrichment();
    private final InMemoryOrderRepository repository = new InMemoryOrderRepository();
    private final RecordingResultPublisher publisher = new RecordingResultPublisher();
    private final AtomicInteger outputIds = new AtomicInteger();
    private record Observation(OrderStatus status, boolean persisted, int published) {}

    private final List<Observation> observations = new ArrayList<>();
    private final RecordingMetrics metrics = new RecordingMetrics();
    private final ProcessOrderService service = new ProcessOrderService(new OrderValidator(), new ReceivedEventClassifier(), new EligibilityPolicy(),
            new OrderPricer(new LinePricer(new TaxPolicy(), new DiscountPolicy())), directories,
            repository, publisher, () -> "OUT-" + outputIds.incrementAndGet(),
            decided -> observations.add(new Observation(decided.status(), repository.find(ORDER_ID).isPresent(),
                    publisher.published().size())),
            metrics, Clock.fixed(Instant.parse("2026-09-18T15:42:10Z"), ZoneOffset.UTC));

    private static OrderDraft draft(String eventId, long version) {
        return new OrderDraft(eventId, version, ORDER_ID, "MX", "MXN", "CLI-99821", "C1",
                List.of(new ItemDraft("PRD-001", new BigDecimal("24"), new BigDecimal("35.5")),
                        new ItemDraft("PRD-008", new BigDecimal("12"), new BigDecimal("82.0"))));
    }

    private static Client client(ClientStatus status) {
        return new Client("CLI-99821", status, Segment.WHOLESALE, TaxRegime.GENERAL, Market.MX);
    }

    private static ProductLookup product(String id, ProductStatus status) {
        return new ProductLookup.Found(new Product(id, "SKU-" + id, status, TaxCategory.STANDARD));
    }

    private void seedActiveCatalog() {
        directories.client(() -> Optional.of(client(ClientStatus.ACTIVE)))
                .product("PRD-001", () -> product("PRD-001", ProductStatus.ACTIVE))
                .product("PRD-008", () -> product("PRD-008", ProductStatus.ACTIVE));
    }

    @Test
    void should_approve_persist_and_publish_an_eligible_order() {
        seedActiveCatalog();

        ProcessingOutcome outcome = process(draft("E1", 1));

        assertThat(outcome).isEqualTo(ProcessingOutcome.APPROVED);
        ProcessedOrder stored = repository.find(ORDER_ID).orElseThrow();
        assertThat(((Decision.Approved) stored.decision()).pricing().totals()).isEqualTo(new OrderTotals(
                new BigDecimal("1836.00"), new BigDecimal("25.56"), new BigDecimal("1810.44"),
                new BigDecimal("289.67"), new BigDecimal("2100.11")));
        assertThat(stored.receivedAt()).isEqualTo(Instant.parse("2026-09-18T15:42:10Z"));
        assertThat(publisher.published()).containsExactly(stored);
        assertThat(repository.publication(ORDER_ID)).isEqualTo(PublicationState.PUBLISHED);
    }

    @Test
    void should_report_every_handled_outcome_to_the_metrics_but_not_the_rejected_input() {
        seedActiveCatalog();

        process(draft("E1", 1));
        process(draft("E1", 1));
        process(draft("E2", 2));
        process(draft("E0", 1));
        assertThatThrownBy(() -> process(draft("E1", -5))).isInstanceOf(InvalidOrderException.class);

        assertThat(metrics.outcomes()).containsExactly(ProcessingOutcome.APPROVED, ProcessingOutcome.DUPLICATE,
                ProcessingOutcome.APPROVED, ProcessingOutcome.STALE);
    }

    @Test
    void should_produce_one_business_effect_and_no_extra_api_calls_when_the_same_event_is_replayed() {
        seedActiveCatalog();

        for (int replay = 0; replay < 10; replay++) {
            process(draft("E1", 1));
        }

        assertThat(directories.calls()).isEqualTo(1);
        assertThat(publisher.published()).hasSize(1);
        assertThat(repository.size()).isEqualTo(1);
        assertThat(metrics.outcomes()).hasSize(10).containsOnlyOnce(ProcessingOutcome.APPROVED);
    }

    @Test
    void should_store_the_trace_of_the_message_that_was_handled() {
        seedActiveCatalog();

        process(draft("E1", 1));

        assertThat(repository.find(ORDER_ID).orElseThrow().trace())
                .isEqualTo(new MessageTrace("corr-1", "orders.created.v1", 0, 1L));
    }

    @Test
    void should_report_the_decision_before_persisting_and_publishing_it() {
        seedActiveCatalog();

        process(draft("E1", 1));

        assertThat(observations).containsExactly(new Observation(OrderStatus.APPROVED, false, 0));
    }

    @Test
    void should_report_a_technical_failure_before_persisting_it() {
        directories.client(() -> { throw new ExternalTransientException(ExternalTarget.CLIENTS_API, "down", null); });

        process(draft("E1", 1));

        assertThat(observations).containsExactly(new Observation(OrderStatus.TECHNICAL_FAILURE, false, 0));
    }

    @Test
    void should_reject_when_the_client_is_blocked() {
        directories.client(() -> Optional.of(client(ClientStatus.BLOCKED)));

        ProcessingOutcome outcome = process(draft("E1", 1));

        assertThat(outcome).isEqualTo(ProcessingOutcome.REJECTED);
        Decision.Rejected rejected = (Decision.Rejected) repository.find(ORDER_ID).orElseThrow().decision();
        assertThat(rejected.reason().code()).isEqualTo(ReasonCode.CLIENT_BLOCKED);
        assertThat(publisher.published()).hasSize(1);
    }

    @Test
    void should_reject_with_the_failing_product_ids_when_a_product_is_discontinued() {
        seedActiveCatalog();
        directories.product("PRD-008", () -> product("PRD-008", ProductStatus.DISCONTINUED));

        ProcessingOutcome outcome = process(draft("E1", 1));

        assertThat(outcome).isEqualTo(ProcessingOutcome.REJECTED);
        Decision.Rejected rejected = (Decision.Rejected) repository.find(ORDER_ID).orElseThrow().decision();
        assertThat(rejected.reason().code()).isEqualTo(ReasonCode.PRODUCT_DISCONTINUED);
        assertThat(rejected.reason().productIds()).containsExactly("PRD-008");
    }

    @Test
    void should_reject_when_the_client_does_not_exist() {
        assertThat(process(draft("E1", 1))).isEqualTo(ProcessingOutcome.REJECTED);
        assertThat(repository.find(ORDER_ID).orElseThrow().client()).isEmpty();
    }

    @Test
    void should_not_call_any_port_when_the_event_is_invalid() {
        OrderDraft invalid = new OrderDraft("E1", 1L, ORDER_ID, "XX", "MXN", "CLI-99821", null, List.of());

        assertThatThrownBy(() -> process(invalid)).isInstanceOf(InvalidOrderException.class);

        assertThat(directories.calls()).isZero();
        assertThat(repository.size()).isZero();
        assertThat(publisher.published()).isEmpty();
    }

    @Test
    void should_persist_a_technical_failure_and_publish_nothing_when_the_apis_keep_failing_transiently() {
        directories.client(() -> {
            throw new ExternalTransientException(ExternalTarget.CLIENTS_API, "503", null);
        });

        ProcessingOutcome outcome = process(draft("E1", 1));

        assertThat(outcome).isInstanceOfSatisfying(ProcessingOutcome.TechnicalFailure.class,
                f -> assertThat(f.category()).isEqualTo(FailureCategory.EXTERNAL_TRANSIENT_EXHAUSTED));
        ProcessedOrder stored = repository.find(ORDER_ID).orElseThrow();
        assertThat(stored.status()).isEqualTo(OrderStatus.TECHNICAL_FAILURE);
        assertThat(stored.resultEventId()).isEmpty();
        assertThat(repository.publication(ORDER_ID)).isEqualTo(PublicationState.NOT_REQUIRED);
        assertThat(publisher.published()).isEmpty();
    }

    @Test
    void should_never_decide_partially_when_one_product_fails_definitively_even_for_a_blocked_client() {
        directories.client(() -> Optional.of(client(ClientStatus.BLOCKED)))
                .product("PRD-001", () -> product("PRD-001", ProductStatus.ACTIVE))
                .product("PRD-008", () -> {
                    throw new ExternalDefinitiveException(ExternalTarget.PRODUCTS_API, "unreadable body", null);
                });

        ProcessingOutcome outcome = process(draft("E1", 1));

        assertThat(outcome).isInstanceOfSatisfying(ProcessingOutcome.TechnicalFailure.class,
                f -> assertThat(f.category()).isEqualTo(FailureCategory.EXTERNAL_DEFINITIVE_ERROR));
        assertThat(repository.find(ORDER_ID).orElseThrow().status()).isEqualTo(OrderStatus.TECHNICAL_FAILURE);
        assertThat(publisher.published()).isEmpty();
    }

    @Test
    void should_reprocess_the_same_event_after_a_technical_failure() {
        directories.client(() -> {
            throw new ExternalTransientException(ExternalTarget.CLIENTS_API, "503", null);
        });
        process(draft("E1", 1));
        seedActiveCatalog();

        assertThat(process(draft("E1", 1))).isEqualTo(ProcessingOutcome.APPROVED);

        assertThat(repository.find(ORDER_ID).orElseThrow().status()).isEqualTo(OrderStatus.APPROVED);
        assertThat(publisher.published()).hasSize(1);
    }

    @Test
    void should_keep_a_published_result_and_record_the_failure_when_a_newer_version_fails() {
        seedActiveCatalog();
        process(draft("E1", 1));
        directories.client(() -> {
            throw new ExternalTransientException(ExternalTarget.CLIENTS_API, "503", null);
        });

        ProcessingOutcome outcome = process(draft("E2", 2));

        assertThat(outcome).isInstanceOf(ProcessingOutcome.TechnicalFailure.class);
        ProcessedOrder stored = repository.find(ORDER_ID).orElseThrow();
        assertThat(stored.status()).isEqualTo(OrderStatus.APPROVED);
        assertThat(stored.order().eventVersion()).isEqualTo(1);
        assertThat(repository.lastTechnicalFailure(ORDER_ID)).isPresent();
        assertThat(publisher.published()).hasSize(1);
    }

    @Test
    void should_not_call_the_apis_nor_publish_again_when_the_same_event_is_redelivered_after_publication() {
        seedActiveCatalog();
        process(draft("E1", 1));

        assertThat(process(draft("E1", 1))).isEqualTo(ProcessingOutcome.DUPLICATE);

        assertThat(directories.calls()).isEqualTo(1);
        assertThat(publisher.published()).hasSize(1);
    }

    @Test
    void should_republish_the_stored_result_without_any_enrichment_call_when_the_apis_are_down() {
        seedActiveCatalog();
        publisher.failNextPublications(true);
        assertThatThrownBy(() -> process(draft("E1", 1))).isInstanceOf(IllegalStateException.class);
        publisher.failNextPublications(false);
        directories.client(() -> {
            throw new ExternalTransientException(ExternalTarget.CLIENTS_API, "503", null);
        });

        assertThat(process(draft("E1", 1))).isEqualTo(ProcessingOutcome.DUPLICATE);

        assertThat(directories.calls()).isEqualTo(1);
        assertThat(publisher.published()).hasSize(1);
        assertThat(publisher.published().get(0).resultEventId()).contains("OUT-1");
        assertThat(repository.publication(ORDER_ID)).isEqualTo(PublicationState.PUBLISHED);
    }

    @Test
    void should_leave_the_result_pending_and_not_confirm_when_the_publisher_fails() {
        seedActiveCatalog();
        publisher.failNextPublications(true);

        assertThatThrownBy(() -> process(draft("E1", 1))).isInstanceOf(IllegalStateException.class);

        assertThat(repository.markPublishedCalls()).isZero();
        assertThat(repository.publication(ORDER_ID)).isEqualTo(PublicationState.PENDING);
    }

    @Test
    void should_discard_a_lower_version_without_calling_the_apis() {
        seedActiveCatalog();
        process(draft("E2", 2));

        assertThat(process(draft("E1", 1))).isEqualTo(ProcessingOutcome.STALE);

        assertThat(directories.calls()).isEqualTo(1);
        assertThat(repository.find(ORDER_ID).orElseThrow().order().eventVersion()).isEqualTo(2);
        assertThat(publisher.published()).hasSize(1);
    }

    @Test
    void should_flag_a_version_conflict_without_calling_the_apis() {
        seedActiveCatalog();
        process(draft("E1", 1));

        assertThat(process(draft("OTHER", 1))).isEqualTo(ProcessingOutcome.VERSION_CONFLICT);

        assertThat(directories.calls()).isEqualTo(1);
        assertThat(repository.find(ORDER_ID).orElseThrow().order().eventId()).isEqualTo("E1");
        assertThat(publisher.published()).hasSize(1);
    }

    @Test
    void should_replace_the_result_and_publish_again_when_a_higher_version_arrives() {
        seedActiveCatalog();
        process(draft("E1", 1));

        assertThat(process(draft("E2", 2))).isEqualTo(ProcessingOutcome.APPROVED);

        assertThat(repository.find(ORDER_ID).orElseThrow().order().eventVersion()).isEqualTo(2);
        assertThat(publisher.published()).extracting(ProcessedOrder::status)
                .containsExactly(OrderStatus.APPROVED, OrderStatus.APPROVED);
    }

    private ProcessingOutcome process(OrderDraft draft) {
        return service.process(draft, new MessageTrace("corr-1", "orders.created.v1", 0, 1L));
    }
}
