package com.b2b.orders.infrastructure.http;

/** Correlation headers of one order; the values come from the validated event, never from the wire. */
record CallTrace(String correlationId, String orderId) {}
