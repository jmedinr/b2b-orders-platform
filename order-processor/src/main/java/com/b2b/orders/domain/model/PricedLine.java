package com.b2b.orders.domain.model;

import java.math.BigDecimal;

public record PricedLine(
        String productId,
        String sku,
        ProductStatus productStatus,
        TaxCategory taxCategory,
        int quantity,
        BigDecimal unitPrice,
        BigDecimal grossSubtotal,
        BigDecimal discountRate,
        BigDecimal discount,
        BigDecimal netSubtotal,
        BigDecimal taxRate,
        BigDecimal taxAmount,
        BigDecimal lineTotal) {}
