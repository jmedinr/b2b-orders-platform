package com.b2b.orders.application.port.out;

import com.b2b.orders.domain.model.ProcessedOrder;

/** Result of the atomic conditional write (architecture proposal section 6). */
public sealed interface SaveOutcome {

    record Saved(ProcessedOrder stored) implements SaveOutcome {}

    /** Same eventId stored and its result was never confirmed as published: it must be republished as is. */
    record DuplicatePendingPublication(ProcessedOrder stored) implements SaveOutcome {}

    record DuplicatePublished() implements SaveOutcome {}

    record Stale() implements SaveOutcome {}

    record VersionConflict() implements SaveOutcome {}
}
