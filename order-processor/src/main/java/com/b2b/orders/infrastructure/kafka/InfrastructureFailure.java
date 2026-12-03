package com.b2b.orders.infrastructure.kafka;

import com.b2b.orders.application.port.out.TransientInfrastructureException;
import com.mongodb.MongoConnectionPoolClearedException;
import com.mongodb.MongoNotPrimaryException;
import com.mongodb.MongoSocketException;
import com.mongodb.MongoTimeoutException;
import com.mongodb.MongoWriteConcernException;
import java.util.List;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.common.errors.RetriableException;

/**
 * Failures of our own infrastructure that heal by themselves (architecture proposal section 6). They block the
 * partition and are retried without limit; anything else is capped and ends in the DLT. The cause chain is unwrapped
 * first (ExecutionException, listener wrappers, KafkaPublishException), otherwise every publication failure would
 * look like an unexpected error.
 */
final class InfrastructureFailure {

    private static final int MAX_CAUSE_DEPTH = 10;
    private static final List<Class<? extends Throwable>> TRANSIENT = List.of(
            MongoTimeoutException.class,
            MongoSocketException.class,
            MongoNotPrimaryException.class,
            MongoWriteConcernException.class,
            MongoConnectionPoolClearedException.class,
            RetriableException.class,
            TimeoutException.class,
            TransientInfrastructureException.class);

    private InfrastructureFailure() {}

    static boolean isTransient(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            Throwable candidate = current;
            if (TRANSIENT.stream().anyMatch(type -> type.isInstance(candidate))) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return false;
    }
}
