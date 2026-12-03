package com.b2b.orders.infrastructure.web;

import com.b2b.orders.application.port.out.IdGeneratorPort;
import com.b2b.orders.application.port.out.TransientInfrastructureException;
import com.b2b.orders.domain.validation.OrderLimits;
import com.b2b.orders.infrastructure.observability.EventLog;
import com.b2b.orders.infrastructure.observability.LogEvents;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * The only place that turns a failure of the HTTP side into a response (RFC 9457). Controllers do not catch anything:
 * a business answer is a value they map, anything else arrives here. Bodies use fixed texts per problem type, so no
 * identifier, exception message or framework detail reaches the caller; the cause is logged once, without the payload.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final IdGeneratorPort ids;
    private final Clock clock;

    public ApiExceptionHandler(IdGeneratorPort ids, Clock clock) {
        this.ids = ids;
        this.clock = clock;
    }

    @ExceptionHandler(TransientInfrastructureException.class)
    ResponseEntity<Object> onTransient(TransientInfrastructureException failure, HttpServletRequest request) {
        EventLog.warn(LOG, LogEvents.HTTP_DEPENDENCY_UNAVAILABLE, "request failed, dependency unavailable error={}",
                failure.getClass().getSimpleName());
        return respond(ProblemType.SERVICE_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> onUnexpected(Exception failure, HttpServletRequest request) {
        EventLog.warn(LOG, LogEvents.HTTP_UNEXPECTED_ERROR, "request failed error={}", failure.getClass().getName());
        return respond(ProblemType.INTERNAL_ERROR, HttpStatus.INTERNAL_SERVER_ERROR, request);
    }

    /** Spring MVC's own failures (unknown path, wrong method, bad request) get the same shape and generic text. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception failure, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        HttpServletRequest servlet = ((ServletWebRequest) request).getRequest();
        return respond(typeOf(status), status, servlet);
    }

    ResponseEntity<Object> respond(ProblemType type, HttpStatusCode status, HttpServletRequest request) {
        String correlationId = correlationId(request);
        ProblemBody body = new ProblemBody(type.type(), type.title(), status.value(), type.name(), type.detail(),
                correlationId, clock.instant());
        return ResponseEntity.status(status).contentType(ApiHeaders.PROBLEM_JSON)
                .header(ApiHeaders.CORRELATION_ID, correlationId).body(body);
    }

    /** The caller's id is echoed only when it is a plain identifier; anything else is replaced, never reflected. */
    private String correlationId(HttpServletRequest request) {
        String incoming = request.getHeader(ApiHeaders.CORRELATION_ID);
        return incoming != null && OrderLimits.IDENTIFIER.matcher(incoming).matches() ? incoming : ids.newEventId();
    }

    private static ProblemType typeOf(HttpStatusCode status) {
        return switch (status.value()) {
            case 404 -> ProblemType.NOT_FOUND;
            case 405 -> ProblemType.METHOD_NOT_ALLOWED;
            case 503 -> ProblemType.SERVICE_UNAVAILABLE;
            default -> status.is4xxClientError() ? ProblemType.BAD_REQUEST : ProblemType.INTERNAL_ERROR;
        };
    }
}
