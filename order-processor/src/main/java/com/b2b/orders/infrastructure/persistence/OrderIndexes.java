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

/**
 * Only the index a real query uses: the pending-publication gauge. Reads by order go through {@code _id}. Other
 * Annex A indexes were dropped because no query uses them; add one together with its query.
 */
public final class OrderIndexes {

    private OrderIndexes() {}

    public static void ensure(MongoCollection<Document> orders) {
        orders.createIndexes(List.of(
                new IndexModel(Indexes.compoundIndex(Indexes.ascending(PUBLICATION_STATUS),
                        Indexes.ascending(PROCESSED_AT)), new IndexOptions().name("publication.status_1_processedAt_1")
                                .partialFilterExpression(Filters.eq(PUBLICATION_STATUS,
                                        PublicationState.PENDING.name())))));
    }
}
