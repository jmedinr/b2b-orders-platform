package com.b2b.orders.infrastructure.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.port.out.ExternalTarget;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

/** RNF-04 guarantee: client requests in flight never exceed the permits, even when an attempt times out. */
class ApiCallerPermitTest {

    private static final Duration ATTEMPT_TIMEOUT = Duration.ofMillis(400);
    private static final long RETRY_GRACE_MILLIS = 1500;
    private static final int OK = 200;

    @Test
    void should_keep_permit_until_exchange_really_ends_when_attempt_times_out() throws Exception {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch secondExchangeStarted = new CountDownLatch(1);
        CountDownLatch finishStalledExchange = new CountDownLatch(1);
        ClientExchange exchange = (uri, trace) -> {
            peak.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                if (calls.incrementAndGet() == 1) {
                    awaitUninterruptibly(finishStalledExchange);
                } else {
                    secondExchangeStarted.countDown();
                }
                HttpHeaders headers = new HttpHeaders();
                headers.add("Content-Type", "application/json");
                return new ApiResponse(OK, headers, new byte[0]);
            } finally {
                inFlight.decrementAndGet();
            }
        };
        ExternalApiProperties settings = new ExternalApiProperties(URI.create("http://unused"),
                URI.create("http://unused"), Duration.ofMillis(100), ATTEMPT_TIMEOUT.minusMillis(100), 2,
                Duration.ofMillis(20), 3, Duration.ofMillis(300), Duration.ofSeconds(10), 1, 4096);
        ResponseMapper<Integer> mapper = new ResponseMapper<>(ExternalTarget.PRODUCTS_API, body -> body.length,
                Map.of(), settings.retryAfterCap());
        try (ApiCaller caller = new ApiCaller(settings, exchange)) {
            Thread releaser = Thread.ofVirtual().start(() -> {
                awaitQuietly(secondExchangeStarted);
                finishStalledExchange.countDown();
            });
            Integer result = caller.call(ExternalTarget.PRODUCTS_API, URI.create("http://unused/p"),
                    new CallTrace("corr", "ORD-1"), new Semaphore(1), Deadline.after(settings.orderBudget()),
                    mapper);
            releaser.join();

            assertThat(result).isZero();
            assertThat(peak.get()).isEqualTo(1);
        }
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(RETRY_GRACE_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
