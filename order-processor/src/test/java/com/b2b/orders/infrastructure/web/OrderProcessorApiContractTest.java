package com.b2b.orders.infrastructure.web;

import static com.b2b.orders.infrastructure.persistence.ResultFixtures.approved;
import static com.b2b.orders.infrastructure.persistence.ResultFixtures.failure;
import static com.b2b.orders.infrastructure.persistence.ResultFixtures.rejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.b2b.orders.application.port.out.OrderRepositoryPort;
import com.b2b.orders.application.port.out.TransientInfrastructureException;
import com.b2b.orders.domain.model.PublicationState;
import com.b2b.orders.domain.model.StoredResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** GET /orders/{orderId}: every real response, success and error, is validated against contracts/openapi. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("web-only")
class OrderProcessorApiContractTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private TestRestTemplate http;

    @MockitoBean
    private OrderRepositoryPort repository;

    private OpenApiContract contract;

    @BeforeEach
    void loadContract() throws IOException {
        contract = new OpenApiContract();
    }

    private static StoredResult stored(com.b2b.orders.domain.model.ProcessedOrder processed, PublicationState state) {
        return new StoredResult(processed, state);
    }

    @Test
    void should_return_an_approved_order_with_lines_totals_and_publication_status() throws IOException {
        when(repository.findCurrent("ORD-1")).thenReturn(Optional.of(stored(approved("ORD-1", "evt-1", 3),
                PublicationState.PUBLISHED)));

        ResponseEntity<String> response = http.getForEntity("/orders/ORD-1", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(contract.violations("Order", response.getBody())).isEmpty();
        JsonNode body = JSON.readTree(response.getBody());
        assertThat(body.get("status").asText()).isEqualTo("APPROVED");
        assertThat(body.get("eventVersion").asLong()).isEqualTo(3);
        assertThat(body.get("publicationStatus").asText()).isEqualTo("PUBLISHED");
        assertThat(body.get("totals").get("grandTotal").asText()).isEqualTo("958.67");
        assertThat(body.get("lines").get(0).get("lineTotal").asText()).isEqualTo("958.67");
        assertThat(response.getBody()).doesNotContain("CLI-").doesNotContain("Distribuidora");
        assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    @Test
    void should_return_a_rejected_order_with_its_reason_and_no_totals() throws IOException {
        when(repository.findCurrent("ORD-2")).thenReturn(Optional.of(stored(rejected("ORD-2", "evt-2", 1),
                PublicationState.PENDING)));

        ResponseEntity<String> response = http.getForEntity("/orders/ORD-2", String.class);

        assertThat(contract.violations("Order", response.getBody())).isEmpty();
        JsonNode body = JSON.readTree(response.getBody());
        assertThat(body.get("reason").get("code").asText()).isEqualTo("CLIENT_BLOCKED");
        assertThat(body.has("totals")).isFalse();
        assertThat(body.get("lines").get(0).has("lineTotal")).isFalse();
    }

    @Test
    void should_return_a_technical_failure_with_its_category() throws IOException {
        when(repository.findCurrent("ORD-3")).thenReturn(Optional.of(stored(failure("ORD-3", "evt-3", 1),
                PublicationState.NOT_REQUIRED)));

        ResponseEntity<String> response = http.getForEntity("/orders/ORD-3", String.class);

        assertThat(contract.violations("Order", response.getBody())).isEmpty();
        assertThat(JSON.readTree(response.getBody()).get("reason").get("code").asText())
                .isEqualTo("EXTERNAL_TRANSIENT_EXHAUSTED");
    }

    @Test
    void should_answer_404_with_a_generic_problem_when_the_order_is_unknown() throws IOException {
        when(repository.findCurrent(anyString())).thenReturn(Optional.empty());

        ResponseEntity<String> response = http.getForEntity("/orders/ORD-MISSING", String.class);

        assertProblem(response, HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND");
        assertThat(response.getBody()).doesNotContain("ORD-MISSING");
    }

    @Test
    void should_answer_400_when_the_order_id_breaks_the_pattern() throws IOException {
        for (String bad : new String[] {"A".repeat(65), "bad%20id", "a.b"}) {
            assertProblem(http.getForEntity("/orders/" + bad, String.class), HttpStatus.BAD_REQUEST, "INVALID_ORDER_ID");
        }
    }

    @Test
    void should_answer_503_without_details_when_the_store_is_unavailable() throws IOException {
        when(repository.findCurrent(anyString()))
                .thenThrow(new TransientInfrastructureException("mongo host db-1 timed out"));

        ResponseEntity<String> response = http.getForEntity("/orders/ORD-1", String.class);

        assertProblem(response, HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
        assertThat(response.getBody()).doesNotContain("db-1").doesNotContain("mongo");
    }

    @Test
    void should_answer_500_without_leaking_the_exception_on_an_unexpected_failure() throws IOException {
        when(repository.findCurrent(anyString())).thenThrow(new IllegalStateException("secret internal detail"));

        ResponseEntity<String> response = http.getForEntity("/orders/ORD-1", String.class);

        assertProblem(response, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR");
        assertThat(response.getBody()).doesNotContain("secret").doesNotContain("IllegalState").doesNotContain("at com.");
    }

    @Test
    void should_use_the_same_problem_shape_for_unknown_paths_and_wrong_methods() throws IOException {
        assertProblem(http.getForEntity("/nothing-here", String.class), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertProblem(http.exchange("/orders/ORD-1", HttpMethod.DELETE, null, String.class),
                HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED");
    }

    @Test
    void should_echo_a_plain_correlation_id_and_replace_a_suspicious_one() throws IOException {
        when(repository.findCurrent(anyString())).thenReturn(Optional.empty());

        ResponseEntity<String> echoed = http.exchange("/orders/ORD-1", HttpMethod.GET, withCorrelation("corr-123"),
                String.class);
        ResponseEntity<String> replaced = http.exchange("/orders/ORD-1", HttpMethod.GET,
                withCorrelation("<script>alert(1)</script>"), String.class);

        assertThat(JSON.readTree(echoed.getBody()).get("correlationId").asText()).isEqualTo("corr-123");
        assertThat(echoed.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-123");
        assertThat(replaced.getBody()).doesNotContain("script");
    }

    private static HttpEntity<Void> withCorrelation(String id) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Correlation-Id", id);
        return new HttpEntity<>(headers);
    }

    private void assertProblem(ResponseEntity<String> response, HttpStatus status, String code) throws IOException {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(contract.violations("Problem", response.getBody())).isEmpty();
        assertThat(JSON.readTree(response.getBody()).get("code").asText()).isEqualTo(code);
    }
}
