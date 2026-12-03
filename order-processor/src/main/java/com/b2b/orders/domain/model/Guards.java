package com.b2b.orders.domain.model;

/** Invariant checks that fail with an explicit message instead of a NullPointerException deep in a calculation. */
final class Guards {

    private Guards() {}

    static void required(Object value, String field) {
        if (value == null) {
            throw new IllegalArgumentException(field + " is required");
        }
    }
}
