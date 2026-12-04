package com.b2b.orders.infrastructure.http;

import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;

/** Scaled-down timings keep the suite fast; the production defaults are asserted separately. */
final class HttpTestData {

    static final String EVENT_ID = "evt-0001";
    static final String ORDER_ID = "ORD-MX-000147";
    static final String CLIENT_ID = "CLI-99821";

    private HttpTestData() {}

    static ExternalApiProperties settings(String baseUrl) {
        return new ExternalApiProperties(URI.create(baseUrl), URI.create(baseUrl), Duration.ofMillis(500),
                Duration.ofMillis(800), 3, Duration.ofMillis(20), 3, Duration.ofMillis(300), Duration.ofSeconds(5), 8,
                4096);
    }

    /** Generous timeouts and a single attempt: for tests that assert concurrency, not resilience. */
    static ExternalApiProperties patientSettings(String baseUrl) {
        return new ExternalApiProperties(URI.create(baseUrl), URI.create(baseUrl), Duration.ofSeconds(5),
                Duration.ofSeconds(5), 1, Duration.ofMillis(20), 3, Duration.ofMillis(300), Duration.ofSeconds(30), 8,
                4096);
    }

    static Order order(String... productIds) {
        List<OrderLine> lines = java.util.Arrays.stream(productIds)
                .map(id -> new OrderLine(id, 2, new BigDecimal("10.00"))).toList();
        return new Order(EVENT_ID, 1, ORDER_ID, Market.MX, Currency.MXN, CLIENT_ID, "C1", lines);
    }

    static Order orderWithProducts(int count) {
        return order(IntStream.rangeClosed(1, count).mapToObj(i -> "PRD-" + i).toArray(String[]::new));
    }

    static String clientJson(String id, String status, String segment, String regime, String market) {
        return """
                {"clientId":"%s","name":"Distribuidora","status":"%s","segment":"%s","taxRegime":"%s","market":"%s"}
                """.formatted(id, status, segment, regime, market);
    }

    static String productJson(String id, String status, String taxCategory) {
        return """
                {"productId":"%s","name":"Bebida","sku":"SKU-%s","status":"%s","taxCategory":"%s","extra":"ignored"}
                """.formatted(id, id, status, taxCategory);
    }

    static String problemJson(String code, int status) {
        return """
                {"type":"urn:b2b-orders:problem:x","title":"t","status":%d,"code":"%s","correlationId":"c","timestamp":"2026-12-03T00:00:00Z"}
                """.formatted(status, code);
    }
}
