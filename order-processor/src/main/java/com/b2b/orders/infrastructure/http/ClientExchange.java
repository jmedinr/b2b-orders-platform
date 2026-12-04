package com.b2b.orders.infrastructure.http;

import java.net.URI;

/** One HTTP exchange from request to the last body byte; a seam so tests can control when it really ends. */
@FunctionalInterface
interface ClientExchange {

    ApiResponse execute(URI uri, CallTrace trace);
}
