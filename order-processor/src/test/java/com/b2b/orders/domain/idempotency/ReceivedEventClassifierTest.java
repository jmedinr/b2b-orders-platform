package com.b2b.orders.domain.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Decision;
import com.b2b.orders.domain.model.FailureCategory;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.MessageTrace;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.domain.model.PublicationState;
import com.b2b.orders.domain.model.RejectionReason;
import com.b2b.orders.domain.model.ReasonCode;
import com.b2b.orders.domain.model.StoredResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ReceivedEventClassifierTest {

    private final ReceivedEventClassifier classifier = new ReceivedEventClassifier();

    private static Order order(String eventId, long version) {
        return new Order(eventId, version, "O1", Market.MX, Currency.MXN, "C1", null,
                List.of(new OrderLine("P", 1, BigDecimal.ONE)));
    }

    private static Optional<StoredResult> stored(String eventId, long version, boolean failed, PublicationState state) {
        Decision decision = failed
                ? new Decision.TechnicalFailure(FailureCategory.EXTERNAL_TRANSIENT_EXHAUSTED, "x")
                : new Decision.Rejected(new RejectionReason(ReasonCode.CLIENT_NOT_FOUND, "d", List.of()));
        ProcessedOrder processed = new ProcessedOrder(order(eventId, version), Optional.empty(), decision, Instant.EPOCH,
                Instant.EPOCH, failed ? Optional.empty() : Optional.of("OUT"), new MessageTrace("c", "t", 0, 0));
        return Optional.of(new StoredResult(processed, state));
    }

    @Test
    void should_process_an_order_never_seen() {
        assertThat(classifier.classify(order("E1", 1), Optional.empty())).isEqualTo(EventDisposition.PROCESS);
    }

    @Test
    void should_process_a_higher_version() {
        assertThat(classifier.classify(order("E2", 2), stored("E1", 1, false, PublicationState.PUBLISHED)))
                .isEqualTo(EventDisposition.PROCESS);
    }

    @Test
    void should_discard_a_lower_version_as_stale() {
        assertThat(classifier.classify(order("E1", 1), stored("E2", 2, false, PublicationState.PUBLISHED)))
                .isEqualTo(EventDisposition.STALE);
    }

    @Test
    void should_flag_a_version_conflict_for_another_event_with_the_same_version() {
        assertThat(classifier.classify(order("OTHER", 1), stored("E1", 1, false, PublicationState.PENDING)))
                .isEqualTo(EventDisposition.VERSION_CONFLICT);
        assertThat(classifier.classify(order("OTHER", 1), stored("E1", 1, true, PublicationState.NOT_REQUIRED)))
                .isEqualTo(EventDisposition.VERSION_CONFLICT);
    }

    @Test
    void should_republish_the_same_event_when_its_publication_is_pending() {
        assertThat(classifier.classify(order("E1", 1), stored("E1", 1, false, PublicationState.PENDING)))
                .isEqualTo(EventDisposition.REPUBLISH_PENDING);
    }

    @Test
    void should_ignore_the_same_event_once_published() {
        assertThat(classifier.classify(order("E1", 1), stored("E1", 1, false, PublicationState.PUBLISHED)))
                .isEqualTo(EventDisposition.DUPLICATE);
    }

    @Test
    void should_reprocess_the_same_event_after_a_technical_failure() {
        assertThat(classifier.classify(order("E1", 1), stored("E1", 1, true, PublicationState.NOT_REQUIRED)))
                .isEqualTo(EventDisposition.PROCESS);
    }

    @Test
    void should_process_a_higher_version_over_a_technical_failure() {
        assertThat(classifier.classify(order("E2", 2), stored("E1", 1, true, PublicationState.NOT_REQUIRED)))
                .isEqualTo(EventDisposition.PROCESS);
    }
}
