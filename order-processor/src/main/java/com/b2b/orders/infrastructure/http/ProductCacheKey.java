package com.b2b.orders.infrastructure.http;

import com.b2b.orders.domain.model.Market;

record ProductCacheKey(String productId, Market market) {}
