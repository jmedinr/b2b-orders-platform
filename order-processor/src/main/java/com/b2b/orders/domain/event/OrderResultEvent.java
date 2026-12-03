package com.b2b.orders.domain.event;

import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Decision;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.OrderStatus;
import com.b2b.orders.domain.model.OrderTotals;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.domain.model.RejectionReason;
import java.time.Instant;
import java.util.Optional;

/**
 * Content of {@code orders.processed.v1} (contracts/events), as data without a wire format: the Kafka adapter
 * serializes it as JSON and the MongoDB adapter stores it as the outbox payload, so both describe the same event.
 * Only APPROVED and REJECTED results are announced; a TECHNICAL_FAILURE goes to the DLT instead.
 */
public record OrderResultEvent(
        String eventId,
        long eventVersion,
        Instant occurredAt,
        String sourceEventId,
        String orderId,
        String clientId,
        OrderStatus status,
        Market market,
        Currency currency,
        Optional<OrderTotals> totals,
        Optional<RejectionReason> reason) {

    public static OrderResultEvent from(ProcessedOrder processed) {
        String eventId = processed.resultEventId()
                .orElseThrow(() -> new IllegalArgumentException("a published result needs a result eventId"));
        Optional<OrderTotals> totals = Optional.empty();
        Optional<RejectionReason> reason = Optional.empty();
        switch (processed.decision()) {
            case Decision.Approved approved -> totals = Optional.of(approved.pricing().totals());
            case Decision.Rejected rejected -> reason = Optional.of(rejected.reason());
            case Decision.TechnicalFailure failure ->
                throw new IllegalArgumentException("a TECHNICAL_FAILURE is not published");
        }
        return new OrderResultEvent(eventId, processed.order().eventVersion(), processed.processedAt(),
                processed.order().eventId(), processed.order().orderId(), processed.order().clientId(),
                processed.status(), processed.order().market(), processed.order().currency(), totals, reason);
    }
}
