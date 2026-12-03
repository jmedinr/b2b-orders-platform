package com.b2b.orders.domain.model;

public record Product(String productId, String sku, ProductStatus status, TaxCategory taxCategory) {}
