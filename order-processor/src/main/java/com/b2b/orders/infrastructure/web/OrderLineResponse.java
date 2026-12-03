package com.b2b.orders.infrastructure.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;

/** The priced fields are present only when the order was approved. */
@JsonInclude(JsonInclude.Include.NON_NULL)
record OrderLineResponse(String productId, int quantity, BigDecimal unitPrice, String sku, String taxCategory,
        BigDecimal grossSubtotal, BigDecimal discountRate, BigDecimal discount, BigDecimal netSubtotal,
        BigDecimal taxRate, BigDecimal taxAmount, BigDecimal lineTotal) {}
