package com.b2b.orders.domain.model;

/** Why an order ended as TECHNICAL_FAILURE; the names are the DLT categories of the proposal (section 5). */
public enum FailureCategory {
    EXTERNAL_TRANSIENT_EXHAUSTED,
    EXTERNAL_DEFINITIVE_ERROR
}
