package com.b2b.orders.application.support;

import com.b2b.orders.application.port.out.OrderRepositoryPort;
import com.b2b.orders.application.port.out.SaveOutcome;
import com.b2b.orders.domain.model.ProcessedOrder;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Same contract as the Mongo conditional write, in memory. */
public class InMemoryOrderRepository implements OrderRepositoryPort {

    private record Entry(ProcessedOrder processed, boolean published) {}

    private final Map<String, Entry> byOrderId = new HashMap<>();

    @Override
    public SaveOutcome save(ProcessedOrder processed) {
        Entry current = byOrderId.get(processed.order().orderId());
        if (current == null || current.processed().order().eventVersion() < processed.order().eventVersion()) {
            byOrderId.put(processed.order().orderId(), new Entry(processed, false));
            return new SaveOutcome.Saved(processed);
        }
        ProcessedOrder stored = current.processed();
        if (stored.order().eventVersion() > processed.order().eventVersion()) {
            return new SaveOutcome.Stale();
        }
        if (!stored.order().eventId().equals(processed.order().eventId())) {
            return new SaveOutcome.VersionConflict();
        }
        return current.published()
                ? new SaveOutcome.DuplicatePublished()
                : new SaveOutcome.DuplicatePendingPublication(stored);
    }

    @Override
    public void markPublished(String orderId, String resultEventId) {
        Entry current = byOrderId.get(orderId);
        if (current != null && current.processed().resultEventId().equals(resultEventId)) {
            byOrderId.put(orderId, new Entry(current.processed(), true));
        }
    }

    public Optional<ProcessedOrder> find(String orderId) {
        return Optional.ofNullable(byOrderId.get(orderId)).map(Entry::processed);
    }

    public boolean isPublished(String orderId) {
        return byOrderId.get(orderId).published();
    }

    public int size() {
        return byOrderId.size();
    }
}
