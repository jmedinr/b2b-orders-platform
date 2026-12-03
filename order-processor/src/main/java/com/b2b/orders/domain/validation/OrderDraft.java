package com.b2b.orders.domain.validation;

import java.util.List;

/** Order as received, before any rule is applied. Every field may be null or out of range. */
public record OrderDraft(
        String eventId,
        Long eventVersion,
        String orderId,
        String market,
        String currency,
        String clientId,
        String channel,
        List<ItemDraft> items,
        String occurredAt) {

    /** Draft of an event that carries no occurredAt (it is optional in the contract). */
    public OrderDraft(String eventId, Long eventVersion, String orderId, String market, String currency,
            String clientId, String channel, List<ItemDraft> items) {
        this(eventId, eventVersion, orderId, market, currency, clientId, channel, items, null);
    }
}
