package com.b2b.orders.infrastructure.http;

import java.util.Set;

/** Wire-level constants of the internal APIs (contracts/README.md). */
final class ApiContract {

    static final String HEADER_CORRELATION_ID = "X-Correlation-Id";
    static final String HEADER_ORDER_ID = "X-Order-Id";
    static final String HEADER_RETRY_AFTER = "Retry-After";
    static final String HEADER_CONTENT_TYPE = "Content-Type";
    static final String MEDIA_JSON = "application/json";
    static final String MEDIA_PROBLEM = "application/problem+json";

    static final String CLIENT_NOT_FOUND = "CLIENT_NOT_FOUND";
    static final String PRODUCT_NOT_FOUND = "PRODUCT_NOT_FOUND";
    static final String PRODUCT_NOT_AVAILABLE_IN_MARKET = "PRODUCT_NOT_AVAILABLE_IN_MARKET";

    static final int STATUS_OK = 200;
    static final int STATUS_NOT_FOUND = 404;
    /** Statuses of the error matrix that may heal; anything else that is not 200 or a business 404 is definitive. */
    static final Set<Integer> TRANSIENT_STATUSES = Set.of(429, 500, 502, 503, 504);

    private ApiContract() {}
}
