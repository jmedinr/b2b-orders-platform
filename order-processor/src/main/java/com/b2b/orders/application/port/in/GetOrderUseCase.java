package com.b2b.orders.application.port.in;

public interface GetOrderUseCase {

    /**
     * @throws com.b2b.orders.application.port.out.TransientInfrastructureException the store is unavailable
     */
    OrderQueryOutcome find(String orderId);
}
