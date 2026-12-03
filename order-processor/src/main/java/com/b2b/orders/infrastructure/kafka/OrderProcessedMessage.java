package com.b2b.orders.infrastructure.kafka;

import java.math.BigDecimal;
import java.util.List;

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
        Totals totals,
        Reason reason) {

    record Totals(BigDecimal grossSubtotal, BigDecimal discount, BigDecimal netSubtotal, BigDecimal tax,
            BigDecimal grandTotal) {}

    record Reason(String code, String detail, List<String> productIds) {}
}
