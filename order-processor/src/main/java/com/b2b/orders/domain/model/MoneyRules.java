package com.b2b.orders.domain.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Single place for the monetary scale and rounding mode required by the business rules. */
public final class MoneyRules {

    public static final int SCALE = 2;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;
    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(SCALE);

    private MoneyRules() {}

    public static BigDecimal round(BigDecimal amount) {
        return amount.setScale(SCALE, ROUNDING);
    }
}
