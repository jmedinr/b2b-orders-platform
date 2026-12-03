package com.b2b.orders.application.support;

import com.b2b.orders.application.port.out.OrderRepositoryPort;

class InMemoryOrderRepositoryTest extends OrderRepositoryContract {

    private final InMemoryOrderRepository repository = new InMemoryOrderRepository();

    @Override
    protected OrderRepositoryPort port() {
        return repository;
    }
}
