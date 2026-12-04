package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.port.out.ResultPublisherPort;
import com.b2b.orders.domain.event.OrderResultEvent;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.infrastructure.observability.EventLog;
import com.b2b.orders.infrastructure.observability.LogEvents;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamWriteFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Publishes {@code orders.processed.v1} keyed by orderId and waits for the broker. The JSON is rebuilt from the stored
 * result, which already holds the output eventId and times, so a republication is byte-identical (at-least-once with
 * a stable eventId consumers can deduplicate).
 */
public class KafkaResultPublisher implements ResultPublisherPort {

    private static final Logger LOG = LoggerFactory.getLogger(KafkaResultPublisher.class);
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
            .build();

    private final KafkaTemplate<String, byte[]> template;
    private final OrderKafkaProperties properties;

    public KafkaResultPublisher(KafkaTemplate<String, byte[]> template, OrderKafkaProperties properties) {
        this.template = template;
        this.properties = properties;
    }

    @Override
    public void publish(ProcessedOrder processed) {
        OrderResultEvent event = OrderResultEvent.from(processed);
        ProducerRecord<String, byte[]> record =
                new ProducerRecord<>(properties.processedTopic(), event.orderId(), serialize(event));
        KafkaSend.confirmed(template, record, properties.sendTimeout());
        EventLog.info(LOG, LogEvents.PUBLISHED, "result published status={} outputEventId={}", event.status(), event.eventId());
    }

    static byte[] serialize(OrderResultEvent event) {
        try {
            return MAPPER.writeValueAsString(toMessage(event)).getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("result event cannot be serialized", e);
        }
    }

    private static OrderProcessedMessage toMessage(OrderResultEvent event) {
        return new OrderProcessedMessage(
                event.eventId(),
                event.eventVersion(),
                DateTimeFormatter.ISO_INSTANT.format(event.occurredAt()),
                event.sourceEventId(),
                event.orderId(),
                event.clientId(),
                event.status().name(),
                event.market().name(),
                event.currency().name(),
                event.totals().map(t -> new OrderProcessedTotals(t.grossSubtotal(), t.discount(),
                        t.netSubtotal(), t.tax(), t.grandTotal())).orElse(null),
                event.reason().map(r -> new OrderProcessedReason(r.code().name(), r.detail(), r.productIds()))
                        .orElse(null));
    }
}
