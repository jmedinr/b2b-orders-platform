package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.domain.validation.ItemDraft;
import com.b2b.orders.domain.validation.OrderDraft;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Bytes to a fixed DTO with no type information from the wire (RS-20) and the parser limits of RS-03a: nesting,
 * number length and string length are bounded, numbers are {@code BigDecimal} (never double), duplicate keys and
 * trailing tokens are errors, and scalars are not coerced (a number is not a string). The result is the draft the
 * domain validator checks; whether the values are acceptable is not decided here.
 */
final class OrderCreatedParser {

    private static final int MAX_NESTING = 20;
    private static final int MAX_NUMBER_LENGTH = 30;
    private static final int MAX_STRING_LENGTH = 1_000;

    private static final JsonMapper MAPPER = JsonMapper.builder(JsonFactory.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(MAX_NESTING)
                            .maxNumberLength(MAX_NUMBER_LENGTH)
                            .maxStringLength(MAX_STRING_LENGTH)
                            .build())
                    .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();

    OrderDraft parse(byte[] payload) {
        if (payload == null || payload.length == 0) {
            throw new MalformedMessageException("empty message", null);
        }
        try {
            OrderCreatedMessage message = MAPPER.readValue(payload, OrderCreatedMessage.class);
            if (message == null) {
                throw new MalformedMessageException("message is not a JSON object", null);
            }
            return toDraft(message);
        } catch (IOException e) {
            // The cause stays for diagnosis; the message never echoes the payload (it may hold business data).
            throw new MalformedMessageException("message is not valid orders.created.v1 JSON", e);
        }
    }

    /** Best-effort read used only to label a DLT message: any failure just means "unknown". */
    Optional<OrderDraft> tryParse(byte[] payload) {
        try {
            return Optional.of(parse(payload));
        } catch (MalformedMessageException e) {
            return Optional.empty();
        }
    }

    private static OrderDraft toDraft(OrderCreatedMessage message) {
        List<ItemDraft> items = message.items() == null
                ? null
                : message.items().stream()
                        .map(item -> item == null
                                ? new ItemDraft(null, null, null)
                                : new ItemDraft(item.productId(), item.quantity(), item.unitPrice()))
                        .toList();
        return new OrderDraft(message.eventId(), message.eventVersion(), message.orderId(), message.market(),
                message.currency(), message.clientId(), message.channel(), items, message.occurredAt());
    }
}
