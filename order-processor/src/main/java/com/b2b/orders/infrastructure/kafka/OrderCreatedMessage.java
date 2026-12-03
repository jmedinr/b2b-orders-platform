package com.b2b.orders.infrastructure.kafka;

import java.math.BigDecimal;
import java.util.List;

/** External shape of {@code orders.created.v1}; numbers stay decimal and every field is nullable until validated. */
record OrderCreatedMessage(
        String eventId,
        Long eventVersion,
        String orderId,
        String market,
        String currency,
        String clientId,
        String channel,
        String occurredAt,
        List<Item> items) {

    record Item(String productId, BigDecimal quantity, BigDecimal unitPrice) {}
}
