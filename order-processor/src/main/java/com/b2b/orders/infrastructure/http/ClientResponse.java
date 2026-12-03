package com.b2b.orders.infrastructure.http;

/** clients-api body; enums stay strings so an unknown value is detected explicitly (contracts/README). */
record ClientResponse(String clientId, String status, String segment, String taxRegime, String market) {}
