package com.b2b.orders.infrastructure.observability;

/**
 * Keys of the per-message logging context (architecture proposal, Annex B). Only log lines read them; the trace of a
 * persisted result travels explicitly as a MessageTrace.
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
