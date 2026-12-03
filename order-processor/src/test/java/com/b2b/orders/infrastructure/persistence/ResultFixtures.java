package com.b2b.orders.infrastructure.persistence;

import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.ClientStatus;
import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Decision;
import com.b2b.orders.domain.model.FailureCategory;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.MessageTrace;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import com.b2b.orders.domain.model.OrderTotals;
import com.b2b.orders.domain.model.PricedLine;
import com.b2b.orders.domain.model.PricedOrder;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.domain.model.ProductStatus;
import com.b2b.orders.domain.model.ReasonCode;
import com.b2b.orders.domain.model.RejectionReason;
import com.b2b.orders.domain.model.Segment;
import com.b2b.orders.domain.model.TaxCategory;
import com.b2b.orders.domain.model.TaxRegime;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Results with the figures of the challenge's output example (1836.00 / 25.56 / 1810.44 / 289.67 / 2100.11 are not reused). */
public final class ResultFixtures {

    public static final Instant OCCURRED_AT = Instant.parse("2026-09-18T15:42:10Z");
    public static final Instant RECEIVED_AT = Instant.parse("2026-09-18T15:42:10.512Z");
    public static final Instant PROCESSED_AT = Instant.parse("2026-09-18T15:42:10.947Z");
    static final MessageTrace TRACE = new MessageTrace("evt-1", "orders.created.v1", 1, 4521L);
    private static final Client CLIENT = new Client("CLI-99821", ClientStatus.ACTIVE, Segment.WHOLESALE,
            TaxRegime.GENERAL, Market.MX);

    private ResultFixtures() {}

    private static Order order(String orderId, String eventId, long version) {
        return new Order(eventId, version, orderId, Market.MX, Currency.MXN, "CLI-99821", "C1",
                List.of(new OrderLine("PRD-001", 24, new BigDecimal("35.50"))), Optional.of(OCCURRED_AT));
    }

    public static ProcessedOrder approved(String orderId, String eventId, long version) {
        PricedLine line = new PricedLine("PRD-001", "BEB-600-PET", ProductStatus.ACTIVE, TaxCategory.STANDARD, 24,
                new BigDecimal("35.50"), new BigDecimal("852.00"), new BigDecimal("0.03"), new BigDecimal("25.56"),
                new BigDecimal("826.44"), new BigDecimal("0.16"), new BigDecimal("132.23"), new BigDecimal("958.67"));
        OrderTotals totals = new OrderTotals(new BigDecimal("852.00"), new BigDecimal("25.56"),
                new BigDecimal("826.44"), new BigDecimal("132.23"), new BigDecimal("958.67"));
        return new ProcessedOrder(order(orderId, eventId, version), Optional.of(CLIENT),
                new Decision.Approved(new PricedOrder(List.of(line), totals)), RECEIVED_AT, PROCESSED_AT,
                Optional.of("out-" + eventId), TRACE);
    }

    public static ProcessedOrder rejected(String orderId, String eventId, long version) {
        return new ProcessedOrder(order(orderId, eventId, version), Optional.of(CLIENT),
                new Decision.Rejected(new RejectionReason(ReasonCode.CLIENT_BLOCKED, "Client is blocked", List.of())),
                RECEIVED_AT, PROCESSED_AT, Optional.of("out-" + eventId), TRACE);
    }

    public static ProcessedOrder failure(String orderId, String eventId, long version) {
        return new ProcessedOrder(order(orderId, eventId, version), Optional.empty(),
                new Decision.TechnicalFailure(FailureCategory.EXTERNAL_TRANSIENT_EXHAUSTED, "PRODUCTS_API unavailable"),
                RECEIVED_AT, PROCESSED_AT, Optional.empty(), TRACE);
    }
}
