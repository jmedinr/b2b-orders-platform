package com.b2b.orders.infrastructure.http;

import static com.b2b.orders.infrastructure.http.ApiContract.HEADER_CORRELATION_ID;
import static com.b2b.orders.infrastructure.http.ApiContract.HEADER_ORDER_ID;
import static com.b2b.orders.infrastructure.http.ApiContract.MEDIA_JSON;

import com.b2b.orders.application.port.out.TransientInfrastructureException;
import com.b2b.orders.application.port.out.ExternalDefinitiveException;
import com.b2b.orders.application.port.out.ExternalTarget;
import com.b2b.orders.application.port.out.ExternalTransientException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import com.b2b.orders.infrastructure.observability.EventLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One logical call with its retries: up to {@code maxAttempts} attempts, exponential backoff with jitter,
 * {@code Retry-After} honoured up to a cap, all inside the shared order deadline. Retries live only here
 * (architecture proposal section 5): Kafka re-delivery is reserved for infrastructure failures.
 */
final class ApiCaller implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ApiCaller.class);
    private static final double JITTER_RATIO = 0.25;

    private final ExternalApiProperties settings;
    private final ExecutorService clientExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final HttpClient http;

    ApiCaller(ExternalApiProperties settings) {
        this.settings = settings;
        this.http = HttpClient.newBuilder()
                .connectTimeout(settings.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .executor(clientExecutor)
                .build();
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
            ApiResponse response = send(target, request(uri, trace, min(settings.readTimeout(), remaining)), deadline);
            return mapper.map(response);
        } catch (TransportFailure failure) {
            return new Outcome.Retry<>(failure.getMessage(), Optional.empty());
        } finally {
            permits.release();
        }
    }

    private HttpRequest request(URI uri, Trace trace, Duration timeout) {
        return HttpRequest.newBuilder(uri)
                .GET()
                .timeout(timeout)
                .header("Accept", MEDIA_JSON)
                .header(HEADER_CORRELATION_ID, trace.correlationId())
                .header(HEADER_ORDER_ID, trace.orderId())
                .build();
    }

    /** The whole exchange, body included, is bounded: a server that stalls after the headers is cut as well. */
    private ApiResponse send(ExternalTarget target, HttpRequest request, Deadline deadline) throws TransportFailure {
        CompletableFuture<HttpResponse<byte[]>> pending = http.sendAsync(
                request, info -> new BoundedBodySubscriber(settings.maxResponseBytes()));
        Duration limit = min(request.timeout().orElseThrow().plus(settings.connectTimeout()), deadline.remaining());
        try {
            HttpResponse<byte[]> response = pending.get(limit.toMillis(), TimeUnit.MILLISECONDS);
            return new ApiResponse(response.statusCode(), response.headers(), response.body());
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new TransportFailure("timeout");
        } catch (ExecutionException e) {
            throw classify(target, e.getCause());
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new TransientInfrastructureException("HTTP call interrupted: the process is stopping");
        }
    }

    private TransportFailure classify(ExternalTarget target, Throwable cause) {
        if (cause instanceof ResponseTooLargeException) {
            throw new ExternalDefinitiveException(target, cause.getMessage(), cause);
        }
        if (cause instanceof IOException) {
            return new TransportFailure(cause.getClass().getSimpleName());
        }
        throw new ExternalDefinitiveException(target, "unexpected transport error", cause);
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
