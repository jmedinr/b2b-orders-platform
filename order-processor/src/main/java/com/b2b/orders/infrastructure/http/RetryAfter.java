package com.b2b.orders.infrastructure.http;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;

/** Parses {@code Retry-After} (seconds or HTTP date) and caps it: a long wait is never honoured in full. */
final class RetryAfter {

    private RetryAfter() {}

    static Optional<Duration> parse(String header, Instant now, Duration cap) {
        if (header == null || header.isBlank()) {
            return Optional.empty();
        }
        Optional<Duration> requested = seconds(header.trim()).or(() -> date(header.trim(), now));
        return requested.map(wait -> wait.compareTo(cap) > 0 ? cap : wait);
    }

    private static Optional<Duration> seconds(String value) {
        if (!value.chars().allMatch(Character::isDigit) || value.length() > 9) {
            return Optional.empty();
        }
        return Optional.of(Duration.ofSeconds(Long.parseLong(value)));
    }

    private static Optional<Duration> date(String value, Instant now) {
        try {
            Instant at = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            return Optional.of(at.isAfter(now) ? Duration.between(now, at) : Duration.ZERO);
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
