package com.b2b.orders.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.port.out.TransientInfrastructureException;
import com.mongodb.MongoSocketException;
import com.mongodb.MongoTimeoutException;
import com.mongodb.ServerAddress;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.common.errors.NetworkException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.junit.jupiter.api.Test;

/** RF-22: which failures block the partition (transient) and which are capped and go to the DLT. */
class InfrastructureFailureTest {

    @Test
    void should_treat_mongodb_and_kafka_outages_as_transient() {
        assertThat(InfrastructureFailure.isTransient(new MongoTimeoutException("no primary"))).isTrue();
        assertThat(InfrastructureFailure.isTransient(new MongoSocketException("reset", new ServerAddress()))).isTrue();
        assertThat(InfrastructureFailure.isTransient(new NetworkException("down"))).isTrue();
        assertThat(InfrastructureFailure.isTransient(new org.apache.kafka.common.errors.TimeoutException("slow"))).isTrue();
        assertThat(InfrastructureFailure.isTransient(new TimeoutException("send().get"))).isTrue();
        assertThat(InfrastructureFailure.isTransient(new TransientInfrastructureException("races"))).isTrue();
    }

    @Test
    void should_unwrap_the_cause_chain_before_classifying() {
        Throwable wrapped = new RuntimeException("listener failed",
                new KafkaPublishException("not confirmed",
                        new ExecutionException(new org.apache.kafka.common.errors.TimeoutException("expired"))));

        assertThat(InfrastructureFailure.isTransient(wrapped)).isTrue();
    }

    @Test
    void should_treat_bugs_and_permanent_infrastructure_errors_as_not_transient() {
        assertThat(InfrastructureFailure.isTransient(new IllegalStateException("bug"))).isFalse();
        assertThat(InfrastructureFailure.isTransient(new NullPointerException())).isFalse();
        assertThat(InfrastructureFailure.isTransient(new RecordTooLargeException("too big"))).isFalse();
        assertThat(InfrastructureFailure.isTransient(new SerializationException("bad"))).isFalse();
        assertThat(InfrastructureFailure.isTransient(new TopicAuthorizationException("no acl"))).isFalse();
    }

    @Test
    void should_not_loop_on_a_self_referencing_cause() {
        RuntimeException failure = new RuntimeException("loop") {
            @Override
            public synchronized Throwable getCause() {
                return this;
            }
        };

        assertThat(InfrastructureFailure.isTransient(failure)).isFalse();
    }
}
