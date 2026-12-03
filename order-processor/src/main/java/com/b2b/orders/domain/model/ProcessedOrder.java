package com.b2b.orders.domain.model;

import java.time.Instant;
import java.util.Optional;

/**
 * Outcome of processing one order event. {@code client} is empty when the client does not exist or was never
 * obtained; {@code resultEventId} is empty for TECHNICAL_FAILURE, which is never published (S12).
 */
public record ProcessedOrder(
        Order order,
        Optional<Client> client,
        Decision decision,
        Instant receivedAt,
        Instant processedAt,
        Optional<String> resultEventId,
        MessageTrace trace) {

    public OrderStatus status() {
        return decision.status();
    }
}
