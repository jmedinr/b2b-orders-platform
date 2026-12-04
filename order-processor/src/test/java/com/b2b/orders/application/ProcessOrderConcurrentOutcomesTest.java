package com.b2b.orders.application;

import static com.b2b.orders.infrastructure.persistence.ResultFixtures.approved;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.b2b.orders.application.port.in.ProcessingOutcome;
import com.b2b.orders.application.port.out.ExternalDefinitiveException;
import com.b2b.orders.application.port.out.ExternalTarget;
import com.b2b.orders.application.port.out.ExternalTransientException;
import com.b2b.orders.application.port.out.FailureSaveOutcome;
import com.b2b.orders.application.port.out.OrderRepositoryPort;
import com.b2b.orders.application.port.out.SaveOutcome;
import com.b2b.orders.application.service.ProcessOrderService;
import com.b2b.orders.application.support.RecordingMetrics;
import com.b2b.orders.application.support.RecordingResultPublisher;
import com.b2b.orders.application.support.StubEnrichment;
import com.b2b.orders.domain.eligibility.EligibilityPolicy;
import com.b2b.orders.domain.idempotency.ReceivedEventClassifier;
import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.ClientStatus;
import com.b2b.orders.domain.model.FailureCategory;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.MessageTrace;
import com.b2b.orders.domain.model.Product;
import com.b2b.orders.domain.model.ProductLookup;
import com.b2b.orders.domain.model.ProductStatus;
import com.b2b.orders.domain.model.Segment;
import com.b2b.orders.domain.model.TaxCategory;
import com.b2b.orders.domain.model.TaxRegime;
import com.b2b.orders.domain.pricing.DiscountPolicy;
import com.b2b.orders.domain.pricing.LinePricer;
import com.b2b.orders.domain.pricing.OrderPricer;
import com.b2b.orders.domain.pricing.TaxPolicy;
import com.b2b.orders.domain.validation.ItemDraft;
import com.b2b.orders.domain.validation.OrderDraft;
import com.b2b.orders.domain.validation.OrderValidator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** What the use case answers when the conditional write reports that another worker got there first. */
class ProcessOrderConcurrentOutcomesTest {

    private static final MessageTrace TRACE = new MessageTrace("corr", "orders.created.v1", 0, 1L);

    private final OrderRepositoryPort repository = mock(OrderRepositoryPort.class);
    private final StubEnrichment directories = new StubEnrichment()
            .client(() -> Optional.of(new Client("CLI-99821", ClientStatus.ACTIVE, Segment.WHOLESALE,
                    TaxRegime.GENERAL, Market.MX)))
            .product("PRD-001", () -> new ProductLookup.Found(
                    new Product("PRD-001", "SKU", ProductStatus.ACTIVE, TaxCategory.STANDARD)));
    private final RecordingResultPublisher publisher = new RecordingResultPublisher();
    private final ProcessOrderService service = new ProcessOrderService(new OrderValidator(),
            new ReceivedEventClassifier(), new EligibilityPolicy(),
            new OrderPricer(new LinePricer(new TaxPolicy(), new DiscountPolicy())), directories, repository,
            publisher, () -> "OUT-1", processed -> { }, new RecordingMetrics(),
            Clock.fixed(Instant.parse("2026-09-18T15:42:10Z"), ZoneOffset.UTC));

    private static OrderDraft draft() {
        return new OrderDraft("E1", 1L, "ORD-1", "MX", "MXN", "CLI-99821", "C1",
                List.of(new ItemDraft("PRD-001", new BigDecimal("2"), new BigDecimal("10.00"))));
    }

    private ProcessingOutcome process() {
        when(repository.findCurrent(any())).thenReturn(Optional.empty());
        return service.process(draft(), TRACE);
    }

    private void enrichmentFails(RuntimeException failure) {
        directories.client(() -> {
            throw failure;
        });
    }

    @Test
    void should_complete_the_publication_of_a_duplicate_that_was_never_confirmed() {
        when(repository.save(any())).thenReturn(new SaveOutcome.DuplicatePendingPublication(approved("ORD-1", "E1", 1)));

        assertThat(process()).isEqualTo(ProcessingOutcome.DUPLICATE);
        assertThat(publisher.published()).hasSize(1);
    }

    @Test
    void should_not_publish_again_a_duplicate_that_was_already_confirmed() {
        when(repository.save(any())).thenReturn(new SaveOutcome.DuplicatePublished());

        assertThat(process()).isEqualTo(ProcessingOutcome.DUPLICATE);
        assertThat(publisher.published()).isEmpty();
    }

    @Test
    void should_report_stale_and_version_conflict_when_the_write_loses_to_another_event() {
        when(repository.save(any())).thenReturn(new SaveOutcome.Stale());
        assertThat(process()).isEqualTo(ProcessingOutcome.STALE);

        when(repository.save(any())).thenReturn(new SaveOutcome.VersionConflict());
        assertThat(process()).isEqualTo(ProcessingOutcome.VERSION_CONFLICT);
    }

    @Test
    void should_answer_a_technical_failure_when_it_is_saved_or_annotated_on_an_older_result() {
        enrichmentFails(new ExternalTransientException(ExternalTarget.CLIENTS_API, "down", null));
        when(repository.saveTechnicalFailure(any())).thenReturn(new FailureSaveOutcome.Saved());
        assertThat(process()).isInstanceOf(ProcessingOutcome.TechnicalFailure.class);

        when(repository.saveTechnicalFailure(any())).thenReturn(new FailureSaveOutcome.AnnotatedExistingResult());
        ProcessingOutcome annotated = process();

        assertThat(((ProcessingOutcome.TechnicalFailure) annotated).category())
                .isEqualTo(FailureCategory.EXTERNAL_TRANSIENT_EXHAUSTED);
    }

    @Test
    void should_classify_a_definitive_api_error_as_its_own_failure_category() {
        enrichmentFails(new ExternalDefinitiveException(ExternalTarget.PRODUCTS_API, "bad", null));
        when(repository.saveTechnicalFailure(any())).thenReturn(new FailureSaveOutcome.Saved());

        assertThat(((ProcessingOutcome.TechnicalFailure) process()).category())
                .isEqualTo(FailureCategory.EXTERNAL_DEFINITIVE_ERROR);
    }

    @Test
    void should_report_duplicate_stale_and_conflict_when_a_failure_loses_the_race() {
        enrichmentFails(new ExternalTransientException(ExternalTarget.CLIENTS_API, "down", null));
        when(repository.saveTechnicalFailure(any())).thenReturn(new FailureSaveOutcome.Duplicate());
        assertThat(process()).isEqualTo(ProcessingOutcome.DUPLICATE);

        when(repository.saveTechnicalFailure(any())).thenReturn(new FailureSaveOutcome.Stale());
        assertThat(process()).isEqualTo(ProcessingOutcome.STALE);

        when(repository.saveTechnicalFailure(any())).thenReturn(new FailureSaveOutcome.VersionConflict());
        assertThat(process()).isEqualTo(ProcessingOutcome.VERSION_CONFLICT);
    }
}
