package com.b2b.orders.infrastructure.persistence;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** MongoDB connection and the time limits of architecture proposal section 5; invalid values fail the start-up. */
@ConfigurationProperties(prefix = "order-processor.mongodb")
public record MongoProperties(
        String uri,
        @DefaultValue("orders") String database,
        @DefaultValue("orders") String collection,
        @DefaultValue("2s") Duration connectTimeout,
        @DefaultValue("3s") Duration serverSelectionTimeout,
        @DefaultValue("5s") Duration operationTimeout) {

    public MongoProperties {
        if (uri == null || uri.isBlank()) {
            throw new IllegalArgumentException("order-processor.mongodb.uri is required");
        }
        requireName(database, "database");
        requireName(collection, "collection");
        requirePositive(connectTimeout, "connect-timeout");
        requirePositive(serverSelectionTimeout, "server-selection-timeout");
        requirePositive(operationTimeout, "operation-timeout");
    }

    private static void requireName(String value, String name) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("order-processor.mongodb." + name + " is not a valid name");
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("order-processor.mongodb." + name + " must be a positive duration");
        }
    }

    /** The URI may carry credentials: it never appears in logs or error messages. */
    @Override
    public String toString() {
        return "MongoProperties[database=" + database + ", collection=" + collection + "]";
    }
}
