package com.b2b.orders.infrastructure.web;

import com.b2b.orders.application.port.out.TransientInfrastructureException;
import com.b2b.orders.infrastructure.observability.EventLog;
import com.b2b.orders.infrastructure.observability.LogEvents;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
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
 * identifier, exception message or framework detail reaches the caller; an unexpected failure is logged once, here,
 * with its stack trace and the correlation id.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private static final Map<HttpStatus, ProblemType> FRAMEWORK_PROBLEMS = Map.of(
            HttpStatus.NOT_FOUND, ProblemType.NOT_FOUND,
            HttpStatus.METHOD_NOT_ALLOWED, ProblemType.METHOD_NOT_ALLOWED,
            HttpStatus.SERVICE_UNAVAILABLE, ProblemType.SERVICE_UNAVAILABLE);

    private final ProblemResponses problems;

    public ApiExceptionHandler(ProblemResponses problems) {
        this.problems = problems;
    }

    @ExceptionHandler(TransientInfrastructureException.class)
    ResponseEntity<Object> onTransient(TransientInfrastructureException failure, HttpServletRequest request) {
        EventLog.warn(LOG, LogEvents.HTTP_DEPENDENCY_UNAVAILABLE,
                "request failed, dependency unavailable error={} correlationId={}", failure.getClass().getSimpleName(),
                problems.correlationId(request));
        return problems.respond(ProblemType.SERVICE_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> onUnexpected(Exception failure, HttpServletRequest request) {
        EventLog.error(LOG, LogEvents.HTTP_UNEXPECTED_ERROR, failure, "request failed correlationId={}",
                problems.correlationId(request));
        return problems.respond(ProblemType.INTERNAL_ERROR, HttpStatus.INTERNAL_SERVER_ERROR, request);
    }

    /** Spring MVC's own failures (unknown path, wrong method, bad request) get the same shape and generic text. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception failure, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        HttpServletRequest servlet = ((ServletWebRequest) request).getRequest();
        return problems.respond(typeOf(status), status, headers, servlet);
    }

    private static ProblemType typeOf(HttpStatusCode status) {
        ProblemType known = status instanceof HttpStatus standard ? FRAMEWORK_PROBLEMS.get(standard) : null;
        if (known != null) {
            return known;
        }
        return status.is4xxClientError() ? ProblemType.BAD_REQUEST : ProblemType.INTERNAL_ERROR;
    }
}
