package com.b2b.orders.domain.model;

import java.util.Optional;

public enum Currency {
    MXN,
    COP,
    PEN;

    public static Optional<Currency> fromCode(String code) {
        for (Currency currency : values()) {
            if (currency.name().equals(code)) {
                return Optional.of(currency);
            }
        }
        return Optional.empty();
    }
}
