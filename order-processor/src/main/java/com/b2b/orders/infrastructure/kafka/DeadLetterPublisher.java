package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.port.out.ProcessingMetrics;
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

    private static final Logger LOG = LoggerFactory.getLogger(DeadLetterPublisher.class);

    private final KafkaTemplate<String, byte[]> template;
    private final OrderKafkaProperties properties;
    private final ProcessingMetrics metrics;
    private final Clock clock;

    DeadLetterPublisher(KafkaTemplate<String, byte[]> template, OrderKafkaProperties properties, ProcessingMetrics metrics,
            Clock clock) {
        this.template = template;
        this.properties = properties;
        this.metrics = metrics;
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
        add(record, DltContract.HEADER_ORIGINAL_TOPIC, original.topic());
        add(record, DltContract.HEADER_ORIGINAL_PARTITION, Integer.toString(original.partition()));
        add(record, DltContract.HEADER_ORIGINAL_OFFSET, Long.toString(original.offset()));
        failure.orderId().ifPresent(id -> add(record, DltContract.HEADER_ORDER_ID, id));
        failure.eventId().ifPresent(id -> add(record, DltContract.HEADER_EVENT_ID, id));
        add(record, DltContract.HEADER_CATEGORY, failure.category().name());
        add(record, DltContract.HEADER_REASON, truncate(failure.reason()));
        add(record, DltContract.HEADER_ATTEMPTS, Integer.toString(failure.attempts()));
        add(record, DltContract.HEADER_FAILED_AT, DateTimeFormatter.ISO_INSTANT.format(clock.instant()));
        add(record, DltContract.HEADER_COMPONENT, DltContract.COMPONENT);
        add(record, DltContract.HEADER_CORRELATION_ID, failure.correlationId());
        KafkaSend.confirmed(template, record, properties.sendTimeout());
        metrics.deadLettered(failure.category().name());
        EventLog.warn(LOG, "DLT_SENT", "message sent to the DLT category={} attempts={}", failure.category(),
                failure.attempts());
    }

    private static void add(ProducerRecord<String, byte[]> record, String name, String value) {
        record.headers().add(name, value.getBytes(StandardCharsets.UTF_8));
    }

    private static String truncate(String reason) {
        return reason.length() <= DltContract.MAX_REASON_LENGTH ? reason : reason.substring(0, DltContract.MAX_REASON_LENGTH);
    }
}
