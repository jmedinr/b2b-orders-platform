package com.b2b.orders.infrastructure.http;

import java.net.http.HttpHeaders;

/** Status, headers and the bounded body of one HTTP exchange. */
record ApiResponse(int status, HttpHeaders headers, byte[] body) {

    String header(String name) {
        return headers.firstValue(name).orElse(null);
    }
}
