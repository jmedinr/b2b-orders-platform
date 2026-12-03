package com.b2b.orders.infrastructure.kafka;

import java.nio.ByteBuffer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.support.KafkaHeaders;

/**
 * Kafka delivery attempt of a record, from the header the container adds. The header comes from the wire side of the
 * client, so anything other than a 4-byte positive integer counts as the first attempt: it must never make the
 * recoverer (or the listener) throw while a message is on its way to the DLT.
 */
final class DeliveryAttempt {

    private static final int HEADER_BYTES = Integer.BYTES;
    private static final int FIRST = 1;

    private DeliveryAttempt() {}

    static int of(ConsumerRecord<?, ?> record) {
        Header header = record.headers().lastHeader(KafkaHeaders.DELIVERY_ATTEMPT);
        if (header == null || header.value() == null || header.value().length != HEADER_BYTES) {
            return FIRST;
        }
        int attempt = ByteBuffer.wrap(header.value()).getInt();
        return attempt < FIRST ? FIRST : attempt;
    }
}
