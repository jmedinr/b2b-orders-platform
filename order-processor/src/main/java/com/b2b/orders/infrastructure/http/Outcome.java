package com.b2b.orders.infrastructure.http;

import java.time.Duration;
import java.util.Optional;

/** Result of one attempt: a final answer, or a transient failure worth another try. */
sealed interface Outcome<T> {

    record Done<T>(T value) implements Outcome<T> {}

    record Retry<T>(String reason, Optional<Duration> retryAfter) implements Outcome<T> {}
}
