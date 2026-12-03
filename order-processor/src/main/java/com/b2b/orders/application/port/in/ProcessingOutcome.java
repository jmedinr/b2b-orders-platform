package com.b2b.orders.application.port.in;

import com.b2b.orders.domain.model.FailureCategory;

/** What happened to an order event that was handled without an exception. The caller commits the offset anyway. */
public sealed interface ProcessingOutcome {

    ProcessingOutcome APPROVED = new Approved();
    ProcessingOutcome REJECTED = new Rejected();
    /** Same eventId already processed; a pending publication was completed, nothing else changed. */
    ProcessingOutcome DUPLICATE = new Duplicate();
    /** A higher eventVersion is already stored; this event never overwrites it. */
    ProcessingOutcome STALE = new Stale();
    /** Same orderId and eventVersion with another eventId: producer contract violation, goes to the DLT. */
    ProcessingOutcome VERSION_CONFLICT = new VersionConflict();

    record Approved() implements ProcessingOutcome {}

    record Rejected() implements ProcessingOutcome {}

    record Duplicate() implements ProcessingOutcome {}

    record Stale() implements ProcessingOutcome {}

    record VersionConflict() implements ProcessingOutcome {}

    /** Persisted as TECHNICAL_FAILURE; the caller sends the original message to the DLT with {@code category}. */
    record TechnicalFailure(FailureCategory category, String summary) implements ProcessingOutcome {}
}
