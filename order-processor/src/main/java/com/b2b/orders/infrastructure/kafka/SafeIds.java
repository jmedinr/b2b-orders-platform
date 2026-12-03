package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.domain.validation.OrderLimits;
import java.util.Optional;

/** Identifiers from the wire reach logs, MDC and DLT headers only if they match the contract pattern (CA-10, T-17). */
final class SafeIds {

    private SafeIds() {}

    static Optional<String> of(String candidate) {
        return candidate != null && OrderLimits.IDENTIFIER.matcher(candidate).matches()
                ? Optional.of(candidate)
                : Optional.empty();
    }
}
