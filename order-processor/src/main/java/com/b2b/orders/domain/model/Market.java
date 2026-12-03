package com.b2b.orders.domain.model;

import java.util.Optional;

public enum Market {
    MX(Currency.MXN),
    CO(Currency.COP),
    PE(Currency.PEN);

    private final Currency currency;

    Market(Currency currency) {
        this.currency = currency;
    }

    public static Optional<Market> fromCode(String code) {
        for (Market market : values()) {
            if (market.name().equals(code)) {
                return Optional.of(market);
            }
        }
        return Optional.empty();
    }

    public Currency currency() {
        return currency;
    }
}
