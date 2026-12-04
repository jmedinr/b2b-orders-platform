package com.b2b.orders.infrastructure.web;

/** Every error this service can answer, with a fixed generic text: nothing from the request or the exception leaks. */
enum ProblemType {
    ORDER_NOT_FOUND("order-not-found", "Order not found", "No result is stored for this order."),
    INVALID_ORDER_ID("invalid-order-id", "Invalid order id", "The order id does not match the identifier pattern."),
    NOT_FOUND("not-found", "Resource not found", "The requested resource does not exist."),
    METHOD_NOT_ALLOWED("method-not-allowed", "Method not allowed", "The method is not supported for this resource."),
    BAD_REQUEST("bad-request", "Bad request", "The request could not be processed."),
    SERVICE_UNAVAILABLE("service-unavailable", "Service unavailable", "A dependency is temporarily unavailable."),
    INTERNAL_ERROR("internal-error", "Internal error", "The request could not be completed.");

    private static final String TYPE_PREFIX = "urn:b2b-orders:problem:";

    private final String slug;
    private final String title;
    private final String detail;

    ProblemType(String slug, String title, String detail) {
        this.slug = slug;
        this.title = title;
        this.detail = detail;
    }

    String type() {
        return TYPE_PREFIX + slug;
    }

    String title() {
        return title;
    }

    String detail() {
        return detail;
    }
}
