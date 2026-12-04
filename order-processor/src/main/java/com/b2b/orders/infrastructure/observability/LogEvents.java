package com.b2b.orders.infrastructure.observability;

/** Values of the {@code event} field of the log lines: one per transition of an order (architecture proposal, Annex B). */
public final class LogEvents {

    public static final String PERSISTED = "PERSISTED";
    public static final String WRITE_RACE = "WRITE_RACE";
    public static final String VERSION_CONFLICT = "VERSION_CONFLICT";
    public static final String UNEXPECTED_ERROR = "UNEXPECTED_ERROR";
    public static final String PENDING_GAUGE_UNAVAILABLE = "PENDING_GAUGE_UNAVAILABLE";
    public static final String NULL_KEY = "NULL_KEY";
    public static final String INVALID = "INVALID";
    public static final String HTTP_UNEXPECTED_ERROR = "HTTP_UNEXPECTED_ERROR";
    public static final String HTTP_DEPENDENCY_UNAVAILABLE = "HTTP_DEPENDENCY_UNAVAILABLE";
    public static final String HTTP_REQUEST = "HTTP_REQUEST";
    public static final String EXTERNAL_RETRY = "EXTERNAL_RETRY";
    public static final String DLT_SENT = "DLT_SENT";
    public static final String STALE = "STALE";
    public static final String RECEIVED = "RECEIVED";
    public static final String PUBLISHED_MARK_SKIPPED = "PUBLISHED_MARK_SKIPPED";
    public static final String PUBLISHED = "PUBLISHED";
    public static final String EXTERNAL_CALL = "EXTERNAL_CALL";
    public static final String ENRICHED = "ENRICHED";
    public static final String DUPLICATE = "DUPLICATE";
    public static final String DECIDED = "DECIDED";

    private LogEvents() {}
}
