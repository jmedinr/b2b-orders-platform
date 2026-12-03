package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.application.port.in.ProcessingOutcome;
import com.b2b.orders.application.port.out.IdGeneratorPort;
import com.b2b.orders.domain.model.MessageTrace;
import com.b2b.orders.domain.validation.InvalidOrderException;
import com.b2b.orders.domain.validation.OrderDraft;
import com.b2b.orders.infrastructure.observability.EventLog;
import com.b2b.orders.infrastructure.observability.LogEvents;
import com.b2b.orders.infrastructure.observability.MdcKeys;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;

/**
 * Consumes {@code orders.created.v1} as bytes and parses it itself, so the original is available for the DLT even when
 * the JSON is invalid. It returns normally for every handled result (approved, rejected, duplicate, stale, sent to the
 * DLT), which lets the container commit the offset (AckMode.RECORD). Anything it lets escape is an infrastructure or
 * unexpected failure and goes to {@link KafkaErrorHandling}.
 */
public class OrderCreatedListener {

    private static final Logger LOG = LoggerFactory.getLogger(OrderCreatedListener.class);

    private final ProcessOrderUseCase useCase;
    private final OrderCreatedParser parser;
    private final DeadLetterPublisher deadLetters;
    private final IdGeneratorPort ids;
    private final int maxPayloadBytes;

    OrderCreatedListener(ProcessOrderUseCase useCase, OrderCreatedParser parser, DeadLetterPublisher deadLetters,
            IdGeneratorPort ids, int maxPayloadBytes) {
        this.maxPayloadBytes = maxPayloadBytes;
        this.useCase = useCase;
        this.parser = parser;
        this.deadLetters = deadLetters;
        this.ids = ids;
    }

    @KafkaListener(id = "order-created", idIsGroup = false, topics = "${order-processor.kafka.created-topic}",
            containerFactory = KafkaConstants.CONTAINER_FACTORY, autoStartup = "${order-processor.kafka.listener-auto-startup}")
    public void onMessage(ConsumerRecord<byte[], byte[]> record) {
        String correlationId = ids.newEventId();
        MDC.put(MdcKeys.TOPIC, record.topic());
        MDC.put(MdcKeys.PARTITION, Integer.toString(record.partition()));
        MDC.put(MdcKeys.OFFSET, Long.toString(record.offset()));
        MDC.put(MdcKeys.CORRELATION_ID, correlationId);
        try {
            handle(record, correlationId);
        } finally {
            MDC.clear();
        }
    }

    private void handle(ConsumerRecord<byte[], byte[]> record, String generatedCorrelationId) {
        if (record.value() != null && record.value().length > maxPayloadBytes) {
            received();
            invalid(record, "PAYLOAD_TOO_LARGE", Optional.empty(), Optional.empty(), generatedCorrelationId);
            return;
        }
        OrderDraft draft;
        try {
            draft = parser.parse(record.value());
        } catch (MalformedMessageException e) {
            received();
            invalid(record, "MALFORMED_MESSAGE", Optional.empty(), Optional.empty(), generatedCorrelationId);
            return;
        }
        Optional<String> orderId = SafeIds.of(draft.orderId());
        Optional<String> eventId = SafeIds.of(draft.eventId());
        orderId.ifPresent(id -> MDC.put(MdcKeys.ORDER_ID, id));
        eventId.ifPresent(id -> {
            MDC.put(MdcKeys.EVENT_ID, id);
            MDC.put(MdcKeys.CORRELATION_ID, id);
        });
        String correlationId = eventId.orElse(generatedCorrelationId);
        received();
        if (!keyIsAcceptable(record, draft)) {
            invalid(record, "KEY_DOES_NOT_MATCH_ORDER_ID", orderId, eventId, correlationId);
            return;
        }
        try {
            route(record, useCase.process(draft, traceOf(record, correlationId)), orderId, eventId, correlationId);
        } catch (InvalidOrderException e) {
            invalid(record, reasonOf(e), orderId, eventId, correlationId);
        }
    }

    private static MessageTrace traceOf(ConsumerRecord<byte[], byte[]> record, String correlationId) {
        return new MessageTrace(correlationId, record.topic(), record.partition(), record.offset());
    }

    /** Logged once the identifiers are known, so the line already carries orderId and eventId in the MDC. */
    private static void received() {
        EventLog.info(LOG, LogEvents.RECEIVED, "order event received");
    }

    private boolean keyIsAcceptable(ConsumerRecord<byte[], byte[]> record, OrderDraft draft) {
        if (record.key() == null) {
            EventLog.warn(LOG, LogEvents.NULL_KEY, "message without key accepted; the producer should key by orderId");
            return true;
        }
        return new String(record.key(), StandardCharsets.UTF_8).equals(draft.orderId());
    }

    private void route(ConsumerRecord<byte[], byte[]> record, ProcessingOutcome outcome, Optional<String> orderId,
            Optional<String> eventId, String correlationId) {
        switch (outcome) {
            case ProcessingOutcome.Approved approved -> { }
            case ProcessingOutcome.Rejected rejected -> { }
            case ProcessingOutcome.Duplicate duplicate -> EventLog.info(LOG, LogEvents.DUPLICATE, "same event already processed");
            case ProcessingOutcome.Stale stale -> EventLog.info(LOG, LogEvents.STALE, "a newer version is already stored");
            case ProcessingOutcome.VersionConflict conflict -> {
                EventLog.warn(LOG, LogEvents.VERSION_CONFLICT, "same orderId and eventVersion with another eventId");
                send(record, DltCategory.VERSION_CONFLICT, "SAME_VERSION_DIFFERENT_EVENT_ID", orderId, eventId,
                        correlationId);
            }
            case ProcessingOutcome.TechnicalFailure failure -> {
                send(record, DltCategory.from(failure.category()), failure.summary(), orderId, eventId, correlationId);
            }
        }
    }

    private void invalid(ConsumerRecord<byte[], byte[]> record, String reason, Optional<String> orderId,
            Optional<String> eventId, String correlationId) {
        EventLog.warn(LOG, LogEvents.INVALID, "message breaks the input contract reason={}", reason);
        send(record, DltCategory.VALIDATION_ERROR, reason, orderId, eventId, correlationId);
    }

    private void send(ConsumerRecord<byte[], byte[]> record, DltCategory category, String reason,
            Optional<String> orderId, Optional<String> eventId, String correlationId) {
        deadLetters.send(record, new DeadLetterFailure(category, reason, DeliveryAttempt.of(record), orderId,
                eventId, correlationId));
    }

    private static String reasonOf(InvalidOrderException e) {
        return e.errors().stream().map(error -> error.code() + ":" + error.field()).collect(Collectors.joining(","));
    }
}
