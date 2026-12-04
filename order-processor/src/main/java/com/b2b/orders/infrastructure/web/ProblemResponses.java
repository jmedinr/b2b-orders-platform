package com.b2b.orders.infrastructure.web;

import com.b2b.orders.application.port.out.IdGeneratorPort;
import com.b2b.orders.domain.validation.OrderLimits;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/** Builds the RFC 9457 answer and fixes the correlation id of a request, so the body, the header and the logs agree. */
@Component
public class ProblemResponses {

    private final IdGeneratorPort ids;
    private final Clock clock;

    public ProblemResponses(IdGeneratorPort ids, Clock clock) {
        this.ids = ids;
        this.clock = clock;
    }

    ResponseEntity<Object> respond(ProblemType type, HttpStatusCode status, HttpServletRequest request) {
        return respond(type, status, new HttpHeaders(), request);
    }

    ResponseEntity<Object> respond(ProblemType type, HttpStatusCode status, HttpHeaders headers,
            HttpServletRequest request) {
        String correlationId = correlationId(request);
        ProblemBody body = new ProblemBody(type.type(), type.title(), status.value(), type.name(), type.detail(),
                correlationId, clock.instant());
        return ResponseEntity.status(status).headers(headers).contentType(ApiHeaders.PROBLEM_JSON)
                .header(ApiHeaders.CORRELATION_ID, correlationId).body(body);
    }

    /** The caller's id is echoed only when it is a plain identifier; anything else is replaced, never reflected. */
    String correlationId(HttpServletRequest request) {
        if (request.getAttribute(ApiHeaders.CORRELATION_ATTRIBUTE) instanceof String known) {
            return known;
        }
        String incoming = request.getHeader(ApiHeaders.CORRELATION_ID);
        String resolved = incoming != null && OrderLimits.IDENTIFIER.matcher(incoming).matches()
                ? incoming
                : ids.newEventId();
        request.setAttribute(ApiHeaders.CORRELATION_ATTRIBUTE, resolved);
        return resolved;
    }
}
