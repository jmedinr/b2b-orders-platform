package com.b2b.orders.infrastructure.persistence;

import com.b2b.orders.domain.model.MessageTrace;
import com.b2b.orders.domain.model.OrderStatus;
import java.util.List;

/** Field names and fixed values of the {@code orders} document (architecture proposal, Annex A). */
final class OrderFields {

    static final int SCHEMA_VERSION_VALUE = 1;
    static final int MAX_WRITE_ROUNDS = 3;
    static final long PENDING_COUNT_TIMEOUT_MS = 2_000;
    static final String TECHNICAL_FAILURE_STATUS = OrderStatus.TECHNICAL_FAILURE.name();
    static final List<String> TERMINAL_STATUSES = List.of(OrderStatus.APPROVED.name(), OrderStatus.REJECTED.name());

    static final String ID = "_id";
    static final String SCHEMA_VERSION = "schemaVersion";
    static final String EVENT_ID = "eventId";
    static final String EVENT_VERSION = "eventVersion";
    static final String STATUS = "status";
    static final String MARKET = "market";
    static final String CURRENCY = "currency";
    static final String CHANNEL = "channel";
    static final String CLIENT = "client";
    static final String CLIENT_ID = "clientId";
    static final String SEGMENT = "segment";
    static final String TAX_REGIME = "taxRegime";
    static final String LINES = "lines";
    static final String TOTALS = "totals";
    static final String REASON = "reason";
    static final String CODE = "code";
    static final String DETAIL = "detail";
    static final String PRODUCT_IDS = "productIds";
    static final String LAST_TECHNICAL_FAILURE = "lastTechnicalFailure";
    static final String FAILED_AT = "failedAt";
    static final String RECEIVED_AT = "receivedAt";
    static final String PROCESSED_AT = "processedAt";
    static final String TRACE = "trace";
    /** Results stored before the trace existed (or with part of it missing) read back with these placeholders. */
    static final String UNKNOWN_TEXT = "unknown";
    static final int UNKNOWN_POSITION = -1;
    static final MessageTrace UNKNOWN_TRACE = new MessageTrace(UNKNOWN_TEXT, UNKNOWN_TEXT, UNKNOWN_POSITION,
            UNKNOWN_POSITION);
    static final String CORRELATION_ID = "correlationId";
    static final String TOPIC = "topic";
    static final String PARTITION = "partition";
    static final String OFFSET = "offset";
    static final String PUBLICATION = "publication";
    static final String PAYLOAD = "payload";
    static final String PUBLISHED_AT = "publishedAt";
    static final String OCCURRED_AT = "occurredAt";
    static final String ORDER_ID = "orderId";
    static final String SOURCE_EVENT_ID = "sourceEventId";

    static final String LINE_PRODUCT_ID = "productId";
    static final String LINE_SKU = "sku";
    static final String LINE_PRODUCT_STATUS = "productStatus";
    static final String LINE_TAX_CATEGORY = "taxCategory";
    static final String LINE_QUANTITY = "quantity";
    static final String LINE_UNIT_PRICE = "unitPrice";
    static final String LINE_GROSS = "grossSubtotal";
    static final String LINE_DISCOUNT_RATE = "discountRate";
    static final String LINE_DISCOUNT = "discount";
    static final String LINE_NET = "netSubtotal";
    static final String LINE_TAX_RATE = "taxRate";
    static final String LINE_TAX_AMOUNT = "taxAmount";
    static final String LINE_TOTAL = "lineTotal";

    static final String TOTAL_TAX = "tax";
    static final String TOTAL_GRAND = "grandTotal";

    static final String PUBLICATION_STATUS = PUBLICATION + "." + STATUS;
    static final String PUBLICATION_EVENT_ID = PUBLICATION + "." + EVENT_ID;
    static final String PUBLICATION_PUBLISHED_AT = PUBLICATION + "." + PUBLISHED_AT;

    private OrderFields() {}
}
