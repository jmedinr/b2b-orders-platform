package com.b2b.orders.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.KafkaHeaders;

/** L-2: a malformed delivery-attempt header never makes the DLT path throw. */
class DeliveryAttemptTest {

    private static ConsumerRecord<byte[], byte[]> recordWith(byte[] header) {
        ConsumerRecord<byte[], byte[]> record = new ConsumerRecord<>("t", 0, 0L, null, null);
        if (header != null) {
            record.headers().add(KafkaHeaders.DELIVERY_ATTEMPT, header);
        }
        return record;
    }

    @Test
    void should_read_a_four_byte_attempt() {
        assertThat(DeliveryAttempt.of(recordWith(ByteBuffer.allocate(4).putInt(3).array()))).isEqualTo(3);
    }

    @Test
    void should_use_the_first_attempt_when_the_header_is_missing_malformed_or_not_positive() {
        assertThat(DeliveryAttempt.of(recordWith(null))).isEqualTo(1);
        assertThat(DeliveryAttempt.of(recordWith(new byte[] {1, 2, 3}))).isEqualTo(1);
        assertThat(DeliveryAttempt.of(recordWith(new byte[8]))).isEqualTo(1);
        assertThat(DeliveryAttempt.of(recordWith(new byte[0]))).isEqualTo(1);
        assertThat(DeliveryAttempt.of(recordWith(ByteBuffer.allocate(4).putInt(0).array()))).isEqualTo(1);
        assertThat(DeliveryAttempt.of(recordWith(ByteBuffer.allocate(4).putInt(-7).array()))).isEqualTo(1);
    }
}
