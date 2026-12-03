package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.port.out.IdGeneratorPort;
import com.b2b.orders.domain.validation.OrderDraft;
import com.b2b.orders.infrastructure.observability.EventLog;
import java.nio.ByteBuffer;
import java.util.Optional;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.ExponentialBackOff;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Error policy of architecture proposal section 6. Infrastructure failures that heal (MongoDB or Kafka unavailable) are
 * retried without limit with an exponential backoff capped at 30 s: the partition blocks, nothing is skipped and no
 * offset is committed. Any other exception gets a few attempts and then goes to the DLT as UNEXPECTED_ERROR through
 * our own publisher (never Spring's recoverer, whose kafka_dlt-* headers carry the stack trace), so a poison pill
 * cannot block the partition for ever.
 */
final class KafkaErrorHandling {

    private static final Logger LOG = LoggerFactory.getLogger(KafkaErrorHandling.class);
    private static final double BACKOFF_MULTIPLIER = 2.0;

    private KafkaErrorHandling() {}

    static CommonErrorHandler create(OrderKafkaProperties properties, OrderCreatedParser parser,
            DeadLetterPublisher deadLetters, IdGeneratorPort ids) {
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer(parser, deadLetters, ids),
                unexpectedBackOff(properties));
        handler.setBackOffFunction((record, failure) -> InfrastructureFailure.isTransient(failure)
                ? infrastructureBackOff(properties)
                : unexpectedBackOff(properties));
        handler.setCommitRecovered(true);
        return handler;
    }

    static BackOff infrastructureBackOff(OrderKafkaProperties properties) {
        // No max elapsed time and no max attempts: ExponentialBackOff never stops by default.
        ExponentialBackOff backOff = new ExponentialBackOff(properties.infraBackoffInitial().toMillis(),
                BACKOFF_MULTIPLIER);
        backOff.setMaxInterval(properties.infraBackoffMax().toMillis());
        return backOff;
    }

    static BackOff unexpectedBackOff(OrderKafkaProperties properties) {
        return new FixedBackOff(properties.unexpectedBackoff().toMillis(), properties.unexpectedAttempts() - 1L);
    }

    private static ConsumerRecordRecoverer recoverer(OrderCreatedParser parser, DeadLetterPublisher deadLetters,
            IdGeneratorPort ids) {
        return (record, thrown) -> {
            Throwable failure = unwrapListener(thrown);
            @SuppressWarnings("unchecked")
            ConsumerRecord<byte[], byte[]> original = (ConsumerRecord<byte[], byte[]>) record;
            Optional<OrderDraft> draft = parser.tryParse(original.value());
            Optional<String> orderId = draft.flatMap(d -> SafeIds.of(d.orderId()));
            Optional<String> eventId = draft.flatMap(d -> SafeIds.of(d.eventId()));
            EventLog.warn(LOG, "UNEXPECTED_ERROR", "attempts exhausted, sending to the DLT error={}",
                    failure.getClass().getName());
            deadLetters.send(original, new DeadLetterPublisher.Failure(DltCategory.UNEXPECTED_ERROR,
                    failure.getClass().getName(), deliveryAttempts(original), orderId, eventId,
                    eventId.orElseGet(ids::newEventId)));
        };
    }

    /** The container wraps what the listener threw; the DLT reason names the real exception class. */
    private static Throwable unwrapListener(Throwable thrown) {
        return thrown instanceof ListenerExecutionFailedException && thrown.getCause() != null
                ? thrown.getCause()
                : thrown;
    }

    private static int deliveryAttempts(ConsumerRecord<?, ?> record) {
        Header header = record.headers().lastHeader(KafkaHeaders.DELIVERY_ATTEMPT);
        return header == null ? 1 : ByteBuffer.wrap(header.value()).getInt();
    }

}
