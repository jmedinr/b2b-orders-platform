package com.b2b.orders.infrastructure.http;

/** The only field consumers branch on in an RFC 9457 body: {@code code}, never title or detail. */
record ProblemResponse(String code) {}
