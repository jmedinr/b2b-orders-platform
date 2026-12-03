package com.b2b.orders.domain.validation;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/** Bounds agreed with the contract owner (RS-03a, RS-03b); keep in sync with orders.created.v1.schema.json. */
public final class OrderLimits {

    public static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    public static final Pattern CHANNEL = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    public static final long MIN_EVENT_VERSION = 1;
    public static final long MAX_EVENT_VERSION = Integer.MAX_VALUE;
    public static final int MAX_ITEMS = 100;
    public static final int MAX_QUANTITY = 1_000_000;
    public static final BigDecimal MAX_UNIT_PRICE = BigDecimal.valueOf(1_000_000_000L);
    public static final int MAX_UNIT_PRICE_SCALE = 2;
    public static final int MAX_NUMBER_PRECISION = 18;
    public static final int MIN_NUMBER_SCALE = -9;
    public static final int MAX_NUMBER_SCALE = 18;

    private OrderLimits() {}
}
