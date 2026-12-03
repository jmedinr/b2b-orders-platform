package com.b2b.orders.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** A validated order. {@code channel} is optional and may be null. */
public record Order(
        String eventId,
        long eventVersion,
        String orderId,
        Market market,
        Currency currency,
        String clientId,
        String channel,
        List<OrderLine> items,
        Optional<Instant> occurredAt) {

    public Order {
        items = List.copyOf(items);
        occurredAt = occurredAt == null ? Optional.empty() : occurredAt;
    }

    /** Order of an event without occurredAt (optional in the contract). */
    public Order(String eventId, long eventVersion, String orderId, Market market, Currency currency,
            String clientId, String channel, List<OrderLine> items) {
        this(eventId, eventVersion, orderId, market, currency, clientId, channel, items, Optional.empty());
    }
}
