package com.b2b.orders.domain.model;

import java.math.BigDecimal;

public record OrderTotals(
        BigDecimal grossSubtotal, BigDecimal discount, BigDecimal netSubtotal, BigDecimal tax, BigDecimal grandTotal) {}
