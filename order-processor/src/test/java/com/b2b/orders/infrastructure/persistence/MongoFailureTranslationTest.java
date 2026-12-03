package com.b2b.orders.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.b2b.orders.application.port.out.TransientInfrastructureException;
import com.mongodb.MongoSocketException;
import com.mongodb.MongoTimeoutException;
import com.mongodb.MongoWriteException;
import com.mongodb.ServerAddress;
import com.mongodb.client.MongoCollection;
import java.time.Clock;
import java.time.Instant;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.Test;

/** The repository is the boundary that turns driver outages into the one transient type the Kafka policy knows. */
class MongoFailureTranslationTest {

    @SuppressWarnings("unchecked")
    private final MongoCollection<Document> orders = mock(MongoCollection.class);
    private final MongoOrderRepository repository = new MongoOrderRepository(orders, Clock.systemUTC());

    @Test
    void should_translate_a_timeout_on_read_to_a_transient_infrastructure_failure() {
        when(orders.find(any(Bson.class))).thenThrow(new MongoTimeoutException("no primary"));

        assertThatThrownBy(() -> repository.findCurrent("ORD-1"))
                .isInstanceOf(TransientInfrastructureException.class)
                .hasCauseInstanceOf(MongoTimeoutException.class);
    }

    @Test
    void should_translate_a_socket_failure_on_write_to_a_transient_infrastructure_failure() {
        when(orders.updateOne(any(Bson.class), any(Bson.class)))
                .thenThrow(new MongoSocketException("reset", new ServerAddress()));

        assertThatThrownBy(() -> repository.markPublished("ORD-1", "evt-1"))
                .isInstanceOf(TransientInfrastructureException.class);
    }

    @Test
    void should_translate_a_timeout_on_count_to_a_transient_infrastructure_failure() {
        when(orders.countDocuments(any(Bson.class), any(com.mongodb.client.model.CountOptions.class)))
                .thenThrow(new MongoTimeoutException("slow"));

        assertThatThrownBy(() -> repository.countPendingPublications(Instant.EPOCH))
                .isInstanceOf(TransientInfrastructureException.class);
    }

    @Test
    void should_not_hide_a_permanent_driver_error() {
        when(orders.updateOne(any(Bson.class), any(Bson.class))).thenThrow(mock(MongoWriteException.class));

        assertThatThrownBy(() -> repository.markPublished("ORD-1", "evt-1"))
                .isInstanceOf(MongoWriteException.class);
    }
}
