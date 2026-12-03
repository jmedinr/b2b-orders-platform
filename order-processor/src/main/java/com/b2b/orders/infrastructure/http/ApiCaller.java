package com.b2b.orders.infrastructure.http;

import static com.b2b.orders.infrastructure.http.ApiContract.HEADER_CORRELATION_ID;
import static com.b2b.orders.infrastructure.http.ApiContract.HEADER_ORDER_ID;
import static com.b2b.orders.infrastructure.http.ApiContract.MEDIA_JSON;

import com.b2b.orders.application.port.out.TransientInfrastructureException;
import com.b2b.orders.application.port.out.ExternalDefinitiveException;
import com.b2b.orders.application.port.out.ExternalTarget;
import com.b2b.orders.application.port.out.ExternalTransientException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import com.b2b.orders.infrastructure.observability.EventLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * One logical call with its retries: up to {@code maxAttempts} attempts, exponential backoff with jitter,
 * {@code Retry-After} honoured up to a cap, all inside the shared order deadline. Retries live only here
 * (architecture proposal section 5): Kafka re-delivery is reserved for infrastructure failures. The transport is a
 * Spring {@code RestClient} over the JDK {@code HttpClient} (guide section 4): virtual threads, no redirects.
 */
final class ApiCaller implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ApiCaller.class);
    private static final double JITTER_RATIO = 0.25;

    private final ExternalApiProperties settings;
    private final ExecutorService clientExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final HttpClient http;
    private final RestClient rest;

    ApiCaller(ExternalApiProperties settings) {
        this.settings = settings;
        this.http = HttpClient.newBuilder()
                .connectTimeout(settings.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .executor(clientExecutor)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http, clientExecutor);
        factory.setReadTimeout(settings.readTimeout());
        this.rest = RestClient.builder().requestFactory(factory).defaultHeader("Accept", MEDIA_JSON).build();
    }

    /** Correlation headers of one order; the values come from the validated event, never from the wire. */
    record Trace(String correlationId, String orderId) {}

    <T> T call(ExternalTarget target, URI uri, Trace trace, Semaphore permits, Deadline deadline,
            ResponseMapper<T> mapper) {
        for (int attempt = 1; ; attempt++) {
            int current = attempt;
            Outcome<T> outcome = attempt(target, uri, trace, permits, deadline, mapper);
            if (outcome instanceof Outcome.Done<T> done) {
                return done.value();
            }
            Outcome.Retry<T> retry = (Outcome.Retry<T>) outcome;
            EventLog.warn(LOG, "EXTERNAL_RETRY", "external call failed target={} attempt={} of {} reason={}", target,
                    attempt, settings.maxAttempts(), retry.reason());
            if (attempt >= settings.maxAttempts()) {
                throw new ExternalTransientException(target, retry.reason() + ", attempts exhausted", null);
            }
            pause(target, retry.retryAfter().orElseGet(() -> backoff(current)), deadline);
        }
    }

    private <T> Outcome<T> attempt(ExternalTarget target, URI uri, Trace trace, Semaphore permits,
            Deadline deadline, ResponseMapper<T> mapper) {
        acquire(target, permits, deadline);
        try {
            Duration remaining = deadline.remaining();
            if (remaining.isZero()) {
                throw budgetExhausted(target);
            }
            ApiResponse response = send(target, uri, trace, deadline);
            return mapper.map(response);
        } catch (TransportFailure failure) {
            return new Outcome.Retry<>(failure.getMessage(), Optional.empty());
        } finally {
            permits.release();
        }
    }

    /** The whole exchange, body included, is bounded: a server that stalls after the headers is cut as well. */
    private ApiResponse send(ExternalTarget target, URI uri, Trace trace, Deadline deadline) throws TransportFailure {
        Future<ApiResponse> pending = clientExecutor.submit(() -> exchange(uri, trace));
        Duration limit = min(settings.readTimeout().plus(settings.connectTimeout()), deadline.remaining());
        try {
            return pending.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new TransportFailure("timeout");
        } catch (ExecutionException e) {
            if (isRetryable(e.getCause())) {
                throw new TransportFailure(NestedExceptionUtils.getMostSpecificCause(e.getCause()).getClass().getSimpleName());
            }
            throw definitive(target, e.getCause());
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new TransientInfrastructureException("HTTP call interrupted: the process is stopping");
        }
    }

    private ApiResponse exchange(URI uri, Trace trace) {
        return rest.get().uri(uri)
                .header(HEADER_CORRELATION_ID, trace.correlationId())
                .header(HEADER_ORDER_ID, trace.orderId())
                .exchange((request, response) -> new ApiResponse(response.getStatusCode().value(),
                        response.getHeaders(), readBounded(response.getBody())), true);
    }

    /** Reads one byte more than the limit so an oversized answer is detected without ever buffering all of it. */
    private byte[] readBounded(InputStream body) throws IOException {
        byte[] bytes = body.readNBytes(settings.maxResponseBytes() + 1);
        if (bytes.length > settings.maxResponseBytes()) {
            throw new ResponseTooLargeException(settings.maxResponseBytes());
        }
        return bytes;
    }

    /** Network-level failures may heal on the next attempt; anything else (oversized body, bug) never will. */
    private static boolean isRetryable(Throwable cause) {
        return cause instanceof ResourceAccessException || cause instanceof IOException;
    }

    private static ExternalDefinitiveException definitive(ExternalTarget target, Throwable cause) {
        String message = cause instanceof ResponseTooLargeException ? cause.getMessage() : "unexpected transport error";
        return new ExternalDefinitiveException(target, message, cause);
    }

    private void acquire(ExternalTarget target, Semaphore permits, Deadline deadline) {
        try {
            if (!permits.tryAcquire(deadline.remaining().toNanos(), TimeUnit.NANOSECONDS)) {
                throw budgetExhausted(target);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TransientInfrastructureException("HTTP call interrupted: the process is stopping");
        }
    }

    private void pause(ExternalTarget target, Duration wait, Deadline deadline) {
        if (wait.compareTo(deadline.remaining()) >= 0) {
            throw budgetExhausted(target);
        }
        try {
            Thread.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TransientInfrastructureException("HTTP call interrupted: the process is stopping");
        }
    }

    private Duration backoff(int attempt) {
        double nominal = settings.backoffBase().toMillis() * Math.pow(settings.backoffMultiplier(), attempt - 1);
        double jitter = 1 + JITTER_RATIO * (2 * ThreadLocalRandom.current().nextDouble() - 1);
        return Duration.ofMillis(Math.round(nominal * jitter));
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private static ExternalTransientException budgetExhausted(ExternalTarget target) {
        return new ExternalTransientException(target, "order time budget exhausted", null);
    }

    @Override
    public void close() {
        http.close();
        clientExecutor.close();
    }

    /** A failure of this attempt only (timeout, connection refused, reset): retried while attempts remain. */
    private static final class TransportFailure extends Exception {
        TransportFailure(String message) {
            super(message, null, false, false);
        }
    }
}
