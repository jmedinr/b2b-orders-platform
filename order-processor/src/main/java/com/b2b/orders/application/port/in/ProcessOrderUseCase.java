package com.b2b.orders.application.port.in;

import com.b2b.orders.domain.validation.OrderDraft;

public interface ProcessOrderUseCase {

    /**
     * @throws com.b2b.orders.domain.validation.InvalidOrderException the event breaks the input contract
     * @throws com.b2b.orders.application.port.out.ExternalTransientException an internal API kept failing transiently
     * @throws com.b2b.orders.application.port.out.ExternalDefinitiveException an internal API gave an unusable answer
     */
    ProcessingOutcome process(OrderDraft draft);
}
