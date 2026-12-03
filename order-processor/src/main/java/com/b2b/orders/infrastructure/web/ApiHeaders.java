package com.b2b.orders.infrastructure.web;

import org.springframework.http.MediaType;

final class ApiHeaders {

    static final String CORRELATION_ID = "X-Correlation-Id";
    static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

    private ApiHeaders() {}
}
