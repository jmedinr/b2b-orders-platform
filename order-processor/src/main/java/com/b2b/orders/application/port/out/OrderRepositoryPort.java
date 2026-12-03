package com.b2b.orders.application.port.out;

import com.b2b.orders.domain.model.ProcessedOrder;

public interface OrderRepositoryPort {

    /**
     * Atomic conditional write: stores {@code processed} only if no result exists for the order or the stored one has
     * a lower eventVersion. Never an exists-then-save.
     */
    SaveOutcome save(ProcessedOrder processed);

    /** Marks the publication as confirmed, only if the stored result still carries {@code resultEventId}. */
    void markPublished(String orderId, String resultEventId);
}
