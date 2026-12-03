package com.b2b.orders.application.port.out;

import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.domain.model.StoredResult;
import java.time.Instant;
import java.util.Optional;

public interface OrderRepositoryPort {

    /** Plain read used only to skip useless work; it may be stale, so it is never the guarantee. */
    Optional<StoredResult> findCurrent(String orderId);

    /**
     * Atomic conditional write of an APPROVED or REJECTED result: stores it only if no result exists, the stored one
     * has a lower eventVersion, or it is a TECHNICAL_FAILURE of this same event. Never an exists-then-save.
     */
    SaveOutcome save(ProcessedOrder processed);

    /**
     * Atomic conditional write of a TECHNICAL_FAILURE: it may replace only another failure; over an older terminal
     * result it is recorded as lastTechnicalFailure without replacing it.
     */
    FailureSaveOutcome saveTechnicalFailure(ProcessedOrder failed);

    /** Marks the publication as confirmed, only if the stored result still carries {@code resultEventId}. */
    void markPublished(String orderId, String resultEventId);

    /**
     * Results whose publication is still PENDING although they were processed before {@code processedBefore}
     * (operational gauge, never used to decide).
     */
    long countPendingPublications(Instant processedBefore);
}
