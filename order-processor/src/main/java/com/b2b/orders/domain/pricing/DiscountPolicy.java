package com.b2b.orders.domain.pricing;

import com.b2b.orders.domain.model.Segment;
import java.math.BigDecimal;

/** Wholesale clients get 3% off a line when they buy 20 units or more of that product. */
public class DiscountPolicy {

    public static final int WHOLESALE_MIN_QUANTITY = 20;
    private static final BigDecimal WHOLESALE_RATE = new BigDecimal("0.03");

    public BigDecimal rate(Segment segment, int quantity) {
        if (segment == Segment.WHOLESALE && quantity >= WHOLESALE_MIN_QUANTITY) {
            return WHOLESALE_RATE;
        }
        return BigDecimal.ZERO;
    }
}
