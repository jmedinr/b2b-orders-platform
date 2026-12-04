package com.b2b.orders.infrastructure.kafka;

import java.util.List;

record OrderProcessedReason(String code, String detail, List<String> productIds) {}
