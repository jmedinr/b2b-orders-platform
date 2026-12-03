package com.b2b.orders.infrastructure.kafka;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Kafka settings with the time limits of architecture proposal sections 5 and 6; invalid values fail the start-up. */
@ConfigurationProperties(prefix = "order-processor.kafka")
public record OrderKafkaProperties(
        String bootstrapServers,
        @DefaultValue("order-processor") String groupId,
        @DefaultValue("orders.created.v1") String createdTopic,
        @DefaultValue("orders.processed.v1") String processedTopic,
        @DefaultValue("orders.processing.dlt") String dltTopic,
        @DefaultValue("3") int concurrency,
        @DefaultValue("true") boolean listenerAutoStartup,
        @DefaultValue("3") int maxPollRecords,
        @DefaultValue("300000ms") Duration maxPollInterval,
        @DefaultValue("1048576") int maxMessageBytes,
        @DefaultValue("262144") int maxPayloadBytes,
        @DefaultValue("5s") Duration requestTimeout,
        @DefaultValue("12s") Duration deliveryTimeout,
        @DefaultValue("15s") Duration sendTimeout,
        @DefaultValue("5s") Duration maxBlock,
        @DefaultValue("1s") Duration infraBackoffInitial,
        @DefaultValue("30s") Duration infraBackoffMax,
        @DefaultValue("500ms") Duration unexpectedBackoff,
        @DefaultValue("3") int unexpectedAttempts) {

    private static final int MAX_CONCURRENCY = 32;
    private static final int MAX_ATTEMPTS = 10;

    public OrderKafkaProperties {
        if (bootstrapServers == null || bootstrapServers.isBlank()) {
            throw new IllegalArgumentException("order-processor.kafka.bootstrap-servers is required");
        }
        requireTopic(groupId, "group-id");
        requireTopic(createdTopic, "created-topic");
        requireTopic(processedTopic, "processed-topic");
        requireTopic(dltTopic, "dlt-topic");
        requireRange(concurrency, 1, MAX_CONCURRENCY, "concurrency");
        requireRange(maxPollRecords, 1, 500, "max-poll-records");
        requireRange(maxMessageBytes, 1024, Integer.MAX_VALUE, "max-message-bytes");
        requireRange(maxPayloadBytes, 1024, maxMessageBytes, "max-payload-bytes");
        requireRange(unexpectedAttempts, 1, MAX_ATTEMPTS, "unexpected-attempts");
        for (Duration value : new Duration[] {maxPollInterval, requestTimeout, deliveryTimeout, sendTimeout, maxBlock,
            infraBackoffInitial, infraBackoffMax, unexpectedBackoff}) {
            requirePositive(value);
        }
        if (sendTimeout.compareTo(deliveryTimeout) <= 0) {
            throw new IllegalArgumentException(
                    "order-processor.kafka.send-timeout must exceed delivery-timeout to receive the producer's own error");
        }
        if (infraBackoffMax.compareTo(maxPollInterval) >= 0) {
            throw new IllegalArgumentException(
                    "order-processor.kafka.infra-backoff-max must stay below max-poll-interval to avoid rebalances");
        }
    }

    private static void requireTopic(String value, String name) {
        if (value == null || !value.matches("[A-Za-z0-9._-]{1,249}")) {
            throw new IllegalArgumentException("order-processor.kafka." + name + " is not a valid name");
        }
    }

    private static void requireRange(int value, int min, int max, String name) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(
                    "order-processor.kafka." + name + " must be between " + min + " and " + max);
        }
    }

    private static void requirePositive(Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("order-processor.kafka durations must be positive");
        }
    }
}
