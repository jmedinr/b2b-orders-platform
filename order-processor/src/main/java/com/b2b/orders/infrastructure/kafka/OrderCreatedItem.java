package com.b2b.orders.infrastructure.kafka;

import java.math.BigDecimal;

record OrderCreatedItem(String productId, BigDecimal quantity, BigDecimal unitPrice) {}
