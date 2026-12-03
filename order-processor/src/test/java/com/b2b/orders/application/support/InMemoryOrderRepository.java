package com.b2b.orders.application.support;

import com.b2b.orders.application.port.out.FailureSaveOutcome;
import com.b2b.orders.application.port.out.OrderRepositoryPort;
import com.b2b.orders.application.port.out.SaveOutcome;
import com.b2b.orders.domain.model.OrderStatus;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.domain.model.PublicationState;
import com.b2b.orders.domain.model.StoredResult;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Same contract as the Mongo conditional writes (proposal section 6), in memory. */
public class InMemoryOrderRepository implements OrderRepositoryPort {

    private record Entry(ProcessedOrder processed, PublicationState publication, Optional<ProcessedOrder> lastFailure) {}

    private final Map<String, Entry> byOrderId = new HashMap<>();
    private int markPublishedCalls;

    @Override
    public Optional<StoredResult> findCurrent(String orderId) {
        return Optional.ofNullable(byOrderId.get(orderId)).map(e -> new StoredResult(e.processed(), e.publication()));
    }

    @Override
    public long countPendingPublications(Instant processedBefore) {
        return byOrderId.values().stream().filter(e -> e.publication() == PublicationState.PENDING
                && e.processed().processedAt().isBefore(processedBefore)).count();
    }

    @Override
    public SaveOutcome save(ProcessedOrder processed) {
        String orderId = processed.order().orderId();
        Entry current = byOrderId.get(orderId);
        if (current == null || isNewer(processed, current) || isRetryOfFailure(processed, current)) {
            byOrderId.put(orderId, new Entry(processed, PublicationState.PENDING, Optional.empty()));
            return new SaveOutcome.Saved(processed);
        }
        ProcessedOrder stored = current.processed();
        if (version(stored) > version(processed)) {
            return new SaveOutcome.Stale();
        }
        if (!sameEvent(stored, processed)) {
            return new SaveOutcome.VersionConflict();
        }
        return current.publication() == PublicationState.PENDING
                ? new SaveOutcome.DuplicatePendingPublication(stored)
                : new SaveOutcome.DuplicatePublished();
    }

    @Override
    public FailureSaveOutcome saveTechnicalFailure(ProcessedOrder failed) {
        String orderId = failed.order().orderId();
        Entry current = byOrderId.get(orderId);
        if (current == null
                || (current.processed().status() == OrderStatus.TECHNICAL_FAILURE
                        && (isNewer(failed, current) || sameEvent(current.processed(), failed)))) {
            byOrderId.put(orderId, new Entry(failed, PublicationState.NOT_REQUIRED, Optional.empty()));
            return new FailureSaveOutcome.Saved();
        }
        if (current.processed().status() != OrderStatus.TECHNICAL_FAILURE && isNewer(failed, current)) {
            byOrderId.put(orderId, new Entry(current.processed(), current.publication(), Optional.of(failed)));
            return new FailureSaveOutcome.AnnotatedExistingResult();
        }
        if (version(current.processed()) > version(failed)) {
            return new FailureSaveOutcome.Stale();
        }
        return sameEvent(current.processed(), failed)
                ? new FailureSaveOutcome.Duplicate()
                : new FailureSaveOutcome.VersionConflict();
    }

    @Override
    public void markPublished(String orderId, String resultEventId) {
        markPublishedCalls++;
        Entry current = byOrderId.get(orderId);
        if (current != null && current.processed().resultEventId().equals(Optional.of(resultEventId))) {
            byOrderId.put(orderId, new Entry(current.processed(), PublicationState.PUBLISHED, current.lastFailure()));
        }
    }

    private static boolean isNewer(ProcessedOrder incoming, Entry current) {
        return version(current.processed()) < version(incoming);
    }

    private static boolean isRetryOfFailure(ProcessedOrder incoming, Entry current) {
        return current.processed().status() == OrderStatus.TECHNICAL_FAILURE
                && sameEvent(current.processed(), incoming);
    }

    private static boolean sameEvent(ProcessedOrder a, ProcessedOrder b) {
        return version(a) == version(b) && a.order().eventId().equals(b.order().eventId());
    }

    private static long version(ProcessedOrder processed) {
        return processed.order().eventVersion();
    }

    public Optional<ProcessedOrder> find(String orderId) {
        return findCurrent(orderId).map(StoredResult::processed);
    }

    public PublicationState publication(String orderId) {
        return byOrderId.get(orderId).publication();
    }

    public Optional<ProcessedOrder> lastTechnicalFailure(String orderId) {
        return byOrderId.get(orderId).lastFailure();
    }

    public int markPublishedCalls() {
        return markPublishedCalls;
    }

    public int size() {
        return byOrderId.size();
    }
}
