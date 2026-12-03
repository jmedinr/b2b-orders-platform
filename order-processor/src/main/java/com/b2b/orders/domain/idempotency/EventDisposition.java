package com.b2b.orders.domain.idempotency;

public enum EventDisposition {
    /** New order, newer version, or the same event retried after a TECHNICAL_FAILURE: do the work. */
    PROCESS,
    /** Same event already stored and its publication unconfirmed: republish the stored result, do no work. */
    REPUBLISH_PENDING,
    /** Same event already processed and published (or a failure that was already reported). */
    DUPLICATE,
    /** A higher eventVersion is stored. */
    STALE,
    /** Same orderId and eventVersion with another eventId: producer contract violation. */
    VERSION_CONFLICT
}
