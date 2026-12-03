package com.b2b.orders.application.port.out;

import com.b2b.orders.domain.model.ProcessedOrder;

public interface ResultPublisherPort {

    /** Publishes the result and returns only once the broker confirmed it; throws if it could not. */
    void publish(ProcessedOrder processed);
}
