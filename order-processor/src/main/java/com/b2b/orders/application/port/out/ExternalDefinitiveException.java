package com.b2b.orders.application.port.out;

/**
 * An internal API answered in a way retrying cannot fix (400, 401, 403, 404 without the contract body, unreadable
 * body, unknown enum value). Never retried; the order ends as TECHNICAL_FAILURE with DLT category
 * EXTERNAL_DEFINITIVE_ERROR.
 */
public class ExternalDefinitiveException extends RuntimeException {

    private final ExternalTarget target;

    public ExternalDefinitiveException(ExternalTarget target, String message, Throwable cause) {
        super(message, cause);
        this.target = target;
    }

    public ExternalTarget target() {
        return target;
    }
}
