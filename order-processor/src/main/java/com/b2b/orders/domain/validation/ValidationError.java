package com.b2b.orders.domain.validation;

/** {@code field} is a path such as {@code items[2].quantity}; the rejected value is never echoed (log injection). */
public record ValidationError(ValidationErrorCode code, String field) {}
