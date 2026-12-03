package com.b2b.orders.domain.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class OrderValidatorTest {

    private final OrderValidator validator = new OrderValidator();

    private static ItemDraft item(String productId, String quantity, String unitPrice) {
        return new ItemDraft(productId, new BigDecimal(quantity), new BigDecimal(unitPrice));
    }

    private static OrderDraft valid() {
        return new OrderDraft("01J8ZP6M5E4RH0K7Y2N9A3TQWX", 1L, "ORD-MX-000147", "MX", "MXN", "CLI-99821", "C1",
                List.of(item("PRD-001", "24", "35.5"), item("PRD-008", "12", "82.0")));
    }

    private static OrderDraft withItems(List<ItemDraft> items) {
        OrderDraft v = valid();
        return new OrderDraft(v.eventId(), v.eventVersion(), v.orderId(), v.market(), v.currency(), v.clientId(),
                v.channel(), items);
    }

    private static OrderDraft copy(OrderDraft d, String eventId, Long version, String orderId, String market,
            String currency, String clientId, String channel) {
        return new OrderDraft(eventId, version, orderId, market, currency, clientId, channel, d.items());
    }

    private void assertSingleError(OrderDraft draft, ValidationErrorCode code, String field) {
        assertThatThrownBy(() -> validator.validate(draft))
                .isInstanceOfSatisfying(InvalidOrderException.class,
                        e -> assertThat(e.errors()).containsExactly(new ValidationError(code, field)));
    }

    @Test
    void should_build_the_order_when_the_draft_is_valid() {
        Order order = validator.validate(valid());

        assertThat(order.market()).isEqualTo(Market.MX);
        assertThat(order.currency()).isEqualTo(Currency.MXN);
        assertThat(order.eventVersion()).isEqualTo(1L);
        assertThat(order.items()).hasSize(2);
        assertThat(order.items().get(0).quantity()).isEqualTo(24);
        assertThat(order.items().get(1).unitPrice()).isEqualTo(new BigDecimal("82.00"));
    }

    @Test
    void should_accept_a_draft_without_channel() {
        OrderDraft v = valid();
        assertThat(validator.validate(copy(v, v.eventId(), 1L, v.orderId(), "MX", "MXN", v.clientId(), null)).channel())
                .isNull();
    }

    static List<Arguments> missingFields() {
        OrderDraft v = valid();
        return List.of(
                Arguments.of(copy(v, null, 1L, v.orderId(), "MX", "MXN", v.clientId(), "C1"), "eventId"),
                Arguments.of(copy(v, v.eventId(), null, v.orderId(), "MX", "MXN", v.clientId(), "C1"), "eventVersion"),
                Arguments.of(copy(v, v.eventId(), 1L, null, "MX", "MXN", v.clientId(), "C1"), "orderId"),
                Arguments.of(copy(v, v.eventId(), 1L, v.orderId(), null, "MXN", v.clientId(), "C1"), "market"),
                Arguments.of(copy(v, v.eventId(), 1L, v.orderId(), "MX", null, v.clientId(), "C1"), "currency"),
                Arguments.of(copy(v, v.eventId(), 1L, v.orderId(), "MX", "MXN", null, "C1"), "clientId"),
                Arguments.of(withItems(null), "items"));
    }

    @ParameterizedTest
    @MethodSource("missingFields")
    void should_reject_when_a_required_field_is_missing(OrderDraft draft, String field) {
        assertSingleError(draft, ValidationErrorCode.REQUIRED_FIELD_MISSING, field);
    }

    @Test
    void should_reject_when_items_is_empty() {
        assertSingleError(withItems(List.of()), ValidationErrorCode.ITEMS_EMPTY, "items");
    }

    @Test
    void should_reject_when_there_are_more_than_100_items() {
        List<ItemDraft> items = IntStream.rangeClosed(1, 101).mapToObj(i -> item("P" + i, "1", "1")).toList();
        assertSingleError(withItems(items), ValidationErrorCode.TOO_MANY_ITEMS, "items");
    }

    @Test
    void should_accept_exactly_100_items() {
        List<ItemDraft> items = IntStream.rangeClosed(1, 100).mapToObj(i -> item("P" + i, "1", "1")).toList();
        assertThat(validator.validate(withItems(items)).items()).hasSize(100);
    }

    @Test
    void should_reject_when_a_product_id_is_repeated() {
        assertSingleError(withItems(List.of(item("PRD-001", "1", "1"), item("PRD-001", "2", "2"))),
                ValidationErrorCode.DUPLICATE_PRODUCT_ID, "items[1].productId");
    }

    @Test
    void should_treat_product_ids_as_case_sensitive() {
        assertThat(validator.validate(withItems(List.of(item("PRD-001", "1", "1"), item("prd-001", "1", "1")))).items())
                .hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "24.5", "0.4"})
    void should_reject_when_quantity_is_not_a_positive_integer(String quantity) {
        assertSingleError(withItems(List.of(item("PRD-001", quantity, "1"))), ValidationErrorCode.INVALID_QUANTITY,
                "items[0].quantity");
    }

    @ParameterizedTest
    @ValueSource(strings = {"24.0", "2.4E1", "1000000"})
    void should_accept_integral_quantities_up_to_the_cap(String quantity) {
        assertThat(validator.validate(withItems(List.of(item("PRD-001", quantity, "1")))).items()).hasSize(1);
    }

    @Test
    void should_reject_when_quantity_exceeds_the_cap() {
        assertSingleError(withItems(List.of(item("PRD-001", "1000001", "1"))),
                ValidationErrorCode.QUANTITY_OUT_OF_BOUNDS, "items[0].quantity");
    }

    @Test
    void should_reject_when_unit_price_is_negative() {
        assertSingleError(withItems(List.of(item("PRD-001", "1", "-0.01"))), ValidationErrorCode.NEGATIVE_UNIT_PRICE,
                "items[0].unitPrice");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.0", "0.01", "82.000", "1E+9", "1000000000.00"})
    void should_accept_unit_prices_with_at_most_two_significant_decimals(String price) {
        assertThat(validator.validate(withItems(List.of(item("PRD-001", "1", price)))).items().get(0).unitPrice().scale())
                .isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.004", "1.005", "0.001"})
    void should_reject_when_unit_price_has_more_than_two_decimals(String price) {
        assertSingleError(withItems(List.of(item("PRD-001", "1", price))), ValidationErrorCode.UNIT_PRICE_SCALE_EXCEEDED,
                "items[0].unitPrice");
    }

    @Test
    void should_reject_when_unit_price_exceeds_the_cap() {
        assertSingleError(withItems(List.of(item("PRD-001", "1", "1000000000.01"))),
                ValidationErrorCode.UNIT_PRICE_OUT_OF_BOUNDS, "items[0].unitPrice");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1e999999999", "1e-999999999", "1234567890123456789012345678901234567890"})
    void should_reject_oversized_numbers_before_operating_on_them(String number) {
        assertSingleError(withItems(List.of(item("PRD-001", "1", number))), ValidationErrorCode.NUMBER_OUT_OF_RANGE,
                "items[0].unitPrice");
        assertSingleError(withItems(List.of(item("PRD-001", number, "1"))), ValidationErrorCode.NUMBER_OUT_OF_RANGE,
                "items[0].quantity");
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, 2147483648L})
    void should_reject_when_event_version_is_out_of_range(long version) {
        OrderDraft v = valid();
        assertSingleError(copy(v, v.eventId(), version, v.orderId(), "MX", "MXN", v.clientId(), "C1"),
                ValidationErrorCode.INVALID_EVENT_VERSION, "eventVersion");
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2147483647L})
    void should_accept_event_version_bounds(long version) {
        OrderDraft v = valid();
        assertThat(validator.validate(copy(v, v.eventId(), version, v.orderId(), "MX", "MXN", v.clientId(), "C1"))
                .eventVersion()).isEqualTo(version);
    }

    @ParameterizedTest
    @ValueSource(strings = {"AR", "mx", ""})
    void should_reject_when_the_market_is_not_supported(String market) {
        OrderDraft v = valid();
        assertSingleError(copy(v, v.eventId(), 1L, v.orderId(), market, "MXN", v.clientId(), "C1"),
                ValidationErrorCode.UNSUPPORTED_MARKET, "market");
    }

    @ParameterizedTest
    @ValueSource(strings = {"COP", "PEN"})
    void should_reject_when_the_currency_does_not_match_the_market(String currency) {
        OrderDraft v = valid();
        assertSingleError(copy(v, v.eventId(), 1L, v.orderId(), "MX", currency, v.clientId(), "C1"),
                ValidationErrorCode.CURRENCY_MARKET_MISMATCH, "currency");
    }

    @ParameterizedTest
    @ValueSource(strings = {"USD", "mxn", ""})
    void should_reject_an_unknown_currency_even_when_the_market_is_invalid(String currency) {
        OrderDraft v = valid();
        assertSingleError(copy(v, v.eventId(), 1L, v.orderId(), "MX", currency, v.clientId(), "C1"),
                ValidationErrorCode.UNSUPPORTED_CURRENCY, "currency");
        assertThatThrownBy(() -> validator.validate(copy(v, v.eventId(), 1L, v.orderId(), "XX", currency, v.clientId(), "C1")))
                .isInstanceOfSatisfying(InvalidOrderException.class, e -> assertThat(e.errors())
                        .contains(new ValidationError(ValidationErrorCode.UNSUPPORTED_CURRENCY, "currency")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ORD 1", "ORD\r\n1", "ORD-1\n", "", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", "ORD/1"})
    void should_reject_identifiers_outside_the_allowed_pattern(String id) {
        OrderDraft v = valid();
        assertSingleError(copy(v, id, 1L, v.orderId(), "MX", "MXN", v.clientId(), "C1"),
                ValidationErrorCode.INVALID_IDENTIFIER, "eventId");
        assertSingleError(copy(v, v.eventId(), 1L, id, "MX", "MXN", v.clientId(), "C1"),
                ValidationErrorCode.INVALID_IDENTIFIER, "orderId");
        assertSingleError(copy(v, v.eventId(), 1L, v.orderId(), "MX", "MXN", id, "C1"),
                ValidationErrorCode.INVALID_IDENTIFIER, "clientId");
    }

    @Test
    void should_reject_a_channel_with_control_characters() {
        OrderDraft v = valid();
        assertSingleError(copy(v, v.eventId(), 1L, v.orderId(), "MX", "MXN", v.clientId(), "C1\r\nX"),
                ValidationErrorCode.INVALID_IDENTIFIER, "channel");
    }

    @Test
    void should_collect_every_violation_without_echoing_values() {
        OrderDraft v = valid();
        OrderDraft draft = new OrderDraft(v.eventId(), 0L, v.orderId(), "XX", "MXN", v.clientId(), null,
                List.of(item("PRD-001", "0", "1"), item("PRD-001", "1", "-1")));

        assertThatThrownBy(() -> validator.validate(draft)).isInstanceOfSatisfying(InvalidOrderException.class, e -> {
            List<ValidationErrorCode> codes = new ArrayList<>(e.errors().stream().map(ValidationError::code).toList());
            assertThat(codes).containsExactlyInAnyOrder(ValidationErrorCode.INVALID_EVENT_VERSION,
                    ValidationErrorCode.UNSUPPORTED_MARKET, ValidationErrorCode.INVALID_QUANTITY,
                    ValidationErrorCode.DUPLICATE_PRODUCT_ID, ValidationErrorCode.NEGATIVE_UNIT_PRICE);
            assertThat(e.getMessage()).doesNotContain("XX");
        });
    }

    @Test
    void should_carry_occurredAt_when_present_and_valid() {
        OrderDraft v = valid();
        OrderDraft draft = new OrderDraft(v.eventId(), v.eventVersion(), v.orderId(), v.market(), v.currency(),
                v.clientId(), v.channel(), v.items(), "2026-09-18T15:42:10Z");

        assertThat(new OrderValidator().validate(draft).occurredAt())
                .contains(java.time.Instant.parse("2026-09-18T15:42:10Z"));
        assertThat(new OrderValidator().validate(valid()).occurredAt()).isEmpty();
    }

    @Test
    void should_reject_an_occurredAt_that_is_not_an_iso_instant() {
        OrderDraft v = valid();
        OrderDraft draft = new OrderDraft(v.eventId(), v.eventVersion(), v.orderId(), v.market(), v.currency(),
                v.clientId(), v.channel(), v.items(), "yesterday");

        assertThatThrownBy(() -> new OrderValidator().validate(draft))
                .isInstanceOfSatisfying(InvalidOrderException.class, e -> assertThat(e.errors())
                        .containsExactly(new ValidationError(ValidationErrorCode.INVALID_TIMESTAMP, "occurredAt")));
    }
}
