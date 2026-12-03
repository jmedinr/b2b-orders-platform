package com.b2b.orders.infrastructure.web;

import java.util.Map;
import org.springframework.http.MediaType;

final class ApiHeaders {

    static final String CORRELATION_ID = "X-Correlation-Id";
    static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

    static final Map<String, String> SECURITY_HEADERS = Map.of(
            "X-Content-Type-Options", "nosniff",
            "Cache-Control", "no-store",
            "Content-Security-Policy", "default-src 'none'",
            "Referrer-Policy", "no-referrer");

    private ApiHeaders() {}
}
