package com.b2b.orders.infrastructure.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/** Body of GET /orders/{orderId}; {@code totals} only for APPROVED, {@code reason} for REJECTED and TECHNICAL_FAILURE. */
@JsonInclude(JsonInclude.Include.NON_NULL)
record OrderResponse(String orderId, String eventId, long eventVersion, String status, String market,
        String currency, List<OrderLineResponse> lines, TotalsResponse totals, ReasonResponse reason,
        String publicationStatus, Instant processedAt) {}
