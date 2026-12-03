package com.b2b.orders.infrastructure.persistence;

import static com.b2b.orders.infrastructure.persistence.OrderFields.*;

import com.b2b.orders.application.port.out.FailureSaveOutcome;
import com.b2b.orders.application.port.out.OrderRepositoryPort;
import com.b2b.orders.application.port.out.SaveOutcome;
import com.b2b.orders.application.port.out.TransientInfrastructureException;
import com.b2b.orders.domain.model.OrderStatus;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.domain.model.PublicationState;
import com.b2b.orders.domain.model.StoredResult;
import com.mongodb.ErrorCategory;
import com.mongodb.MongoConnectionPoolClearedException;
import com.mongodb.MongoNotPrimaryException;
import com.mongodb.MongoSocketException;
import com.mongodb.MongoTimeoutException;
import com.mongodb.MongoWriteConcernException;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.CountOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.Updates;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.bson.Document;
import org.bson.conversions.Bson;
import com.b2b.orders.infrastructure.observability.EventLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Idempotency by one document per order and atomic conditional writes (architecture proposal section 6, ADR-002).
 * There is never an exists-then-save: the filter of each {@code replaceOne} carries the rule and a duplicate-key
 * error ({@code E11000}) means "the condition did not hold". The re-read afterwards only classifies; it never decides
 * whether to write, except to retry when the winner turned out to be older (bounded loop).
 */
public class MongoOrderRepository implements OrderRepositoryPort {

    private static final Logger LOG = LoggerFactory.getLogger(MongoOrderRepository.class);
    private static final int MAX_WRITE_ROUNDS = 3;
    private static final long PENDING_COUNT_TIMEOUT_MS = 2_000;
    private static final String TF = OrderStatus.TECHNICAL_FAILURE.name();
    private static final List<String> TERMINAL = List.of(OrderStatus.APPROVED.name(), OrderStatus.REJECTED.name());

    private final MongoCollection<Document> orders;
    private final Clock clock;

    public MongoOrderRepository(MongoCollection<Document> orders, Clock clock) {
        this.orders = orders;
        this.clock = clock;
    }

    @Override
    public Optional<StoredResult> findCurrent(String orderId) {
        return translated(() -> doFindCurrent(orderId));
    }

    @Override
    public SaveOutcome save(ProcessedOrder processed) {
        return translated(() -> doSave(processed));
    }

    @Override
    public FailureSaveOutcome saveTechnicalFailure(ProcessedOrder failed) {
        return translated(() -> doSaveTechnicalFailure(failed));
    }

    @Override
    public void markPublished(String orderId, String resultEventId) {
        translated(() -> {
            doMarkPublished(orderId, resultEventId);
            return null;
        });
    }

    @Override
    public long countPendingPublications(Instant processedBefore) {
        return translated(() -> doCountPendingPublications(processedBefore));
    }

    /** The only place that knows which driver exceptions heal by themselves: the rest of the system sees one type. */
    private static <T> T translated(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (MongoTimeoutException | MongoSocketException | MongoNotPrimaryException | MongoWriteConcernException
                | MongoConnectionPoolClearedException e) {
            throw new TransientInfrastructureException("MongoDB unavailable: " + e.getClass().getSimpleName(), e);
        }
    }

    private Optional<StoredResult> doFindCurrent(String orderId) {
        return Optional.ofNullable(orders.find(Filters.eq(ID, orderId)).first())
                .map(OrderDocumentMapper::fromDocument);
    }

    private SaveOutcome doSave(ProcessedOrder processed) {
        Document replacement = OrderDocumentMapper.toDocument(processed);
        String orderId = processed.order().orderId();
        long version = processed.order().eventVersion();
        String eventId = processed.order().eventId();
        for (int round = 1; round <= MAX_WRITE_ROUNDS; round++) {
            if (replaceIfNewer(replacement, newerOrRetriedFailure(orderId, version, eventId))) {
                EventLog.info(LOG, "PERSISTED", "result persisted status={} publication=PENDING", processed.status());
                return new SaveOutcome.Saved(OrderDocumentMapper.fromDocument(replacement).processed());
            }
            Document current = orders.find(Filters.eq(ID, orderId)).first();
            if (current != null && !retryable(current, version, eventId)) {
                return classify(current, version, eventId);
            }
            EventLog.info(LOG, "WRITE_RACE", "conditional write lost a race operation=save round={}", round);
        }
        throw contention("save");
    }

    private FailureSaveOutcome doSaveTechnicalFailure(ProcessedOrder failed) {
        Document replacement = OrderDocumentMapper.toDocument(failed);
        String orderId = failed.order().orderId();
        long version = failed.order().eventVersion();
        String eventId = failed.order().eventId();
        for (int round = 1; round <= MAX_WRITE_ROUNDS; round++) {
            if (replaceIfNewer(replacement, replaceableFailure(orderId, version, eventId))) {
                EventLog.info(LOG, "PERSISTED", "technical failure persisted");
                return new FailureSaveOutcome.Saved();
            }
            if (annotateOlderResult(failed)) {
                EventLog.info(LOG, "PERSISTED", "technical failure annotated on the existing result");
                return new FailureSaveOutcome.AnnotatedExistingResult();
            }
            Document current = orders.find(Filters.eq(ID, orderId)).first();
            if (current != null && !retryable(current, version, eventId)) {
                return classifyFailure(current, version, eventId);
            }
            EventLog.info(LOG, "WRITE_RACE", "conditional write lost a race operation=saveTechnicalFailure round={}", round);
        }
        throw contention("saveTechnicalFailure");
    }

    private void doMarkPublished(String orderId, String resultEventId) {
        Bson filter = Filters.and(Filters.eq(ID, orderId), Filters.eq(PUBLICATION_EVENT_ID, resultEventId),
                Filters.eq(PUBLICATION_STATUS, PublicationState.PENDING.name()));
        Bson update = Updates.combine(Updates.set(PUBLICATION_STATUS, PublicationState.PUBLISHED.name()),
                Updates.set(PUBLICATION_PUBLISHED_AT, Date.from(clock.instant())));
        if (orders.updateOne(filter, update).getMatchedCount() == 0) {
            EventLog.info(LOG, "PUBLISHED_MARK_SKIPPED", "publication already marked or replaced by a newer result");
        }
    }

    private long doCountPendingPublications(Instant processedBefore) {
        return orders.countDocuments(Filters.and(Filters.eq(PUBLICATION_STATUS, PublicationState.PENDING.name()),
                Filters.lt(PROCESSED_AT, Date.from(processedBefore))),
                new CountOptions().maxTime(PENDING_COUNT_TIMEOUT_MS, TimeUnit.MILLISECONDS));
    }

    /** Version newer than the stored one, or the same event retried after its own TECHNICAL_FAILURE. */
    private static Bson newerOrRetriedFailure(String orderId, long version, String eventId) {
        return Filters.and(Filters.eq(ID, orderId), Filters.or(
                Filters.lt(EVENT_VERSION, version),
                Filters.and(Filters.eq(EVENT_VERSION, version), Filters.eq(EVENT_ID, eventId),
                        Filters.eq(STATUS, TF))));
    }

    /** A failure may only replace another failure; over a terminal result it is only annotated (section 6). */
    private static Bson replaceableFailure(String orderId, long version, String eventId) {
        return Filters.and(Filters.eq(ID, orderId), Filters.or(
                Filters.and(Filters.lt(EVENT_VERSION, version), Filters.eq(STATUS, TF)),
                Filters.and(Filters.eq(EVENT_VERSION, version), Filters.eq(EVENT_ID, eventId),
                        Filters.eq(STATUS, TF))));
    }

    /** True when the stored document would now satisfy a write filter: the loser of a race was an older result. */
    private static boolean retryable(Document current, long version, String eventId) {
        long storedVersion = current.getLong(EVENT_VERSION);
        return storedVersion < version
                || (storedVersion == version && eventId.equals(current.getString(EVENT_ID))
                        && TF.equals(current.getString(STATUS)));
    }

    private enum Verdict { STALE, VERSION_CONFLICT, SAME_EVENT }

    private static Verdict verdict(Document current, long version, String eventId) {
        long storedVersion = current.getLong(EVENT_VERSION);
        if (storedVersion > version) {
            return Verdict.STALE;
        }
        return eventId.equals(current.getString(EVENT_ID)) ? Verdict.SAME_EVENT : Verdict.VERSION_CONFLICT;
    }

    private static SaveOutcome classify(Document current, long version, String eventId) {
        return switch (verdict(current, version, eventId)) {
            case STALE -> new SaveOutcome.Stale();
            case VERSION_CONFLICT -> new SaveOutcome.VersionConflict();
            case SAME_EVENT -> {
                StoredResult stored = OrderDocumentMapper.fromDocument(current);
                yield stored.publication() == PublicationState.PENDING
                        ? new SaveOutcome.DuplicatePendingPublication(stored.processed())
                        : new SaveOutcome.DuplicatePublished();
            }
        };
    }

    private static FailureSaveOutcome classifyFailure(Document current, long version, String eventId) {
        return switch (verdict(current, version, eventId)) {
            case STALE -> new FailureSaveOutcome.Stale();
            case VERSION_CONFLICT -> new FailureSaveOutcome.VersionConflict();
            case SAME_EVENT -> new FailureSaveOutcome.Duplicate();
        };
    }

    private boolean replaceIfNewer(Document replacement, Bson filter) {
        try {
            orders.replaceOne(filter, replacement, new ReplaceOptions().upsert(true));
            return true;
        } catch (MongoWriteException e) {
            if (e.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) {
                throw e;
            }
            return false;
        }
    }

    private boolean annotateOlderResult(ProcessedOrder failed) {
        Bson filter = Filters.and(Filters.eq(ID, failed.order().orderId()),
                Filters.lt(EVENT_VERSION, failed.order().eventVersion()), Filters.in(STATUS, TERMINAL));
        Bson update = Updates.set(LAST_TECHNICAL_FAILURE, OrderDocumentMapper.lastTechnicalFailure(failed));
        return orders.updateOne(filter, update).getMatchedCount() > 0;
    }

    private static TransientInfrastructureException contention(String operation) {
        return new TransientInfrastructureException(
                operation + " lost " + MAX_WRITE_ROUNDS + " consecutive races on the same order");
    }
}
