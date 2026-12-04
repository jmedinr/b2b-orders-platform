package com.b2b.orders.infrastructure.kafka;

import java.util.Optional;

/** What is known about the failed message; ids are only set when they passed the identifier pattern. */
record DeadLetterFailure(DltCategory category, String reason, int attempts, Optional<String> orderId,
            Optional<String> eventId, String correlationId) {}
