package com.b2b.orders.infrastructure.web;

import java.time.Instant;

/** RFC 9457 problem with the platform extensions: a stable {@code code}, {@code correlationId} and {@code timestamp}. */
record ProblemBody(String type, String title, int status, String code, String detail, String correlationId,
        Instant timestamp) {}
