package com.b2b.orders.infrastructure.kafka;

/** The bytes are not an {@code orders.created.v1} message at all; the message ends in the DLT as VALIDATION_ERROR. */
final class MalformedMessageException extends RuntimeException {

    MalformedMessageException(String reason, Throwable cause) {
        super(reason, cause);
    }
}
