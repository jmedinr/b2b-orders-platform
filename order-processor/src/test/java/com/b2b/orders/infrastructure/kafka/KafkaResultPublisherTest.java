package com.b2b.orders.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.domain.event.OrderResultEvent;
import com.b2b.orders.infrastructure.persistence.ResultFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The JSON of orders.processed.v1 (contracts/events): required fields, exact decimals, null totals/reason. */
class KafkaResultPublisherTest {

    private static String json(OrderResultEvent event) {
        return new String(KafkaResultPublisher.serialize(event), StandardCharsets.UTF_8);
    }

    @Test
    void should_serialize_an_approved_result_with_plain_two_decimal_amounts_and_a_null_reason() throws Exception {
        String json = json(OrderResultEvent.from(ResultFixtures.approved("ORD-1", "evt-1", 2)));
        JsonNode tree = new ObjectMapper().readTree(json);

        assertThat(tree.fieldNames()).toIterable().containsExactlyInAnyOrder("eventId", "eventVersion", "occurredAt",
                "sourceEventId", "orderId", "clientId", "status", "market", "currency", "totals", "reason");
        assertThat(tree.get("status").asText()).isEqualTo("APPROVED");
        assertThat(tree.get("eventId").asText()).isEqualTo("out-evt-1");
        assertThat(tree.get("sourceEventId").asText()).isEqualTo("evt-1");
        assertThat(tree.get("eventVersion").asInt()).isEqualTo(2);
        assertThat(tree.get("occurredAt").asText()).isEqualTo("2026-09-18T15:42:10.947Z");
        assertThat(tree.get("reason").isNull()).isTrue();
        assertThat(json).contains("\"grossSubtotal\":852.00", "\"discount\":25.56", "\"grandTotal\":958.67");
    }

    @Test
    void should_serialize_a_rejected_result_with_null_totals_and_the_reason() throws Exception {
        JsonNode tree = new ObjectMapper()
                .readTree(json(OrderResultEvent.from(ResultFixtures.rejected("ORD-1", "evt-1", 1))));

        assertThat(tree.get("totals").isNull()).isTrue();
        assertThat(tree.get("reason").get("code").asText()).isEqualTo("CLIENT_BLOCKED");
        assertThat(tree.get("status").asText()).isEqualTo("REJECTED");
    }

    @Test
    void should_be_identical_when_serialized_twice_so_a_republication_is_a_true_duplicate() {
        OrderResultEvent event = OrderResultEvent.from(ResultFixtures.approved("ORD-1", "evt-1", 1));

        assertThat(KafkaResultPublisher.serialize(event)).isEqualTo(KafkaResultPublisher.serialize(event));
    }
}
