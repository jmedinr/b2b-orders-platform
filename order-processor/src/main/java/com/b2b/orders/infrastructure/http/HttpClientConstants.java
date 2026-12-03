package com.b2b.orders.infrastructure.http;

/** Fixed parameters of the HTTP client and of the parsing of its answers. */
final class HttpClientConstants {

    static final double JITTER_RATIO = 0.25;
    static final int MAX_JSON_NESTING = 20;
    static final int MAX_JSON_STRING_LENGTH = 1_000;

    private HttpClientConstants() {}
}
