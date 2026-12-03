package com.b2b.orders.infrastructure.http;

/** The response body went over the configured limit (RS-19). */
final class ResponseTooLargeException extends RuntimeException {

    ResponseTooLargeException(int limitBytes) {
        super("response body exceeds " + limitBytes + " bytes");
    }
}
