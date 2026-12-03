package com.b2b.orders.infrastructure.persistence;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.ReadConcern;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.util.concurrent.TimeUnit;

/**
 * Client with the guarantees ADR-002 relies on: {@code w: majority} (no event without a durable order), reads from
 * the primary, and a time limit on every operation so a hung MongoDB cannot hold the consumer thread.
 */
public final class MongoClientFactory {

    private MongoClientFactory() {}

    public static MongoClient create(MongoProperties properties) {
        MongoClientSettings settings = MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(properties.uri()))
                .applyToSocketSettings(socket -> socket.connectTimeout(
                        properties.connectTimeout().toMillis(), TimeUnit.MILLISECONDS))
                .applyToClusterSettings(cluster -> cluster.serverSelectionTimeout(
                        properties.serverSelectionTimeout().toMillis(), TimeUnit.MILLISECONDS))
                .timeout(properties.operationTimeout().toMillis(), TimeUnit.MILLISECONDS)
                .writeConcern(WriteConcern.MAJORITY)
                .readConcern(ReadConcern.MAJORITY)
                .readPreference(ReadPreference.primary())
                .build();
        return MongoClients.create(settings);
    }
}
