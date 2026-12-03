package com.b2b.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import org.bson.Document;
import org.junit.jupiter.api.Test;

/**
 * Phase 3 verification: happy path and business rejection. The failure scenarios are in {@link OrderFailuresE2EIT}.
 */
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
}
