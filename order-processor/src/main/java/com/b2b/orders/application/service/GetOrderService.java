package com.b2b.orders.application.service;

import com.b2b.orders.application.port.in.GetOrderUseCase;
import com.b2b.orders.application.port.in.OrderQueryOutcome;
import com.b2b.orders.application.port.out.OrderRepositoryPort;
import com.b2b.orders.domain.validation.OrderLimits;

/** Read side: the stored result of one order. It never writes and never calls the internal APIs. */
public class GetOrderService implements GetOrderUseCase {

    private final OrderRepositoryPort repository;

    public GetOrderService(OrderRepositoryPort repository) {
        this.repository = repository;
    }

    @Override
    public OrderQueryOutcome find(String orderId) {
        if (orderId == null || !OrderLimits.IDENTIFIER.matcher(orderId).matches()) {
            return new OrderQueryOutcome.InvalidId();
        }
        return repository.findCurrent(orderId)
                .<OrderQueryOutcome>map(OrderQueryOutcome.Found::new)
                .orElseGet(OrderQueryOutcome.NotFound::new);
    }
}
