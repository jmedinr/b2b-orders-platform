package com.b2b.orders.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.domain.validation.InvalidOrderException;
import com.b2b.orders.domain.validation.OrderDraft;
import com.b2b.orders.domain.validation.OrderValidator;
import com.b2b.orders.domain.validation.ValidationErrorCode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** RS-03a, RS-20, CA-02, CA-07, T-05, T-25, T-26: the parser never lets a hostile payload reach the domain unchecked. */
class OrderCreatedParserTest {

    private static final String VALID = """
            {"eventId":"01J8ZP6M5E4RH0K7Y2N9A3TQWX","eventVersion":1,"occurredAt":"2026-09-18T15:42:10Z",
             "orderId":"ORD-MX-000147","market":"MX","currency":"MXN","clientId":"CLI-99821","channel":"C1",
             "items":[{"productId":"PRD-001","quantity":24,"unitPrice":35.5},{"productId":"PRD-008","quantity":12,"unitPrice":82.0}]}
            """;

    private final OrderCreatedParser parser = new OrderCreatedParser();

    private static byte[] bytes(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static String withItem(String item) {
        return "{\"eventId\":\"e1\",\"eventVersion\":1,\"orderId\":\"O1\",\"market\":\"MX\",\"currency\":\"MXN\","
                + "\"clientId\":\"C1\",\"items\":[" + item + "]}";
    }

    @Test
    void should_parse_a_valid_event_keeping_decimals_exact_and_ignoring_unknown_fields() {
        OrderDraft draft = parser.parse(bytes(VALID));

        assertThat(draft.eventId()).isEqualTo("01J8ZP6M5E4RH0K7Y2N9A3TQWX");
        assertThat(draft.eventVersion()).isEqualTo(1L);
        assertThat(draft.occurredAt()).isEqualTo("2026-09-18T15:42:10Z");
        assertThat(draft.items()).hasSize(2);
        assertThat(draft.items().get(0).quantity()).isEqualByComparingTo("24");
        assertThat(draft.items().get(0).unitPrice()).isEqualTo(new BigDecimal("35.5"));
        assertThat(draft.items().get(1).unitPrice()).isEqualTo(new BigDecimal("82.0"));
        new OrderValidator().validate(draft);
    }

    @Test
    void should_hand_an_exponent_bomb_to_the_validator_which_rejects_it_quickly() {
        OrderDraft draft = parser.parse(bytes(withItem("{\"productId\":\"P1\",\"quantity\":1,\"unitPrice\":1e999999999}")));

        org.junit.jupiter.api.Assertions.assertTimeout(Duration.ofMillis(500), () ->
                assertThatThrownBy(() -> new OrderValidator().validate(draft))
                        .isInstanceOfSatisfying(InvalidOrderException.class, e -> assertThat(e.errors())
                                .extracting(error -> error.code())
                                .contains(ValidationErrorCode.NUMBER_OUT_OF_RANGE)));
    }

    @Test
    void should_reject_numbers_longer_than_the_limit() {
        String forty = "1".repeat(40);

        assertThatThrownBy(() -> parser.parse(bytes(withItem("{\"productId\":\"P1\",\"quantity\":" + forty + "}"))))
                .isInstanceOf(MalformedMessageException.class);
    }

    @Test
    void should_reject_deep_nesting_duplicate_keys_trailing_tokens_and_non_objects() {
        String deep = "[".repeat(100) + "]".repeat(100);
        assertThatThrownBy(() -> parser.parse(bytes("{\"eventId\":\"e\",\"items\":" + deep + "}")))
                .isInstanceOf(MalformedMessageException.class);
        assertThatThrownBy(() -> parser.parse(bytes(withItem("{\"productId\":\"P1\",\"unitPrice\":100,\"unitPrice\":0}"))))
                .isInstanceOf(MalformedMessageException.class);
        assertThatThrownBy(() -> parser.parse(bytes(VALID + "{}"))).isInstanceOf(MalformedMessageException.class);
        for (String notAnObject : new String[] {"[]", "\"x\"", "null", "42", "", "{not json"}) {
            assertThatThrownBy(() -> parser.parse(bytes(notAnObject))).isInstanceOf(MalformedMessageException.class);
        }
        assertThatThrownBy(() -> parser.parse(null)).isInstanceOf(MalformedMessageException.class);
    }

    @Test
    void should_reject_oversized_strings_and_scalar_coercion() {
        String longId = "A".repeat(2_000);
        assertThatThrownBy(() -> parser.parse(bytes("{\"eventId\":\"" + longId + "\"}")))
                .isInstanceOf(MalformedMessageException.class);
        assertThatThrownBy(() -> parser.parse(bytes("{\"eventId\":123}"))).isInstanceOf(MalformedMessageException.class);
        assertThatThrownBy(() -> parser.parse(bytes("{\"eventVersion\":\"1\"}")))
                .isInstanceOf(MalformedMessageException.class);
        assertThatThrownBy(() -> parser.parse(bytes("{\"eventVersion\":1.5}")))
                .isInstanceOf(MalformedMessageException.class);
    }

    @Test
    void should_ignore_type_hints_from_the_wire() {
        OrderDraft draft = parser.parse(bytes("{\"@class\":\"java.lang.Runtime\",\"__TypeId__\":\"x\",\"eventId\":\"e1\"}"));

        assertThat(draft.eventId()).isEqualTo("e1");
    }

    @Test
    void should_turn_a_null_item_into_an_empty_draft_the_validator_reports() {
        OrderDraft draft = parser.parse(bytes(withItem("null")));

        assertThatThrownBy(() -> new OrderValidator().validate(draft)).isInstanceOf(InvalidOrderException.class);
    }

    @Test
    void should_not_echo_the_payload_in_the_failure_message() {
        assertThatThrownBy(() -> parser.parse(bytes("{\"secret\":\"top-secret-value\"")))
                .isInstanceOfSatisfying(MalformedMessageException.class,
                        e -> assertThat(e.getMessage()).doesNotContain("top-secret-value"));
    }
}
