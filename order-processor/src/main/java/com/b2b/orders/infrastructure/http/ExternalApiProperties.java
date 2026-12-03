package com.b2b.orders.infrastructure.http;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Timeouts, retries and limits of the calls to clients-api and products-api (architecture proposal section 5,
 * "Timeouts, reintentos y presupuesto de tiempo"). Invalid values fail the start-up, never the first order.
 */
@ConfigurationProperties(prefix = "order-processor.http")
public record ExternalApiProperties(
        URI clientsBaseUrl,
        URI productsBaseUrl,
        @DefaultValue("500ms") Duration connectTimeout,
        @DefaultValue("1500ms") Duration readTimeout,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("200ms") Duration backoffBase,
        @DefaultValue("3") int backoffMultiplier,
        @DefaultValue("2s") Duration retryAfterCap,
        @DefaultValue("10s") Duration orderBudget,
        @DefaultValue("8") int maxConcurrentProductCalls,
        @DefaultValue("65536") int maxResponseBytes) {

    private static final int MAX_ATTEMPTS_LIMIT = 5;
    private static final int MAX_CONCURRENCY_LIMIT = 64;

    public ExternalApiProperties {
        requireHttpUrl(clientsBaseUrl, "clients-base-url");
        requireHttpUrl(productsBaseUrl, "products-base-url");
        requirePositive(connectTimeout, "connect-timeout");
        requirePositive(readTimeout, "read-timeout");
        requirePositive(backoffBase, "backoff-base");
        requirePositive(retryAfterCap, "retry-after-cap");
        requirePositive(orderBudget, "order-budget");
        requireRange(maxAttempts, 1, MAX_ATTEMPTS_LIMIT, "max-attempts");
        requireRange(backoffMultiplier, 1, MAX_ATTEMPTS_LIMIT, "backoff-multiplier");
        requireRange(maxConcurrentProductCalls, 1, MAX_CONCURRENCY_LIMIT, "max-concurrent-product-calls");
        requireRange(maxResponseBytes, 1024, Integer.MAX_VALUE, "max-response-bytes");
    }

    private static void requireHttpUrl(URI url, String name) {
        if (url == null || url.getHost() == null || !("http".equals(url.getScheme()) || "https".equals(url.getScheme()))) {
            throw new IllegalArgumentException(name + " must be an absolute http(s) URL");
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be a positive duration");
        }
    }

    private static void requireRange(int value, int min, int max, String name) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        }
    }
}
