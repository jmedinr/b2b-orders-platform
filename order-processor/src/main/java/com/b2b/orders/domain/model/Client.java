package com.b2b.orders.domain.model;

public record Client(String clientId, ClientStatus status, Segment segment, TaxRegime taxRegime, Market market) {}
