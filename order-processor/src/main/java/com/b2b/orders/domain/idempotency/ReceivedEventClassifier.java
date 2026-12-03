package com.b2b.orders.domain.idempotency;

import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderStatus;
import com.b2b.orders.domain.model.PublicationState;
import com.b2b.orders.domain.model.StoredResult;
import java.util.Optional;

/**
 * Architecture proposal section 6 as a pure function. It lets the service skip pointless external calls; it is an
 * optimization on a possibly stale read, never the guarantee (that is the repository's conditional write).
 */
public class ReceivedEventClassifier {

    public EventDisposition classify(Order incoming, Optional<StoredResult> current) {
        if (current.isEmpty() || current.get().eventVersion() < incoming.eventVersion()) {
            return EventDisposition.PROCESS;
        }
        StoredResult stored = current.get();
        if (stored.eventVersion() > incoming.eventVersion()) {
            return EventDisposition.STALE;
        }
        if (!stored.eventId().equals(incoming.eventId())) {
            return EventDisposition.VERSION_CONFLICT;
        }
        if (stored.status() == OrderStatus.TECHNICAL_FAILURE) {
            return EventDisposition.PROCESS;
        }
        return stored.publication() == PublicationState.PENDING
                ? EventDisposition.REPUBLISH_PENDING
                : EventDisposition.DUPLICATE;
    }
}
