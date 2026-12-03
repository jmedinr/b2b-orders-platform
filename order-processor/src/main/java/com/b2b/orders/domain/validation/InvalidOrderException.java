package com.b2b.orders.domain.validation;

import java.util.List;

/** The incoming event breaks the input contract. Definitive: never retried, never persisted as an order. */
public class InvalidOrderException extends RuntimeException {

    private final transient List<ValidationError> errors;

    public InvalidOrderException(List<ValidationError> errors) {
        super("Invalid order event: " + errors.size() + " validation error(s)");
        this.errors = List.copyOf(errors);
    }

    public List<ValidationError> errors() {
        return errors;
    }
}
