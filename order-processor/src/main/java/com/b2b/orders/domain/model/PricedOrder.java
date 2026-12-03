package com.b2b.orders.domain.model;

import java.util.List;

public record PricedOrder(List<PricedLine> lines, OrderTotals totals) {

    public PricedOrder {
        lines = List.copyOf(lines);
    }
}
