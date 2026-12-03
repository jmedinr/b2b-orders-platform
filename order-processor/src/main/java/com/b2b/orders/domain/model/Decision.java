package com.b2b.orders.domain.model;

public sealed interface Decision {

    OrderStatus status();

    record Approved(PricedOrder pricing) implements Decision {
        @Override
        public OrderStatus status() {
            return OrderStatus.APPROVED;
        }
    }

    record Rejected(RejectionReason reason) implements Decision {
        @Override
        public OrderStatus status() {
            return OrderStatus.REJECTED;
        }
    }
}
