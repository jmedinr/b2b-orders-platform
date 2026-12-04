package com.b2b.orders.application.port.in;

import com.b2b.orders.domain.model.MessageTrace;
import com.b2b.orders.domain.validation.OrderDraft;

public interface ProcessOrderUseCase {

    /**
     * Failures of the internal APIs are not thrown: they end as a {@link ProcessingOutcome.TechnicalFailure}.
     *
     * @param trace where the event came from, stored with the result
     * @throws com.b2b.orders.domain.validation.InvalidOrderException the event breaks the input contract
     * @throws com.b2b.orders.application.port.out.TransientInfrastructureException the store or the broker is
     *         unavailable or kept losing races: the event must be handled again
     */
    ProcessingOutcome process(OrderDraft draft, MessageTrace trace);
}
