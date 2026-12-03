package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.infrastructure.observability.EventLog;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * The only writer of {@code orders.processing.dlt} (contracts/README.md): original bytes untouched, the headers of the
 * contract and nothing else. Incoming headers are never copied (RS-20) and the reason is a short fixed text, so no
 * stack trace, secret or personal data leaves through the DLT.
 */
class DeadLetterPublisher {

    static final String HEADER_ORIGINAL_TOPIC = "x-original-topic";
    static final String HEADER_ORIGINAL_PARTITION = "x-original-partition";
    static final String HEADER_ORIGINAL_OFFSET = "x-original-offset";
    static final String HEADER_ORDER_ID = "x-order-id";
    static final String HEADER_EVENT_ID = "x-event-id";
    static final String HEADER_CATEGORY = "x-error-category";
    static final String HEADER_REASON = "x-error-reason";
    static final String HEADER_ATTEMPTS = "x-attempts";
    static final String HEADER_FAILED_AT = "x-failed-at";
    static final String HEADER_COMPONENT = "x-component";
    static final String HEADER_CORRELATION_ID = "x-correlation-id";
    static final String COMPONENT = "order-processor";
    static final int MAX_REASON_LENGTH = 512;

    private static final Logger LOG = LoggerFactory.getLogger(DeadLetterPublisher.class);

    private final KafkaTemplate<String, byte[]> template;
    private final OrderKafkaProperties properties;
    private final Clock clock;

    DeadLetterPublisher(KafkaTemplate<String, byte[]> template, OrderKafkaProperties properties, Clock clock) {
        this.template = template;
        this.properties = properties;
        this.clock = clock;
    }

    /** What is known about the failed message; ids are only set when they passed the identifier pattern. */
    record Failure(DltCategory category, String reason, int attempts, Optional<String> orderId,
            Optional<String> eventId, String correlationId) {}

    void send(ConsumerRecord<byte[], byte[]> original, Failure failure) {
        String key = failure.orderId().orElseGet(() -> original.key() == null
                ? null : new String(original.key(), StandardCharsets.UTF_8));
        ProducerRecord<String, byte[]> record =
                new ProducerRecord<>(properties.dltTopic(), null, key, original.value());
        add(record, HEADER_ORIGINAL_TOPIC, original.topic());
        add(record, HEADER_ORIGINAL_PARTITION, Integer.toString(original.partition()));
        add(record, HEADER_ORIGINAL_OFFSET, Long.toString(original.offset()));
        failure.orderId().ifPresent(id -> add(record, HEADER_ORDER_ID, id));
        failure.eventId().ifPresent(id -> add(record, HEADER_EVENT_ID, id));
        add(record, HEADER_CATEGORY, failure.category().name());
        add(record, HEADER_REASON, truncate(failure.reason()));
        add(record, HEADER_ATTEMPTS, Integer.toString(failure.attempts()));
        add(record, HEADER_FAILED_AT, DateTimeFormatter.ISO_INSTANT.format(clock.instant()));
        add(record, HEADER_COMPONENT, COMPONENT);
        add(record, HEADER_CORRELATION_ID, failure.correlationId());
        KafkaSend.confirmed(template, record, properties.sendTimeout());
        EventLog.warn(LOG, "DLT_SENT", "message sent to the DLT category={} attempts={}", failure.category(),
                failure.attempts());
    }

    private static void add(ProducerRecord<String, byte[]> record, String name, String value) {
        record.headers().add(name, value.getBytes(StandardCharsets.UTF_8));
    }

    private static String truncate(String reason) {
        return reason.length() <= MAX_REASON_LENGTH ? reason : reason.substring(0, MAX_REASON_LENGTH);
    }
}
