package com.b2b.orders.infrastructure.kafka;

/** External shape of {@code orders.processed.v1}; {@code totals} and {@code reason} are always present, possibly null. */
record OrderProcessedMessage(
        String eventId,
        long eventVersion,
        String occurredAt,
        String sourceEventId,
        String orderId,
        String clientId,
        String status,
        String market,
        String currency,
        OrderProcessedTotals totals,
        OrderProcessedReason reason) {}
