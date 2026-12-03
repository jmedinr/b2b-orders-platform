package com.b2b.orders.domain.pricing;

import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.MoneyRules;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderTotals;
import com.b2b.orders.domain.model.PricedLine;
import com.b2b.orders.domain.model.PricedOrder;
import com.b2b.orders.domain.model.Product;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Totals are the sum of the already-rounded line amounts, never a re-rounding of exact sums. */
public class OrderPricer {

    private final LinePricer linePricer;

    public OrderPricer(LinePricer linePricer) {
        this.linePricer = linePricer;
    }

    /** {@code productsById} must contain every product of the order (eligibility guarantees it). */
    public PricedOrder price(Order order, Client client, Map<String, Product> productsById) {
        List<PricedLine> lines = order.items().stream()
                .map(item -> linePricer.price(item, productsById.get(item.productId()), client, order.market()))
                .toList();
        return new PricedOrder(lines, totals(lines));
    }

    private OrderTotals totals(List<PricedLine> lines) {
        return new OrderTotals(
                sum(lines, PricedLine::grossSubtotal),
                sum(lines, PricedLine::discount),
                sum(lines, PricedLine::netSubtotal),
                sum(lines, PricedLine::taxAmount),
                sum(lines, PricedLine::lineTotal));
    }

    private BigDecimal sum(List<PricedLine> lines, Function<PricedLine, BigDecimal> amount) {
        return lines.stream().map(amount).reduce(MoneyRules.ZERO, BigDecimal::add);
    }
}
