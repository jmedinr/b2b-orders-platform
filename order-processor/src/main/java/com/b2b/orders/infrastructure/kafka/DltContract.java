package com.b2b.orders.infrastructure.kafka;

/** Header names and limits of {@code orders.processing.dlt} (contracts/README.md). */
final class DltContract {

    static final String HEADER_ORIGINAL_TOPIC = "x-original-topic";
    static final String HEADER_ORIGINAL_PARTITION = "x-original-partition";
    static final String HEADER_ORIGINAL_OFFSET = "x-original-offset";
    static final String HEADER_ORDER_ID = "x-order-id";
    static final String HEADER_EVENT_ID = "x-event-id";
    static final String HEADER_CATEGORY = "x-error-category";
    static final String HEADER_REASON = "x-error-reason";
    static final String HEADER_ATTEMPTS = "x-attempts";
    static final String HEADER_FAILED_AT = "x-failed-at";
    static final String HEADER_COMPONENT = "x-component";
    static final String HEADER_CORRELATION_ID = "x-correlation-id";
    static final String COMPONENT = "order-processor";
    static final int MAX_REASON_LENGTH = 512;

    private DltContract() {}
}
