package com.b2b.orders.application.port.out;

import com.b2b.orders.domain.model.ProcessedOrder;

/**
 * Told once per processed order, right after the decision and before it is persisted, so the infrastructure can leave
 * the DECIDED trace in order (the application layer cannot log).
 */
public interface DecisionObserver {

    void decided(ProcessedOrder processed);
}
