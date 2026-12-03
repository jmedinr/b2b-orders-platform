package com.b2b.orders.domain.model;

/** What the repository currently holds for an order: the result and whether its publication was confirmed. */
public record StoredResult(ProcessedOrder processed, PublicationState publication) {

    public String eventId() {
        return processed.order().eventId();
    }

    public long eventVersion() {
        return processed.order().eventVersion();
    }

    public OrderStatus status() {
        return processed.status();
    }
}
