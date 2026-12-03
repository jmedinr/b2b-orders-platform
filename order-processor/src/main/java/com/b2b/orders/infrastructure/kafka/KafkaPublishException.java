package com.b2b.orders.infrastructure.kafka;

/** The broker did not confirm a send in time or refused it; the cause decides whether it is transient. */
final class KafkaPublishException extends RuntimeException {

    KafkaPublishException(String message, Throwable cause) {
        super(message, cause);
    }
}
