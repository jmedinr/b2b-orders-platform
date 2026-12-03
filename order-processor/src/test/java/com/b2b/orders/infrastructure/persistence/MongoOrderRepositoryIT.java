package com.b2b.orders.infrastructure.persistence;

import static com.b2b.orders.infrastructure.persistence.ResultFixtures.approved;
import static com.b2b.orders.infrastructure.persistence.ResultFixtures.failure;
import static com.b2b.orders.infrastructure.persistence.ResultFixtures.rejected;
import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.port.out.FailureSaveOutcome;
import com.b2b.orders.application.port.out.SaveOutcome;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.domain.model.PublicationState;
import com.b2b.orders.infrastructure.observability.MdcKeys;
import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** RF-10, RF-13..17, RNF-05, RS-12: the conditional writes against a real replica set, with real concurrency. */
@Testcontainers
class MongoOrderRepositoryIT {

    private static final Instant NOW = Instant.parse("2026-09-18T15:42:11.003Z");

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:8.0.38");

    private static MongoClient client;
    private MongoCollection<Document> orders;
    private MongoOrderRepository repository;

    @BeforeAll
    static void connect() {
        client = MongoClientFactory.create(new MongoProperties(
                MONGO.getConnectionString() + "/?directConnection=true", "orders-it", "orders",
                java.time.Duration.ofSeconds(2), java.time.Duration.ofSeconds(3), java.time.Duration.ofSeconds(5)));
    }

    @AfterAll
    static void disconnect() {
        client.close();
    }

    @BeforeEach
    void freshCollection() {
        orders = client.getDatabase("orders-it").getCollection("orders-" + UUID.randomUUID());
        repository = new MongoOrderRepository(orders, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static String id() {
        return "ORD-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private Document raw(String orderId) {
        return orders.find(new Document("_id", orderId)).first();
    }

    @SafeVarargs
    private static <T> List<T> concurrently(Callable<T>... tasks) throws Exception {
        CyclicBarrier start = new CyclicBarrier(tasks.length);
        try (ExecutorService pool = Executors.newFixedThreadPool(tasks.length)) {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }

    @Test
    void should_store_the_annex_a_document_with_decimal128_money_and_a_pending_publication() {
        String orderId = id();
        MDC.put(MdcKeys.CORRELATION_ID, "evt-1");
        MDC.put(MdcKeys.TOPIC, "orders.created.v1");
        MDC.put(MdcKeys.PARTITION, "1");
        MDC.put(MdcKeys.OFFSET, "4521");
        try {
            assertThat(repository.save(approved(orderId, "evt-1", 1))).isInstanceOf(SaveOutcome.Saved.class);
        } finally {
            MDC.clear();
        }

        Document stored = raw(orderId);
        assertThat(stored.getInteger("schemaVersion")).isEqualTo(1);
        assertThat(stored.getString("status")).isEqualTo("APPROVED");
        assertThat(stored.getDate("occurredAt").toInstant()).isEqualTo(ResultFixtures.OCCURRED_AT);
        assertThat(stored.get("totals", Document.class).get("grandTotal")).isInstanceOf(Decimal128.class);
        assertThat(stored.getList("lines", Document.class).getFirst().get("unitPrice")).isInstanceOf(Decimal128.class);
        assertThat(stored.get("client", Document.class).containsKey("name")).isFalse();
        Document publication = stored.get("publication", Document.class);
        assertThat(publication.getString("status")).isEqualTo("PENDING");
        assertThat(publication.getString("eventId")).isEqualTo("out-evt-1");
        assertThat(publication.get("payload", Document.class).getString("sourceEventId")).isEqualTo("evt-1");
        assertThat(stored.get("trace", Document.class)).containsEntry("partition", 1L).containsEntry("offset", 4521L)
                .containsEntry("correlationId", "evt-1");
        assertThat(stored.get("lastTechnicalFailure")).isNull();
    }

    @Test
    void should_read_back_exactly_what_it_stored() {
        String orderId = id();
        ProcessedOrder approved = approved(orderId, "evt-1", 1);

        repository.save(approved);

        assertThat(repository.findCurrent(orderId)).get().satisfies(found -> {
            assertThat(found.processed()).isEqualTo(approved);
            assertThat(found.publication()).isEqualTo(PublicationState.PENDING);
        });
    }

    @Test
    void should_recognise_a_sequential_duplicate_and_complete_its_publication_once() {
        String orderId = id();
        ProcessedOrder first = approved(orderId, "evt-1", 1);
        repository.save(first);

        assertThat(repository.save(first)).isInstanceOf(SaveOutcome.DuplicatePendingPublication.class);
        repository.markPublished(orderId, "out-evt-1");
        assertThat(repository.save(first)).isInstanceOf(SaveOutcome.DuplicatePublished.class);

        Document publication = raw(orderId).get("publication", Document.class);
        assertThat(publication.getString("status")).isEqualTo("PUBLISHED");
        assertThat(publication.getDate("publishedAt").toInstant()).isEqualTo(NOW);
    }

    @Test
    void should_produce_one_effect_when_two_threads_send_the_same_event() throws Exception {
        for (int round = 0; round < 10; round++) {
            String orderId = id();
            ProcessedOrder event = approved(orderId, "evt-1", 1);

            List<SaveOutcome> outcomes = concurrently(() -> repository.save(event), () -> repository.save(event));

            assertThat(outcomes).hasSize(2);
            assertThat(outcomes.stream().filter(SaveOutcome.Saved.class::isInstance)).hasSize(1);
            assertThat(outcomes.stream().filter(o -> o instanceof SaveOutcome.DuplicatePendingPublication)).hasSize(1);
            assertThat(orders.countDocuments(new Document("_id", orderId))).isEqualTo(1);
        }
    }

    @Test
    void should_let_the_first_event_win_and_flag_the_second_when_two_events_share_a_version() throws Exception {
        for (int round = 0; round < 10; round++) {
            String orderId = id();
            ProcessedOrder a = approved(orderId, "evt-A", 1);
            ProcessedOrder b = approved(orderId, "evt-B", 1);

            List<SaveOutcome> outcomes = concurrently(() -> repository.save(a), () -> repository.save(b));

            assertThat(outcomes.stream().filter(SaveOutcome.Saved.class::isInstance)).hasSize(1);
            assertThat(outcomes.stream().filter(SaveOutcome.VersionConflict.class::isInstance)).hasSize(1);
            String winner = outcomes.getFirst() instanceof SaveOutcome.Saved ? "evt-A" : "evt-B";
            assertThat(raw(orderId).getString("eventId")).isEqualTo(winner);
        }
    }

    @Test
    void should_end_on_the_higher_version_when_v1_and_v2_are_inserted_at_the_same_time() throws Exception {
        for (int round = 0; round < 20; round++) {
            String orderId = id();
            ProcessedOrder v1 = approved(orderId, "evt-1", 1);
            ProcessedOrder v2 = rejected(orderId, "evt-2", 2);

            List<SaveOutcome> outcomes = concurrently(() -> repository.save(v1), () -> repository.save(v2));

            assertThat(outcomes.get(1)).isInstanceOf(SaveOutcome.Saved.class);
            assertThat(outcomes.get(0)).isInstanceOfAny(SaveOutcome.Saved.class, SaveOutcome.Stale.class);
            assertThat(raw(orderId).getLong("eventVersion")).isEqualTo(2L);
            assertThat(raw(orderId).getString("status")).isEqualTo("REJECTED");
        }
    }

    @Test
    void should_discard_an_older_version_and_replace_the_whole_document_with_a_newer_one() {
        String orderId = id();
        repository.save(approved(orderId, "evt-1", 1));

        assertThat(repository.save(rejected(orderId, "evt-2", 2))).isInstanceOf(SaveOutcome.Saved.class);
        Document replaced = raw(orderId);
        assertThat(replaced.get("totals")).isNull();
        assertThat(replaced.getList("lines", Document.class).getFirst().containsKey("grossSubtotal")).isFalse();
        assertThat(replaced.get("publication", Document.class).getString("eventId")).isEqualTo("out-evt-2");

        assertThat(repository.save(approved(orderId, "evt-0", 1))).isInstanceOf(SaveOutcome.Stale.class);
        assertThat(raw(orderId).getString("eventId")).isEqualTo("evt-2");
    }

    @Test
    void should_mark_published_only_the_publication_it_was_asked_about() {
        String orderId = id();
        repository.save(approved(orderId, "evt-1", 1));
        repository.save(rejected(orderId, "evt-2", 2));

        repository.markPublished(orderId, "out-evt-1");
        assertThat(raw(orderId).get("publication", Document.class).getString("status")).isEqualTo("PENDING");

        repository.markPublished(orderId, "out-evt-2");
        assertThat(raw(orderId).get("publication", Document.class).getString("status")).isEqualTo("PUBLISHED");
    }

    @Test
    void should_let_the_same_event_replace_its_own_technical_failure() {
        String orderId = id();
        assertThat(repository.saveTechnicalFailure(failure(orderId, "evt-1", 1)))
                .isInstanceOf(FailureSaveOutcome.Saved.class);
        assertThat(raw(orderId).get("publication", Document.class).getString("status")).isEqualTo("NOT_REQUIRED");
        assertThat(repository.saveTechnicalFailure(failure(orderId, "evt-1", 1)))
                .isInstanceOf(FailureSaveOutcome.Saved.class);

        assertThat(repository.save(approved(orderId, "evt-1", 1))).isInstanceOf(SaveOutcome.Saved.class);
        assertThat(raw(orderId).getString("status")).isEqualTo("APPROVED");
        assertThat(repository.saveTechnicalFailure(failure(orderId, "evt-1", 1)))
                .isInstanceOf(FailureSaveOutcome.Duplicate.class);
    }

    @Test
    void should_annotate_instead_of_replacing_when_a_newer_version_fails_over_a_result() {
        String orderId = id();
        repository.save(approved(orderId, "evt-1", 1));
        repository.markPublished(orderId, "out-evt-1");

        assertThat(repository.saveTechnicalFailure(failure(orderId, "evt-2", 2)))
                .isInstanceOf(FailureSaveOutcome.AnnotatedExistingResult.class);

        Document stored = raw(orderId);
        assertThat(stored.getString("status")).isEqualTo("APPROVED");
        assertThat(stored.getLong("eventVersion")).isEqualTo(1L);
        assertThat(stored.get("publication", Document.class).getString("status")).isEqualTo("PUBLISHED");
        assertThat(stored.get("lastTechnicalFailure", Document.class).getString("eventId")).isEqualTo("evt-2");
        assertThat(repository.save(approved(orderId, "evt-2", 2))).isInstanceOf(SaveOutcome.Saved.class);
    }

    @Test
    void should_classify_a_failure_that_is_stale_or_conflicting() {
        String orderId = id();
        repository.save(approved(orderId, "evt-2", 2));

        assertThat(repository.saveTechnicalFailure(failure(orderId, "evt-1", 1)))
                .isInstanceOf(FailureSaveOutcome.Stale.class);
        assertThat(repository.saveTechnicalFailure(failure(orderId, "evt-other", 2)))
                .isInstanceOf(FailureSaveOutcome.VersionConflict.class);
    }

    @Test
    void should_replace_an_older_failure_with_a_newer_one() {
        String orderId = id();
        repository.saveTechnicalFailure(failure(orderId, "evt-1", 1));

        assertThat(repository.saveTechnicalFailure(failure(orderId, "evt-2", 2)))
                .isInstanceOf(FailureSaveOutcome.Saved.class);
        assertThat(raw(orderId).getString("eventId")).isEqualTo("evt-2");
    }

    @Test
    void should_create_the_annex_a_indexes_idempotently() {
        OrderIndexes.ensure(orders);
        OrderIndexes.ensure(orders);

        List<Document> indexes = orders.listIndexes().into(new ArrayList<>());
        assertThat(indexes).extracting(index -> index.getString("name")).containsExactlyInAnyOrder("_id_",
                "eventId_1", "status_1_processedAt_-1", "client.clientId_1_processedAt_-1",
                "publication.status_1_processedAt_1");
        assertThat(indexes.stream().filter(i -> i.getString("name").startsWith("publication"))
                .findFirst().orElseThrow().get("partialFilterExpression", Document.class))
                .containsEntry("publication.status", "PENDING");
    }
}
