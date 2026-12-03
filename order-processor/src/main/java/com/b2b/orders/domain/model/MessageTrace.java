package com.b2b.orders.domain.model;

/** Where an order event came from; stored with the result so a decision can be traced back to its message. */
public record MessageTrace(String correlationId, String topic, int partition, long offset) {}
