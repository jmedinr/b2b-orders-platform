package com.b2b.orders.infrastructure.kafka;

/** Fixed names and limits of the Kafka adapter; what operations tune lives in OrderKafkaProperties. */
public final class KafkaConstants {

    public static final String CONTAINER_FACTORY = "orderCreatedContainerFactory";

    static final double BACKOFF_MULTIPLIER = 2.0;
    static final int MAX_CAUSE_DEPTH = 10;
    static final int DELIVERY_ATTEMPT_HEADER_BYTES = Integer.BYTES;
    static final int FIRST_ATTEMPT = 1;
    static final int MAX_JSON_NESTING = 20;
    static final int MAX_JSON_NUMBER_LENGTH = 30;
    static final int MAX_JSON_STRING_LENGTH = 1_000;

    private KafkaConstants() {}
}
