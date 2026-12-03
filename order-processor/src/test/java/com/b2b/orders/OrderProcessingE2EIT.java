package com.b2b.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.bson.Document;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Phase 3 verification: happy path and business rejection. The failure scenarios are in {@link OrderFailuresE2EIT}.
 */
@ExtendWith(OutputCaptureExtension.class)
class OrderProcessingE2EIT extends AbstractE2EIT {

    @Test
    void should_approve_a_valid_order_persist_it_and_publish_the_result() throws Exception {
        stubApis("CLI-99821", "ACTIVE");

        publish("ORD-MX-000147", event("ORD-MX-000147", "evt-approve-1", 1, "CLI-99821"));

        JsonNode result = resultFor("ORD-MX-000147");
        assertThat(result.get("status").asText()).isEqualTo("APPROVED");
        assertThat(result.get("sourceEventId").asText()).isEqualTo("evt-approve-1");
        assertThat(result.get("reason").isNull()).isTrue();
        JsonNode totals = result.get("totals");
        assertThat(totals.get("grossSubtotal").decimalValue()).isEqualByComparingTo("1836.00");
        assertThat(totals.get("discount").decimalValue()).isEqualByComparingTo("25.56");
        assertThat(totals.get("netSubtotal").decimalValue()).isEqualByComparingTo("1810.44");
        assertThat(totals.get("tax").decimalValue()).isEqualByComparingTo("289.67");
        assertThat(totals.get("grandTotal").decimalValue()).isEqualByComparingTo("2100.11");

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Document document = stored("ORD-MX-000147");
            assertThat(document.getString("status")).isEqualTo("APPROVED");
            assertThat(document.get("publication", Document.class).getString("status")).isEqualTo("PUBLISHED");
            assertThat(document.get("publication", Document.class).getString("eventId"))
                    .isEqualTo(result.get("eventId").asText());
            assertThat(document.get("trace", Document.class).getString("topic")).isEqualTo(CREATED);
        });
    }

    @Test
    void should_reject_an_order_of_a_blocked_client_without_totals() throws Exception {
        stubApis("CLI-BLOCKED", "BLOCKED");

        publish("ORD-MX-000148", event("ORD-MX-000148", "evt-reject-1", 1, "CLI-BLOCKED"));

        JsonNode result = resultFor("ORD-MX-000148");
        assertThat(result.get("status").asText()).isEqualTo("REJECTED");
        assertThat(result.get("totals").isNull()).isTrue();
        assertThat(result.get("reason").get("code").asText()).isEqualTo("CLIENT_BLOCKED");
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Document document = stored("ORD-MX-000148");
            assertThat(document.getString("status")).isEqualTo("REJECTED");
            assertThat(document.get("publication", Document.class).getString("status")).isEqualTo("PUBLISHED");
        });
    }

    @Test
    void should_log_each_transition_of_an_order_in_processing_order_with_its_context(CapturedOutput output)
            throws Exception {
        stubApis("CLI-99821", "ACTIVE");

        publish("ORD-MX-000149", event("ORD-MX-000149", "evt-log-1", 1, "CLI-99821"));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(eventsOf(output, "ORD-MX-000149"))
                .extracting(line -> line.get("event").asText()).filteredOn(event -> !"EXTERNAL_CALL".equals(event))
                .containsExactly("RECEIVED", "ENRICHED", "DECIDED", "PERSISTED", "PUBLISHED"));
        List<JsonNode> lines = eventsOf(output, "ORD-MX-000149").stream()
                .filter(line -> !"EXTERNAL_CALL".equals(line.get("event").asText())).toList();
        assertThat(lines).allSatisfy(line -> {
            assertThat(line.get("eventId").asText()).isEqualTo("evt-log-1");
            assertThat(line.get("correlationId").asText()).isEqualTo("evt-log-1");
            assertThat(line.get("partition").asText()).isEqualTo("0");
            assertThat(line.get("offset").asText()).isNotBlank();
            assertThat(line.toString()).doesNotContain("Distribuidora").doesNotContain("CLI-99821");
        });
        assertThat(lines.get(2).get("message").asText()).isEqualTo("decision status=APPROVED");
        assertThat(lines).allSatisfy(line -> {
            assertThat(line.get("topic").asText()).isEqualTo(CREATED);
            assertThat(line.get("service").asText()).isEqualTo("order-processor");
            assertThat(line.get("level").asText()).isNotBlank();
            assertThat(line.get("timestamp").asText()).isNotBlank();
        });
    }

    @Test
    void should_log_every_external_call_with_target_status_attempt_and_duration_and_nothing_sensitive(
            CapturedOutput output) throws Exception {
        stubApis("CLI-99821", "ACTIVE");

        publish("ORD-MX-000150", event("ORD-MX-000150", "evt-log-2", 1, "CLI-99821"));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(eventsOf(output, "ORD-MX-000150"))
                .extracting(line -> line.get("event").asText()).contains("PUBLISHED"));
        List<JsonNode> calls = eventsOf(output, "ORD-MX-000150").stream()
                .filter(line -> "EXTERNAL_CALL".equals(line.get("event").asText())).toList();
        assertThat(calls).hasSize(3).allSatisfy(call -> assertThat(call.get("message").asText())
                .matches("external call target=(CLIENTS_API|PRODUCTS_API) attempt=1 status=200 durationMs=[0-9]+"));
        assertThat(output.getAll()).doesNotContain("Distribuidora").doesNotContain("mongodb://")
                .doesNotContain(MONGO.getConnectionString()).doesNotContain("\"unitPrice\"")
                .doesNotContain("at com.b2b.orders");
    }

    private static List<JsonNode> eventsOf(CapturedOutput output, String orderId) {
        ObjectMapper mapper = new ObjectMapper();
        return Arrays.stream(output.getOut().split("\\R"))
                .filter(line -> line.startsWith("{") && line.contains("\"orderId\":\"" + orderId + "\""))
                .map(line -> {
                    try {
                        return mapper.readTree(line);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                })
                .filter(line -> line.has("event"))
                .toList();
    }
}
