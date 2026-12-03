package com.b2b.orders.infrastructure.http;

/** products-api body; enums stay strings so an unknown value is detected explicitly (contracts/README). */
record ProductResponse(String productId, String sku, String status, String taxCategory) {}
