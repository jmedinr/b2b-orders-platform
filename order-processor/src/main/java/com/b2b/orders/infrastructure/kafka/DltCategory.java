package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.domain.model.FailureCategory;

/** Values of the {@code x-error-category} header (contracts/README.md, section orders.processing.dlt). */
enum DltCategory {
    VALIDATION_ERROR,
    VERSION_CONFLICT,
    EXTERNAL_TRANSIENT_EXHAUSTED,
    EXTERNAL_DEFINITIVE_ERROR,
    UNEXPECTED_ERROR;

    static DltCategory from(FailureCategory category) {
        return switch (category) {
            case EXTERNAL_TRANSIENT_EXHAUSTED -> EXTERNAL_TRANSIENT_EXHAUSTED;
            case EXTERNAL_DEFINITIVE_ERROR -> EXTERNAL_DEFINITIVE_ERROR;
        };
    }
}
