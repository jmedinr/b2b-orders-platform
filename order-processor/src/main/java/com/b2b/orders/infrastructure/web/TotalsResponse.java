package com.b2b.orders.infrastructure.web;

import java.math.BigDecimal;

record TotalsResponse(BigDecimal grossSubtotal, BigDecimal discount, BigDecimal netSubtotal, BigDecimal tax,
        BigDecimal grandTotal) {}
