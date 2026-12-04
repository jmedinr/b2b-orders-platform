package com.b2b.orders.application.port.out;

/**
 * An internal API failed in a way that may heal (429, 500, 502, 503, 504, timeout, connection refused, per-order
 * budget exhausted). Adapters retry within their own budget; if it is thrown out of a port, retries are exhausted
 * and the order ends as TECHNICAL_FAILURE with DLT category EXTERNAL_TRANSIENT_EXHAUSTED.
 */
public class ExternalTransientException extends RuntimeException {

    private final ExternalTarget target;

    public ExternalTransientException(ExternalTarget target, String message, Throwable cause) {
        super(message, cause);
        this.target = target;
    }

    public ExternalTarget target() {
        return target;
    }
}
