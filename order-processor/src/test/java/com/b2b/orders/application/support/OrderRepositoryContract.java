package com.b2b.orders.application.support;

import static com.b2b.orders.infrastructure.persistence.ResultFixtures.PROCESSED_AT;
import static com.b2b.orders.infrastructure.persistence.ResultFixtures.approved;
import static com.b2b.orders.infrastructure.persistence.ResultFixtures.failure;
import static com.b2b.orders.infrastructure.persistence.ResultFixtures.rejected;
import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.port.out.FailureSaveOutcome;
import com.b2b.orders.application.port.out.OrderRepositoryPort;
import com.b2b.orders.application.port.out.SaveOutcome;
import com.b2b.orders.domain.model.OrderStatus;
import com.b2b.orders.domain.model.PublicationState;
import com.b2b.orders.domain.model.StoredResult;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The behaviour every OrderRepositoryPort must have (architecture proposal section 6). It runs against the in-memory
 * fake and against MongoDB, so the fake used by the use case tests cannot drift from the real store.
 */
public abstract class OrderRepositoryContract {

    protected abstract OrderRepositoryPort port();

    private static String id() {
        return "ORD-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private StoredResult stored(String orderId) {
        return port().findCurrent(orderId).orElseThrow();
    }

    @Test
    void should_store_a_new_result_with_its_publication_pending() {
        String orderId = id();

        assertThat(port().save(approved(orderId, "evt-1", 1))).isInstanceOf(SaveOutcome.Saved.class);

        assertThat(stored(orderId).processed().status()).isEqualTo(OrderStatus.APPROVED);
        assertThat(stored(orderId).publication()).isEqualTo(PublicationState.PENDING);
        assertThat(port().findCurrent("ORD-unknown")).isEmpty();
    }

    @Test
    void should_recognise_a_duplicate_and_complete_its_publication_once() {
        String orderId = id();
        port().save(approved(orderId, "evt-1", 1));

        assertThat(port().save(approved(orderId, "evt-1", 1))).isInstanceOf(SaveOutcome.DuplicatePendingPublication.class);
        port().markPublished(orderId, "out-evt-1");
        assertThat(port().save(approved(orderId, "evt-1", 1))).isInstanceOf(SaveOutcome.DuplicatePublished.class);
    }

    @Test
    void should_discard_an_older_version_and_replace_with_a_newer_one() {
        String orderId = id();
        port().save(approved(orderId, "evt-1", 1));

        assertThat(port().save(rejected(orderId, "evt-2", 2))).isInstanceOf(SaveOutcome.Saved.class);
        assertThat(port().save(approved(orderId, "evt-0", 1))).isInstanceOf(SaveOutcome.Stale.class);

        assertThat(stored(orderId).processed().order().eventId()).isEqualTo("evt-2");
        assertThat(stored(orderId).processed().status()).isEqualTo(OrderStatus.REJECTED);
    }

    @Test
    void should_flag_two_different_events_with_the_same_version() {
        String orderId = id();
        port().save(approved(orderId, "evt-1", 1));

        assertThat(port().save(approved(orderId, "evt-other", 1))).isInstanceOf(SaveOutcome.VersionConflict.class);
        assertThat(stored(orderId).processed().order().eventId()).isEqualTo("evt-1");
    }

    @Test
    void should_mark_published_only_the_publication_it_was_asked_about() {
        String orderId = id();
        port().save(approved(orderId, "evt-1", 1));
        port().save(rejected(orderId, "evt-2", 2));

        port().markPublished(orderId, "out-evt-1");
        assertThat(stored(orderId).publication()).isEqualTo(PublicationState.PENDING);

        port().markPublished(orderId, "out-evt-2");
        assertThat(stored(orderId).publication()).isEqualTo(PublicationState.PUBLISHED);
    }

    @Test
    void should_let_the_same_event_replace_its_own_technical_failure() {
        String orderId = id();
        assertThat(port().saveTechnicalFailure(failure(orderId, "evt-1", 1))).isInstanceOf(FailureSaveOutcome.Saved.class);
        assertThat(stored(orderId).publication()).isEqualTo(PublicationState.NOT_REQUIRED);
        assertThat(port().saveTechnicalFailure(failure(orderId, "evt-1", 1))).isInstanceOf(FailureSaveOutcome.Saved.class);

        assertThat(port().save(approved(orderId, "evt-1", 1))).isInstanceOf(SaveOutcome.Saved.class);

        assertThat(stored(orderId).processed().status()).isEqualTo(OrderStatus.APPROVED);
        assertThat(port().saveTechnicalFailure(failure(orderId, "evt-1", 1))).isInstanceOf(FailureSaveOutcome.Duplicate.class);
    }

    @Test
    void should_keep_the_result_when_a_newer_version_fails_over_it() {
        String orderId = id();
        port().save(approved(orderId, "evt-1", 1));
        port().markPublished(orderId, "out-evt-1");

        assertThat(port().saveTechnicalFailure(failure(orderId, "evt-2", 2)))
                .isInstanceOf(FailureSaveOutcome.AnnotatedExistingResult.class);

        assertThat(stored(orderId).processed().status()).isEqualTo(OrderStatus.APPROVED);
        assertThat(stored(orderId).processed().order().eventVersion()).isEqualTo(1L);
        assertThat(stored(orderId).publication()).isEqualTo(PublicationState.PUBLISHED);
        assertThat(port().save(approved(orderId, "evt-2", 2))).isInstanceOf(SaveOutcome.Saved.class);
    }

    @Test
    void should_classify_a_failure_that_is_stale_or_conflicting() {
        String orderId = id();
        port().save(approved(orderId, "evt-2", 2));

        assertThat(port().saveTechnicalFailure(failure(orderId, "evt-1", 1))).isInstanceOf(FailureSaveOutcome.Stale.class);
        assertThat(port().saveTechnicalFailure(failure(orderId, "evt-other", 2)))
                .isInstanceOf(FailureSaveOutcome.VersionConflict.class);
    }

    @Test
    void should_replace_an_older_failure_with_a_newer_one() {
        String orderId = id();
        port().saveTechnicalFailure(failure(orderId, "evt-1", 1));

        assertThat(port().saveTechnicalFailure(failure(orderId, "evt-2", 2))).isInstanceOf(FailureSaveOutcome.Saved.class);
        assertThat(stored(orderId).processed().order().eventId()).isEqualTo("evt-2");
    }

    @Test
    void should_count_only_publications_pending_since_before_the_threshold() {
        port().save(approved(id(), "evt-1", 1));
        String published = id();
        port().save(approved(published, "evt-2", 1));
        port().markPublished(published, "out-evt-2");

        assertThat(port().countPendingPublications(PROCESSED_AT.plusSeconds(1))).isEqualTo(1);
        assertThat(port().countPendingPublications(PROCESSED_AT)).isZero();
    }
}
