package com.b2b.orders.application.port.in;

import com.b2b.orders.domain.model.StoredResult;

/** Answer of the read-only order query: expected business cases are values, not exceptions. */
public sealed interface OrderQueryOutcome {

    record Found(StoredResult result) implements OrderQueryOutcome {}

    record NotFound() implements OrderQueryOutcome {}

    /** The id does not match the identifier pattern of the platform; nothing was looked up. */
    record InvalidId() implements OrderQueryOutcome {}
}
