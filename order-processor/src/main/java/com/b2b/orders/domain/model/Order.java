package com.b2b.orders.domain.model;

import java.util.List;

/** A validated order. {@code channel} is optional and may be null. */
public record Order(
        String eventId,
        long eventVersion,
        String orderId,
        Market market,
        Currency currency,
        String clientId,
        String channel,
        List<OrderLine> items) {

    public Order {
        items = List.copyOf(items);
    }
}
