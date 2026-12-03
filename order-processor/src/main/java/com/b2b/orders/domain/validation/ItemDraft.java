package com.b2b.orders.domain.validation;

import java.math.BigDecimal;

/** Untyped item as read from the event; numbers stay decimal so nothing passes through a binary float. */
public record ItemDraft(String productId, BigDecimal quantity, BigDecimal unitPrice) {}
