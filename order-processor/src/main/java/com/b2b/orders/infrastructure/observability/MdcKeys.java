package com.b2b.orders.infrastructure.observability;

/**
 * Keys of the per-message logging context (architecture proposal, Annex B). The consumer sets them; the adapters
 * read them to stamp the trace of a persisted result without taking them as extra parameters.
 */
public final class MdcKeys {

    public static final String ORDER_ID = "orderId";
    public static final String EVENT_ID = "eventId";
    public static final String CORRELATION_ID = "correlationId";
    public static final String TOPIC = "topic";
    public static final String PARTITION = "partition";
    public static final String OFFSET = "offset";

    private MdcKeys() {}
}
