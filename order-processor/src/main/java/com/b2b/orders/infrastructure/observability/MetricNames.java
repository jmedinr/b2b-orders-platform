package com.b2b.orders.infrastructure.observability;

import java.time.Duration;

/** Names and label keys of the business metrics; labels are low-cardinality categories, never identifiers. */
public final class MetricNames {

    public static final String ORDERS_PROCESSED = "orders_processed_total";
    public static final String ORDERS_DLT = "orders_dlt_total";
    public static final String ORDERS_DUPLICATES = "orders_duplicates_total";
    public static final String PROCESSING_DURATION = "order_processing_duration";
    public static final String PUBLICATION_PENDING = "orders_publication_pending";
    public static final String PRODUCT_CACHE_REQUESTS = "orders_product_cache_requests_total";

    public static final String TAG_STATUS = "status";
    public static final String TAG_CATEGORY = "category";
    public static final String TAG_TYPE = "type";
    public static final String TAG_RESULT = "result";

    public static final String STATUS_APPROVED = "approved";
    public static final String STATUS_REJECTED = "rejected";
    public static final String STATUS_TECHNICAL_FAILURE = "technical_failure";
    public static final String TYPE_DUPLICATE = "duplicate";
    public static final String TYPE_STALE = "stale";
    public static final String TYPE_VERSION_CONFLICT = "version_conflict";

    public static final String RESULT_HIT = "hit";
    public static final String RESULT_MISS = "miss";

    public static final Duration STUCK_AFTER = Duration.ofSeconds(60);

    private MetricNames() {}
}
