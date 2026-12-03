package com.b2b.orders.application.port.in;

/** What happened to an order event that was handled without failure. The caller commits the offset in all cases. */
public enum ProcessingOutcome {
    APPROVED,
    REJECTED,
    /** Same eventId already processed; a pending publication was completed, nothing else changed. */
    DUPLICATE,
    /** A higher eventVersion is already stored; this event never overwrites it. */
    STALE,
    /** Same orderId and eventVersion with another eventId: producer contract violation, goes to the DLT. */
    VERSION_CONFLICT
}
