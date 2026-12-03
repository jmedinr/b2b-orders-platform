package com.b2b.orders.infrastructure.http;

import static com.b2b.orders.infrastructure.http.ApiContract.HEADER_CONTENT_TYPE;
import static com.b2b.orders.infrastructure.http.ApiContract.HEADER_RETRY_AFTER;
import static com.b2b.orders.infrastructure.http.ApiContract.MEDIA_JSON;
import static com.b2b.orders.infrastructure.http.ApiContract.MEDIA_PROBLEM;
import static com.b2b.orders.infrastructure.http.ApiContract.STATUS_NOT_FOUND;
import static com.b2b.orders.infrastructure.http.ApiContract.STATUS_OK;
import static com.b2b.orders.infrastructure.http.ApiContract.TRANSIENT_STATUSES;

import com.b2b.orders.application.port.out.ExternalDefinitiveException;
import com.b2b.orders.application.port.out.ExternalTarget;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Error matrix of architecture proposal section 5 / contracts/README.md for one operation: 200 is parsed, a 404 with a
 * contract code is a business answer, the transient statuses are retried and everything else (including redirects,
 * a wrong Content-Type and a 404 without the contract body) is definitive.
 */
record ResponseMapper<T>(
        ExternalTarget target,
        Function<byte[], T> parseSuccess,
        Map<String, T> businessNotFound,
        Duration retryAfterCap) {

    Outcome<T> map(ApiResponse response) {
        int status = response.status();
        if (status == STATUS_OK) {
            requireMediaType(response, MEDIA_JSON);
            return new Outcome.Done<>(parseSuccess.apply(response.body()));
        }
        if (status == STATUS_NOT_FOUND) {
            return businessNotFound(response);
        }
        if (TRANSIENT_STATUSES.contains(status)) {
            Optional<Duration> wait =
                    RetryAfter.parse(response.header(HEADER_RETRY_AFTER), Instant.now(), retryAfterCap);
            return new Outcome.Retry<>("HTTP " + status, wait);
        }
        throw definitive("HTTP " + status);
    }

    private Outcome<T> businessNotFound(ApiResponse response) {
        requireMediaType(response, MEDIA_PROBLEM);
        String code = JsonBodies.read(response.body(), ProblemResponse.class, target).code();
        T answer = code == null ? null : businessNotFound.get(code);
        if (answer == null) {
            throw definitive("HTTP 404 without a code of the contract");
        }
        return new Outcome.Done<>(answer);
    }

    private void requireMediaType(ApiResponse response, String expected) {
        String header = response.header(HEADER_CONTENT_TYPE);
        String mediaType = header == null ? "" : header.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (!expected.equals(mediaType)) {
            throw definitive("unexpected Content-Type");
        }
    }

    private ExternalDefinitiveException definitive(String message) {
        return new ExternalDefinitiveException(target, message, null);
    }
}
