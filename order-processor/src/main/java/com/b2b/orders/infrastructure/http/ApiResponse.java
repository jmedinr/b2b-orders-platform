package com.b2b.orders.infrastructure.http;

import org.springframework.http.HttpHeaders;

/** Status, headers and the bounded body of one HTTP exchange. */
record ApiResponse(int status, HttpHeaders headers, byte[] body) {

    String header(String name) {
        return headers.getFirst(name);
    }
}
