package com.b2b.orders.infrastructure.web;

import com.b2b.orders.domain.model.Decision;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import com.b2b.orders.domain.model.OrderTotals;
import com.b2b.orders.domain.model.PricedLine;
import com.b2b.orders.domain.model.StoredResult;
import java.util.List;

/** Domain to wire mapping of the stored result. Client data (name, tax regime) is never part of the answer. */
final class OrderResponseMapper {

    private OrderResponseMapper() {}

    static OrderResponse toResponse(StoredResult stored) {
        Order order = stored.processed().order();
        Decision decision = stored.processed().decision();
        return new OrderResponse(order.orderId(), order.eventId(), order.eventVersion(), stored.status().name(),
                order.market().name(), order.currency().name(), lines(order, decision), totals(decision),
                reason(decision), stored.publication().name(), stored.processed().processedAt());
    }

    private static List<OrderLineResponse> lines(Order order, Decision decision) {
        if (decision instanceof Decision.Approved approved) {
            return approved.pricing().lines().stream().map(OrderResponseMapper::pricedLine).toList();
        }
        return order.items().stream().map(OrderResponseMapper::inputLine).toList();
    }

    private static OrderLineResponse inputLine(OrderLine line) {
        return new OrderLineResponse(line.productId(), line.quantity(), line.unitPrice(), null, null, null, null, null,
                null, null, null, null);
    }

    private static OrderLineResponse pricedLine(PricedLine line) {
        return new OrderLineResponse(line.productId(), line.quantity(), line.unitPrice(), line.sku(),
                line.taxCategory().name(), line.grossSubtotal(), line.discountRate(), line.discount(),
                line.netSubtotal(), line.taxRate(), line.taxAmount(), line.lineTotal());
    }

    private static TotalsResponse totals(Decision decision) {
        if (decision instanceof Decision.Approved approved) {
            OrderTotals totals = approved.pricing().totals();
            return new TotalsResponse(totals.grossSubtotal(), totals.discount(), totals.netSubtotal(), totals.tax(),
                    totals.grandTotal());
        }
        return null;
    }

    private static ReasonResponse reason(Decision decision) {
        return switch (decision) {
            case Decision.Approved approved -> null;
            case Decision.Rejected rejected -> new ReasonResponse(rejected.reason().code().name(),
                    rejected.reason().detail(), rejected.reason().productIds());
            case Decision.TechnicalFailure failure -> new ReasonResponse(failure.category().name(), failure.summary(), null);
        };
    }
}
