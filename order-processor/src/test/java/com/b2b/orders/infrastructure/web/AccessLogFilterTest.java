package com.b2b.orders.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Clock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

/** The access line of the orders query: route template, status, duration and correlation id, never the id or query. */
class AccessLogFilterTest {

    private final AccessLogFilter filter = new AccessLogFilter(new ProblemResponses(() -> "generated-id", Clock.systemUTC()));
    private final Logger logger = (Logger) LoggerFactory.getLogger(AccessLogFilter.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void attach() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
    }

    private void call(MockHttpServletRequest request, int status) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> ((MockHttpServletResponse) res).setStatus(status));
        assertThat(response.getStatus()).isEqualTo(status);
    }

    @Test
    void should_log_method_route_status_duration_and_correlation_id_without_the_order_id_or_query() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/orders/ORD-SECRET-1");
        request.setQueryString("token=abc");
        request.addHeader("X-Correlation-Id", "corr-1");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/orders/{orderId}");

        call(request, 404);

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getFormattedMessage()).startsWith("request completed method=GET route=/orders/{orderId} "
                    + "status=404 durationMs=").endsWith("correlationId=corr-1")
                    .doesNotContain("ORD-SECRET-1").doesNotContain("token");
        });
    }

    @Test
    void should_log_a_fixed_route_when_no_handler_matched() throws Exception {
        call(new MockHttpServletRequest("GET", "/orders/a/b"), 404);

        assertThat(appender.list).singleElement().satisfies(event -> assertThat(event.getFormattedMessage())
                .contains("route=unmatched").contains("correlationId=generated-id"));
    }

    @Test
    void should_not_log_requests_outside_the_orders_api() throws Exception {
        call(new MockHttpServletRequest("GET", "/health"), 200);

        assertThat(appender.list).isEmpty();
    }
}
