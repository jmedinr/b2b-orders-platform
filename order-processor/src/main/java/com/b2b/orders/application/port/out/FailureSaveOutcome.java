package com.b2b.orders.application.port.out;

/** Result of the conditional write of a TECHNICAL_FAILURE (architecture proposal section 6, Annex A). */
public sealed interface FailureSaveOutcome {

    record Saved() implements FailureSaveOutcome {}

    /** A newer version failed over an older APPROVED/REJECTED result: kept as is, failure recorded in lastTechnicalFailure. */
    record AnnotatedExistingResult() implements FailureSaveOutcome {}

    record Duplicate() implements FailureSaveOutcome {}

    record Stale() implements FailureSaveOutcome {}

    record VersionConflict() implements FailureSaveOutcome {}
}
