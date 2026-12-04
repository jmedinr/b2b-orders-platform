package com.b2b.orders.application.port.out;

/**
 * An adapter could not finish because of contention or an outage that heals by itself (for example, a conditional
 * write that kept losing races). The message is re-delivered and handled again; it never goes to the DLT.
 */
public class TransientInfrastructureException extends RuntimeException {

    public TransientInfrastructureException(String message) {
        super(message);
    }

    public TransientInfrastructureException(String message, Throwable cause) {
        super(message, cause);
    }
}
