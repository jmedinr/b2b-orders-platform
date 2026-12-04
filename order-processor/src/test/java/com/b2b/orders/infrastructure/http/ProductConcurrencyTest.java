package com.b2b.orders.infrastructure.http;

import static com.b2b.orders.infrastructure.http.HttpTestData.clientJson;
import static com.b2b.orders.infrastructure.http.HttpTestData.orderWithProducts;
import static com.b2b.orders.infrastructure.http.HttpTestData.productJson;
import static com.b2b.orders.infrastructure.http.HttpTestData.patientSettings;
import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.port.out.Enrichment;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** RNF-04: an order of 100 items never has more than 8 product requests in flight. */
class ProductConcurrencyTest {

    private static final int LIMIT = 8;
    private static final long LATCH_TIMEOUT_SECONDS = 10;

    @Test
    void should_never_exceed_eight_product_requests_in_flight() throws IOException {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        CountDownLatch limitReached = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/clients/", exchange -> reply(exchange,
                clientJson("CLI-99821", "ACTIVE", "WHOLESALE", "GENERAL", "MX")));
        server.createContext("/products/", exchange -> {
            int now = inFlight.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            try {
                if (now == LIMIT) {
                    limitReached.countDown();
                }
                limitReached.await(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } finally {
                // Left before the answer goes out: the client frees its permit as soon as it reads it, so decrementing
                // afterwards would count a request that already finished as still in flight.
                inFlight.decrementAndGet();
            }
            String id = exchange.getRequestURI().getPath().substring("/products/".length());
            reply(exchange, productJson(id, "ACTIVE", "STANDARD"));
        });
        server.start();
        try (HttpEnrichmentAdapter adapter = new HttpEnrichmentAdapter(
                patientSettings("http://127.0.0.1:" + server.getAddress().getPort()), new PassThroughProductCache())) {
            Enrichment result = adapter.enrich(orderWithProducts(100));

            assertThat(result.products()).hasSize(100);
            assertThat(peak.get()).isEqualTo(LIMIT);
        } finally {
            server.stop(0);
        }
    }

    private static void reply(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
