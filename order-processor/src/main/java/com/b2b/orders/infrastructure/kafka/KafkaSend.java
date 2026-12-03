package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.port.out.TransientInfrastructureException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;

/** Synchronous send: returns only once the broker confirmed, so callers never mark something published too early. */
final class KafkaSend {

    private KafkaSend() {}

    static void confirmed(KafkaTemplate<String, byte[]> template, ProducerRecord<String, byte[]> record,
            Duration timeout) {
        try {
            template.send(record).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new KafkaPublishException("broker did not confirm the send", e.getCause());
        } catch (TimeoutException e) {
            throw new KafkaPublishException("no confirmation within " + timeout, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TransientInfrastructureException("interrupted while waiting for the broker: the process is stopping", e);
        }
    }
}
