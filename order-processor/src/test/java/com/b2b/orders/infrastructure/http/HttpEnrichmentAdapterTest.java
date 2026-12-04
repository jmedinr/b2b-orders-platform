package com.b2b.orders.infrastructure.http;

import static com.b2b.orders.infrastructure.http.HttpTestData.CLIENT_ID;
import static com.b2b.orders.infrastructure.http.HttpTestData.EVENT_ID;
import static com.b2b.orders.infrastructure.http.HttpTestData.ORDER_ID;
import static com.b2b.orders.infrastructure.http.HttpTestData.clientJson;
import static com.b2b.orders.infrastructure.http.HttpTestData.order;
import static com.b2b.orders.infrastructure.http.HttpTestData.problemJson;
import static com.b2b.orders.infrastructure.http.HttpTestData.productJson;
import static com.b2b.orders.infrastructure.http.HttpTestData.settings;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.application.port.out.Enrichment;
import com.b2b.orders.application.port.out.ExternalDefinitiveException;
import com.b2b.orders.application.port.out.ExternalTarget;
import com.b2b.orders.application.port.out.ExternalTransientException;
import com.b2b.orders.domain.model.ClientStatus;
import com.b2b.orders.domain.model.ProductLookup;
import com.b2b.orders.domain.model.TaxCategory;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** RF-18..20, RF-23, RS-19: error matrix, attempts, Retry-After, partial responses and the order budget. */
class HttpEnrichmentAdapterTest {

    @RegisterExtension
    static WireMockExtension wiremock = WireMockExtension.newInstance().options(
            com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig().dynamicPort()).build();

    private HttpEnrichmentAdapter adapter;

    /**
     * The first request of a cold JVM (selector thread, default SSLContext) can take longer than the scaled-down read
     * timeout. That timeout is a genuine, counted attempt (root cause of a failure seen when this class ran first),
     * so the tests warm the JDK client up once instead of widening every timeout.
     */
    @org.junit.jupiter.api.BeforeAll
    static void warmUpJdkHttpClient() throws Exception {
        try (java.net.http.HttpClient warm = java.net.http.HttpClient.newHttpClient()) {
            warm.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(wiremock.baseUrl() + "/__admin/health"))
                    .timeout(Duration.ofSeconds(10)).build(), java.net.http.HttpResponse.BodyHandlers.discarding());
        }
    }

    @BeforeEach
    void setUp() {
        wiremock.resetAll();
        adapter = new HttpEnrichmentAdapter(settings(wiremock.baseUrl()), new PassThroughProductCache());
        stubClientOk();
    }

    @AfterEach
    void tearDown() {
        adapter.close();
    }

    private static void stubClientOk() {
        wiremock.stubFor(get(urlPathEqualTo("/clients/" + CLIENT_ID)).willReturn(json(
                clientJson(CLIENT_ID, "ACTIVE", "WHOLESALE", "GENERAL", "MX"))));
    }

    private static ResponseDefinitionBuilder json(String body) {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body);
    }

    private static ResponseDefinitionBuilder problem(int status, String code) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/problem+json")
                .withBody(problemJson(code, status));
    }

    private static MappingBuilder product(String id) {
        return get(urlPathEqualTo("/products/" + id)).withQueryParam("market", equalTo("MX"));
    }

    private static void stubProductOk(String id) {
        wiremock.stubFor(product(id).willReturn(json(productJson(id, "ACTIVE", "STANDARD"))));
    }

    private static int calls(String path) {
        return wiremock.findAll(getRequestedFor(urlPathEqualTo(path))).size();
    }

    @Test
    void should_return_the_client_and_every_product_with_correlation_headers() {
        stubProductOk("PRD-001");
        stubProductOk("PRD-008");

        Enrichment result = adapter.enrich(order("PRD-001", "PRD-008"));

        assertThat(result.client()).get().satisfies(client -> {
            assertThat(client.clientId()).isEqualTo(CLIENT_ID);
            assertThat(client.status()).isEqualTo(ClientStatus.ACTIVE);
        });
        assertThat(result.products()).containsOnlyKeys("PRD-001", "PRD-008");
        assertThat(result.products().get("PRD-001")).isInstanceOfSatisfying(ProductLookup.Found.class,
                found -> assertThat(found.product().taxCategory()).isEqualTo(TaxCategory.STANDARD));
        wiremock.verify(getRequestedFor(urlPathEqualTo("/products/PRD-001"))
                .withHeader("X-Correlation-Id", equalTo(EVENT_ID))
                .withHeader("X-Order-Id", equalTo(ORDER_ID)));
        wiremock.verify(getRequestedFor(urlPathEqualTo("/clients/" + CLIENT_ID))
                .withHeader("X-Correlation-Id", equalTo(EVENT_ID)));
    }

    @Test
    void should_report_an_unknown_client_and_business_404_products_without_retrying() {
        wiremock.stubFor(get(urlPathEqualTo("/clients/" + CLIENT_ID)).willReturn(problem(404, "CLIENT_NOT_FOUND")));
        wiremock.stubFor(product("PRD-404").willReturn(problem(404, "PRODUCT_NOT_FOUND")));
        wiremock.stubFor(product("PRD-MKT").willReturn(problem(404, "PRODUCT_NOT_AVAILABLE_IN_MARKET")));

        Enrichment result = adapter.enrich(order("PRD-404", "PRD-MKT"));

        assertThat(result.client()).isEmpty();
        assertThat(result.products().get("PRD-404")).isInstanceOf(ProductLookup.NotFound.class);
        assertThat(result.products().get("PRD-MKT")).isInstanceOf(ProductLookup.NotAvailableInMarket.class);
        assertThat(calls("/products/PRD-404")).isEqualTo(1);
        assertThat(calls("/clients/" + CLIENT_ID)).isEqualTo(1);
    }

    @Test
    void should_treat_a_404_without_the_contract_body_as_definitive_PRD_FAIL_404_RAW() {
        wiremock.stubFor(product("PRD-FAIL-404-RAW").willReturn(aResponse().withStatus(404)
                .withHeader("Content-Type", "text/plain; charset=utf-8").withBody("404 page not found")));

        assertThatThrownBy(() -> adapter.enrich(order("PRD-FAIL-404-RAW")))
                .isInstanceOfSatisfying(ExternalDefinitiveException.class,
                        e -> assertThat(e.target()).isEqualTo(ExternalTarget.PRODUCTS_API));
        assertThat(calls("/products/PRD-FAIL-404-RAW")).isEqualTo(1);
    }

    @Test
    void should_treat_a_404_with_an_unknown_or_foreign_code_as_definitive() {
        wiremock.stubFor(product("PRD-A").willReturn(problem(404, "SOMETHING_ELSE")));
        wiremock.stubFor(product("PRD-B").willReturn(problem(404, "CLIENT_NOT_FOUND")));
        wiremock.stubFor(product("PRD-C").willReturn(problem(404, "REQUEST_REJECTED")));

        assertThatThrownBy(() -> adapter.enrich(order("PRD-A"))).isInstanceOf(ExternalDefinitiveException.class);
        assertThatThrownBy(() -> adapter.enrich(order("PRD-B"))).isInstanceOf(ExternalDefinitiveException.class);
        assertThatThrownBy(() -> adapter.enrich(order("PRD-C"))).isInstanceOf(ExternalDefinitiveException.class);
        assertThat(calls("/products/PRD-C")).isEqualTo(1);
        wiremock.stubFor(get(urlPathEqualTo("/clients/" + CLIENT_ID))
                .willReturn(aResponse().withStatus(404).withHeader("Content-Type", "application/problem+json")));
        assertThatThrownBy(() -> adapter.enrich(order("PRD-A"))).isInstanceOf(ExternalDefinitiveException.class);
    }

    @Test
    void should_treat_a_400_from_the_clients_api_as_definitive_CLI_FAIL_400() {
        wiremock.stubFor(get(urlPathEqualTo("/clients/" + CLIENT_ID)).willReturn(problem(400, "INVALID_PARAMETER")));
        stubProductOk("PRD-001");

        assertThatThrownBy(() -> adapter.enrich(order("PRD-001")))
                .isInstanceOfSatisfying(ExternalDefinitiveException.class,
                        e -> assertThat(e.target()).isEqualTo(ExternalTarget.CLIENTS_API));
        assertThat(calls("/clients/" + CLIENT_ID)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 405, 418, 301, 302, 501})
    void should_treat_auth_redirect_other_4xx_and_unlisted_statuses_as_definitive(int status) {
        wiremock.stubFor(product("PRD-001").willReturn(aResponse().withStatus(status)
                .withHeader("Location", wiremock.baseUrl() + "/products/PRD-001")
                .withHeader("Content-Type", "application/problem+json").withBody(problemJson("REQUEST_REJECTED", status))));

        assertThatThrownBy(() -> adapter.enrich(order("PRD-001"))).isInstanceOf(ExternalDefinitiveException.class);
        assertThat(calls("/products/PRD-001")).isEqualTo(1);
    }

    @Test
    void should_treat_an_unknown_enum_value_as_definitive_PRD_FAIL_ENUM() {
        wiremock.stubFor(product("PRD-FAIL-ENUM").willReturn(json(productJson("PRD-FAIL-ENUM", "ACTIVE", "LUXURY"))));

        assertThatThrownBy(() -> adapter.enrich(order("PRD-FAIL-ENUM")))
                .isInstanceOf(ExternalDefinitiveException.class);
        assertThat(calls("/products/PRD-FAIL-ENUM")).isEqualTo(1);
    }

    @Test
    void should_treat_unknown_client_enums_and_a_mismatching_id_as_definitive() {
        stubProductOk("PRD-001");
        wiremock.stubFor(get(urlPathEqualTo("/clients/" + CLIENT_ID)).willReturn(json(
                clientJson(CLIENT_ID, "ACTIVE", "VIP", "GENERAL", "MX"))));
        assertThatThrownBy(() -> adapter.enrich(order("PRD-001"))).isInstanceOf(ExternalDefinitiveException.class);

        wiremock.stubFor(get(urlPathEqualTo("/clients/" + CLIENT_ID)).willReturn(json(
                clientJson("CLI-OTHER", "ACTIVE", "WHOLESALE", "GENERAL", "MX"))));
        assertThatThrownBy(() -> adapter.enrich(order("PRD-001"))).isInstanceOf(ExternalDefinitiveException.class);
    }

    @Test
    void should_treat_unreadable_wrong_typed_and_oversized_bodies_as_definitive() {
        wiremock.stubFor(product("PRD-A").willReturn(json("{not json")));
        wiremock.stubFor(product("PRD-B").willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/html").withBody(productJson("PRD-B", "ACTIVE", "STANDARD"))));
        wiremock.stubFor(product("PRD-C").willReturn(json("{\"productId\":\"PRD-C\",\"pad\":\"" + "x".repeat(8000) + "\"}")));
        wiremock.stubFor(product("PRD-D").willReturn(json("{\"productId\":\"PRD-D\",\"productId\":\"PRD-D\"}")));

        for (String id : new String[] {"PRD-A", "PRD-B", "PRD-C", "PRD-D"}) {
            assertThatThrownBy(() -> adapter.enrich(order(id))).isInstanceOf(ExternalDefinitiveException.class);
            assertThat(calls("/products/" + id)).isEqualTo(1);
        }
    }

    @Test
    void should_retry_a_503_three_times_then_report_a_transient_failure_PRD_FAIL_503() {
        wiremock.stubFor(product("PRD-FAIL-503").willReturn(problem(503, "SERVICE_UNAVAILABLE")
                .withHeader("Retry-After", "1")));

        assertThatThrownBy(() -> adapter.enrich(order("PRD-FAIL-503")))
                .isInstanceOfSatisfying(ExternalTransientException.class,
                        e -> assertThat(e.target()).isEqualTo(ExternalTarget.PRODUCTS_API));
        assertThat(calls("/products/PRD-FAIL-503")).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 502, 503, 504})
    void should_treat_each_transient_status_as_retryable(int status) {
        wiremock.stubFor(product("PRD-001").willReturn(aResponse().withStatus(status)));

        assertThatThrownBy(() -> adapter.enrich(order("PRD-001"))).isInstanceOf(ExternalTransientException.class);
        assertThat(calls("/products/PRD-001")).isEqualTo(3);
    }

    @Test
    void should_cap_Retry_After_and_count_each_wait_as_an_attempt_CLI_FAIL_429() {
        wiremock.stubFor(get(urlPathEqualTo("/clients/" + CLIENT_ID)).willReturn(problem(429, "RATE_LIMITED")
                .withHeader("Retry-After", "10")));
        stubProductOk("PRD-001");

        long start = System.nanoTime();
        assertThatThrownBy(() -> adapter.enrich(order("PRD-001"))).isInstanceOf(ExternalTransientException.class);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(calls("/clients/" + CLIENT_ID)).isEqualTo(3);
        assertThat(elapsed).isBetween(Duration.ofMillis(550), Duration.ofSeconds(3));
    }

    @Test
    void should_recover_when_a_later_attempt_succeeds() {
        wiremock.stubFor(product("PRD-001").inScenario("flaky").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503)).willSetStateTo("healed"));
        wiremock.stubFor(product("PRD-001").inScenario("flaky").whenScenarioStateIs("healed")
                .willReturn(json(productJson("PRD-001", "ACTIVE", "REDUCED"))));

        Enrichment result = adapter.enrich(order("PRD-001"));

        assertThat(result.products().get("PRD-001")).isInstanceOf(ProductLookup.Found.class);
        assertThat(calls("/products/PRD-001")).isEqualTo(2);
    }

    @Test
    void should_time_out_a_slow_answer_and_retry_PRD_SLOW() {
        wiremock.stubFor(product("PRD-SLOW").willReturn(json(productJson("PRD-SLOW", "ACTIVE", "STANDARD"))
                .withFixedDelay(1500)));

        assertThatThrownBy(() -> adapter.enrich(order("PRD-SLOW"))).isInstanceOf(ExternalTransientException.class);
        assertThat(calls("/products/PRD-SLOW")).isEqualTo(3);
    }

    @Test
    void should_report_a_transient_failure_when_the_connection_is_refused() {
        adapter.close();
        adapter = new HttpEnrichmentAdapter(settings("http://127.0.0.1:1"), new PassThroughProductCache());

        assertThatThrownBy(() -> adapter.enrich(order("PRD-001"))).isInstanceOf(ExternalTransientException.class);
    }

    @Test
    void should_fail_the_whole_order_when_one_product_fails_RF_23() {
        stubProductOk("PRD-001");
        wiremock.stubFor(product("PRD-002").willReturn(aResponse().withStatus(503)));
        stubProductOk("PRD-003");

        assertThatThrownBy(() -> adapter.enrich(order("PRD-001", "PRD-002", "PRD-003")))
                .isInstanceOf(ExternalTransientException.class);
    }

    @Test
    void should_stop_waiting_when_the_order_budget_cannot_cover_the_next_pause() {
        adapter.close();
        adapter = new HttpEnrichmentAdapter(new ExternalApiProperties(java.net.URI.create(wiremock.baseUrl()),
                java.net.URI.create(wiremock.baseUrl()), Duration.ofMillis(500), Duration.ofMillis(800), 3,
                Duration.ofMillis(20), 3, Duration.ofSeconds(2), Duration.ofMillis(500), 8, 4096), new PassThroughProductCache());
        wiremock.stubFor(product("PRD-001").willReturn(aResponse().withStatus(503).withHeader("Retry-After", "2")));

        long start = System.nanoTime();
        assertThatThrownBy(() -> adapter.enrich(order("PRD-001")))
                .isInstanceOfSatisfying(ExternalTransientException.class,
                        e -> assertThat(e.getMessage()).contains("budget"));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
        assertThat(calls("/products/PRD-001")).isEqualTo(1);
    }

    @Test
    void should_cancel_calls_still_running_when_another_one_fails() {
        wiremock.stubFor(product("PRD-SLOW").willReturn(json(productJson("PRD-SLOW", "ACTIVE", "STANDARD"))
                .withFixedDelay(2000)));
        wiremock.stubFor(get(urlPathEqualTo("/clients/" + CLIENT_ID)).willReturn(problem(400, "INVALID_PARAMETER")));

        long start = System.nanoTime();
        assertThatThrownBy(() -> adapter.enrich(order("PRD-SLOW"))).isInstanceOf(ExternalDefinitiveException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1500));
    }

    @Test
    void should_cut_a_call_still_in_flight_when_the_order_budget_expires() {
        adapter.close();
        adapter = new HttpEnrichmentAdapter(new ExternalApiProperties(java.net.URI.create(wiremock.baseUrl()),
                java.net.URI.create(wiremock.baseUrl()), Duration.ofMillis(500), Duration.ofSeconds(5), 3,
                Duration.ofMillis(20), 3, Duration.ofSeconds(2), Duration.ofMillis(600), 8, 4096), new PassThroughProductCache());
        wiremock.stubFor(product("PRD-001").willReturn(json(productJson("PRD-001", "ACTIVE", "STANDARD"))
                .withFixedDelay(4000)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> adapter.enrich(order("PRD-001"))).isInstanceOf(ExternalTransientException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1800));
        assertThat(calls("/products/PRD-001")).isEqualTo(1);
    }

    @Test
    void should_refuse_to_build_a_url_from_an_identifier_outside_the_contract_pattern() {
        assertThatThrownBy(() -> adapter.enrich(order("../admin"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(wiremock.getAllServeEvents().stream()
                .filter(e -> e.getRequest().getUrl().contains("admin"))).isEmpty();
    }

    @Test
    void should_report_an_interruption_as_infrastructure_so_the_message_is_redelivered_not_sent_to_the_dlt() {
        wiremock.stubFor(product("PRD-001").willReturn(json(productJson("PRD-001", "ACTIVE", "STANDARD"))
                .withFixedDelay(700)));
        Thread.currentThread().interrupt();

        try {
            assertThatThrownBy(() -> adapter.enrich(order("PRD-001")))
                    .isInstanceOf(com.b2b.orders.application.port.out.TransientInfrastructureException.class);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void should_call_the_products_api_once_for_the_same_product_and_market_while_cached() {
        adapter.close();
        adapter = new HttpEnrichmentAdapter(settings(wiremock.baseUrl()),
                new CaffeineProductCache(Duration.ofSeconds(60), 100, System::nanoTime));
        stubClientOk();
        wiremock.stubFor(product("PRD-001").willReturn(json(productJson("PRD-001", "ACTIVE", "STANDARD"))));

        adapter.enrich(order("PRD-001"));
        Enrichment second = adapter.enrich(order("PRD-001"));

        assertThat(second.products().get("PRD-001")).isInstanceOf(ProductLookup.Found.class);
        wiremock.verify(1, getRequestedFor(urlPathEqualTo("/products/PRD-001")));
    }

    @Test
    void should_not_cache_a_failed_product_call() {
        adapter.close();
        adapter = new HttpEnrichmentAdapter(settings(wiremock.baseUrl()),
                new CaffeineProductCache(Duration.ofSeconds(60), 100, System::nanoTime));
        stubClientOk();
        wiremock.stubFor(product("PRD-001").willReturn(aResponse().withStatus(500)));

        assertThatThrownBy(() -> adapter.enrich(order("PRD-001"))).isInstanceOf(ExternalTransientException.class);
        wiremock.resetMappings();
        stubClientOk();
        wiremock.stubFor(product("PRD-001").willReturn(json(productJson("PRD-001", "ACTIVE", "STANDARD"))));

        assertThat(adapter.enrich(order("PRD-001")).products().get("PRD-001")).isInstanceOf(ProductLookup.Found.class);
    }
}
