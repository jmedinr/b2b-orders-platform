package com.b2b.orders;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.port.out.OrderRepositoryPort;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

// Spring Boot turns metric export off in tests; the production default (on) is what is being verified.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "management.prometheus.metrics.export.enabled=true")
@ActiveProfiles("web-only")
class HealthEndpointTest {

    @Autowired
    private TestRestTemplate http;

    // Stands for MongoDB, so the gauge is read without waiting for a server selection timeout.
    @MockitoBean
    private OrderRepositoryPort repository;

    @Test
    void healthIsUpAtThePlatformStandardPath() {
        ResponseEntity<String> response = http.getForEntity("/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void otherActuatorEndpointsAreNotExposed() {
        for (String endpoint : new String[] {"/env", "/beans", "/metrics", "/info", "/configprops", "/heapdump"}) {
            assertThat(http.getForEntity(endpoint, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
        assertThat(http.getForEntity("/actuator/health", String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void prometheusExposesMetricsInTextFormat() {
        ResponseEntity<String> response = http.getForEntity("/prometheus", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        String body = response.getBody();
        assertThat(body).contains("# HELP");
        assertThat(Arrays.stream(body.split("\\R")).filter(l -> l.startsWith("orders_publication_pending")))
                .singleElement().asString().doesNotContain("{");
        assertThat(body).doesNotContain("ORD-").doesNotContain("CLI-").doesNotContain("orderId")
                .doesNotContain("clientId");
    }

    @Test
    void everyResponseCarriesTheSecurityHeadersAndNoServerBanner() {
        for (String path : new String[] {"/health", "/prometheus"}) {
            HttpHeaders headers = http.getForEntity(path, String.class).getHeaders();

            assertThat(headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
            assertThat(headers.getFirst("Cache-Control")).isEqualTo("no-store");
            assertThat(headers.getFirst("Content-Security-Policy")).isEqualTo("default-src 'none'; frame-ancestors 'none'");
            assertThat(headers.getFirst("Referrer-Policy")).isEqualTo("no-referrer");
            assertThat(headers.containsKey("Server")).isFalse();
        }
    }
}
