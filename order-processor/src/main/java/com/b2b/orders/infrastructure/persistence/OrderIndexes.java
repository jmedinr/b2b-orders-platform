package com.b2b.orders.infrastructure.persistence;

import static com.b2b.orders.infrastructure.persistence.OrderFields.*;

import com.b2b.orders.domain.model.PublicationState;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexModel;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import java.util.List;
import org.bson.Document;

/** Indexes of architecture proposal Annex A. {@code createIndexes} is a no-op when an identical index exists. */
public final class OrderIndexes {

    private OrderIndexes() {}

    public static void ensure(MongoCollection<Document> orders) {
        orders.createIndexes(List.of(
                new IndexModel(Indexes.ascending(EVENT_ID), new IndexOptions().name("eventId_1")),
                new IndexModel(Indexes.compoundIndex(Indexes.ascending(STATUS), Indexes.descending(PROCESSED_AT)),
                        new IndexOptions().name("status_1_processedAt_-1")),
                new IndexModel(Indexes.compoundIndex(Indexes.ascending(CLIENT + "." + CLIENT_ID),
                        Indexes.descending(PROCESSED_AT)), new IndexOptions().name("client.clientId_1_processedAt_-1")),
                new IndexModel(Indexes.compoundIndex(Indexes.ascending(PUBLICATION_STATUS),
                        Indexes.ascending(PROCESSED_AT)), new IndexOptions().name("publication.status_1_processedAt_1")
                                .partialFilterExpression(Filters.eq(PUBLICATION_STATUS,
                                        PublicationState.PENDING.name())))));
    }
}
