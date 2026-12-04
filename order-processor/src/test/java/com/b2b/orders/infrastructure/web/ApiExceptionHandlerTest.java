package com.b2b.orders.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

/** The generic text per status and the correlation id policy, without starting a server. */
class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler(new ProblemResponses(() -> "generated-id",
            Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"), ZoneOffset.UTC)));

    private ProblemBody problemFor(int status, MockHttpServletRequest request) {
        ResponseEntity<Object> response = handler.handleExceptionInternal(new IllegalStateException("secret"), null,
                new HttpHeaders(), HttpStatusCode.valueOf(status), new ServletWebRequest(request));
        return (ProblemBody) response.getBody();
    }

    @ParameterizedTest
    @CsvSource({"400,BAD_REQUEST", "404,NOT_FOUND", "405,METHOD_NOT_ALLOWED", "415,BAD_REQUEST",
        "500,INTERNAL_ERROR", "503,SERVICE_UNAVAILABLE"})
    void should_map_each_framework_status_to_a_fixed_generic_problem(int status, String code) {
        ProblemBody problem = problemFor(status, new MockHttpServletRequest());

        assertThat(problem.code()).isEqualTo(code);
        assertThat(problem.status()).isEqualTo(status);
        assertThat(problem.detail()).doesNotContain("secret");
    }

    @Test
    void should_generate_a_correlation_id_when_the_incoming_one_is_missing_or_not_a_plain_identifier() {
        MockHttpServletRequest hostile = new MockHttpServletRequest();
        hostile.addHeader("X-Correlation-Id", "x\r\nSet-Cookie: a=b");

        assertThat(problemFor(404, new MockHttpServletRequest()).correlationId()).isEqualTo("generated-id");
        assertThat(problemFor(404, hostile).correlationId()).isEqualTo("generated-id");
    }

    @Test
    void should_keep_the_response_headers_of_the_framework_when_it_answers_405() {
        HttpHeaders allow = new HttpHeaders();
        allow.add(HttpHeaders.ALLOW, "GET");

        ResponseEntity<Object> response = handler.handleExceptionInternal(new IllegalStateException(), null, allow,
                HttpStatusCode.valueOf(405), new ServletWebRequest(new MockHttpServletRequest()));

        assertThat(response.getHeaders().getFirst(HttpHeaders.ALLOW)).isEqualTo("GET");
        assertThat(response.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("generated-id");
    }

    @Test
    void should_log_the_stack_trace_and_the_correlation_id_once_but_answer_generically_when_the_failure_is_unexpected() {
        Logger logger = (Logger) LoggerFactory.getLogger(ApiExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            ResponseEntity<Object> response = handler.onUnexpected(new IllegalStateException("boom"),
                    new MockHttpServletRequest());

            assertThat(((ProblemBody) response.getBody()).detail()).doesNotContain("boom");
            assertThat(appender.list).singleElement().satisfies(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                assertThat(event.getFormattedMessage()).contains("generated-id");
                assertThat(event.getThrowableProxy().getMessage()).isEqualTo("boom");
            });
        } finally {
            logger.detachAppender(appender);
        }
    }
}
