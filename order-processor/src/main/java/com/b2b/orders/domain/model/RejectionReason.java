package com.b2b.orders.domain.model;

import java.util.List;

/** {@code productIds} is empty for client reasons. */
public record RejectionReason(ReasonCode code, String detail, List<String> productIds) {

    public RejectionReason {
        productIds = List.copyOf(productIds);
    }
}
