package com.b2b.orders.infrastructure.kafka;

import java.math.BigDecimal;

record OrderProcessedTotals(BigDecimal grossSubtotal, BigDecimal discount, BigDecimal netSubtotal, BigDecimal tax,
        BigDecimal grandTotal) {}
