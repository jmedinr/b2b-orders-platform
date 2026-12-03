package com.b2b.orders.infrastructure.http;

/** A failure of one attempt only (timeout, connection refused, reset): retried while attempts remain. */
final class TransportFailure extends Exception {

    TransportFailure(String message) {
        super(message, null, false, false);
    }
}
