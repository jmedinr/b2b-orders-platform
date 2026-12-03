package com.b2b.orders;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.bson.Document;
import org.junit.jupiter.api.Test;

/**
 * Phase 4 verification (architecture proposal section 12): duplicates, version rules, external failures, the PENDING
 * resume and the DLT contract, with the real Kafka, MongoDB and HTTP adapters. Partitions keep per-order ordering, so
 * a sentinel order processed after the scenario proves everything published before it has been handled.
 */
class OrderFailuresE2EIT extends AbstractE2EIT {

    private static final Duration WAIT = Duration.ofSeconds(30);

    private static void settle() throws Exception {
        String sentinel = "ORD-SENTINEL-" + System.nanoTime();
        stubApis("CLI-SENTINEL", "ACTIVE");
        publish(sentinel, event(sentinel, "evt-" + sentinel, 1, "CLI-SENTINEL"));
        resultFor(sentinel);
    }

    private static String approved(String orderId, String eventId, long version) throws Exception {
        stubApis("CLI-OK", "ACTIVE");
        publish(orderId, event(orderId, eventId, version, "CLI-OK"));
        return resultFor(orderId).get("eventId").asText();
    }

    @Test
    void should_publish_one_result_when_the_same_event_arrives_twice() throws Exception {
        String payload = event("ORD-DUP-1", "evt-dup-1", 1, "CLI-OK");
        stubApis("CLI-OK", "ACTIVE");
        publish("ORD-DUP-1", payload);
        resultFor("ORD-DUP-1");

        publish("ORD-DUP-1", payload);
        settle();

        assertThat(recordsFor(PROCESSED, "ORD-DUP-1", 1)).hasSize(1);
        assertThat(recordsFor(DLT, "ORD-DUP-1", 0)).isEmpty();
    }

    @Test
    void should_send_to_the_dlt_when_the_same_version_arrives_with_another_event_id() throws Exception {
        approved("ORD-CONFLICT-1", "evt-conflict-a", 1);
        String conflicting = event("ORD-CONFLICT-1", "evt-conflict-b", 1, "CLI-OK");

        publish("ORD-CONFLICT-1", conflicting);

        ConsumerRecord<byte[], byte[]> dead = recordsFor(DLT, "ORD-CONFLICT-1", 1).getFirst();
        assertThat(header(dead, "x-error-category")).isEqualTo("VERSION_CONFLICT");
        assertThat(header(dead, "x-error-reason")).isEqualTo("SAME_VERSION_DIFFERENT_EVENT_ID");
        assertThat(header(dead, "x-event-id")).isEqualTo("evt-conflict-b");
        assertThat(new String(dead.value(), StandardCharsets.UTF_8)).isEqualTo(conflicting);
        assertThat(stored("ORD-CONFLICT-1").getString("eventId")).isEqualTo("evt-conflict-a");
    }

    @Test
    void should_ignore_an_older_version_that_arrives_after_a_newer_one() throws Exception {
        approved("ORD-STALE-1", "evt-stale-v2", 2);

        publish("ORD-STALE-1", event("ORD-STALE-1", "evt-stale-v1", 1, "CLI-OK"));
        settle();

        assertThat(recordsFor(PROCESSED, "ORD-STALE-1", 1)).hasSize(1);
        assertThat(recordsFor(DLT, "ORD-STALE-1", 0)).isEmpty();
        Document document = stored("ORD-STALE-1");
        assertThat(document.getLong("eventVersion")).isEqualTo(2L);
        assertThat(document.getString("eventId")).isEqualTo("evt-stale-v2");
    }

    @Test
    void should_persist_a_technical_failure_and_send_to_the_dlt_when_an_api_stays_unavailable() throws Exception {
        stubClientStatus("CLI-DOWN", 503);
        String payload = event("ORD-TRANSIENT-1", "evt-transient-1", 1, "CLI-DOWN");

        publish("ORD-TRANSIENT-1", payload);

        ConsumerRecord<byte[], byte[]> dead = recordsFor(DLT, "ORD-TRANSIENT-1", 1).getFirst();
        assertThat(header(dead, "x-error-category")).isEqualTo("EXTERNAL_TRANSIENT_EXHAUSTED");
        assertDltContract(dead, "ORD-TRANSIENT-1", "evt-transient-1", payload);
        assertThat(apis.countRequestsMatching(getRequestedFor(urlPathEqualTo("/clients/CLI-DOWN")).build()).getCount())
                .isEqualTo(3);
        Document document = stored("ORD-TRANSIENT-1");
        assertThat(document.getString("status")).isEqualTo("TECHNICAL_FAILURE");
        assertThat(document.get("publication", Document.class).getString("status")).isEqualTo("NOT_REQUIRED");
        settle();
        assertThat(recordsFor(PROCESSED, "ORD-TRANSIENT-1", 0)).isEmpty();
    }

    @Test
    void should_send_to_the_dlt_without_retrying_when_an_api_answers_a_definitive_error() throws Exception {
        stubClientStatus("CLI-BROKEN", 400);

        publish("ORD-DEFINITIVE-1", event("ORD-DEFINITIVE-1", "evt-definitive-1", 1, "CLI-BROKEN"));

        ConsumerRecord<byte[], byte[]> dead = recordsFor(DLT, "ORD-DEFINITIVE-1", 1).getFirst();
        assertThat(header(dead, "x-error-category")).isEqualTo("EXTERNAL_DEFINITIVE_ERROR");
        assertThat(apis.countRequestsMatching(getRequestedFor(urlPathEqualTo("/clients/CLI-BROKEN")).build()).getCount())
                .isEqualTo(1);
        assertThat(stored("ORD-DEFINITIVE-1").getString("status")).isEqualTo("TECHNICAL_FAILURE");
    }

    @Test
    void should_republish_the_stored_result_without_calling_the_apis_when_publication_was_pending() throws Exception {
        String payload = event("ORD-PENDING-1", "evt-pending-1", 1, "CLI-OK");
        stubApis("CLI-OK", "ACTIVE");
        publish("ORD-PENDING-1", payload);
        String resultEventId = resultFor("ORD-PENDING-1").get("eventId").asText();
        await().atMost(WAIT).untilAsserted(() -> assertThat(
                stored("ORD-PENDING-1").get("publication", Document.class).getString("status")).isEqualTo("PUBLISHED"));
        update("ORD-PENDING-1", new Document("publication.status", "PENDING").append("publication.publishedAt", null)
                .append("processedAt", java.util.Date.from(java.time.Instant.now().minusSeconds(120))));
        int callsBefore = apis.getAllServeEvents().size();
        assertThat(meters.get("orders_publication_pending").gauge().value()).isEqualTo(1.0);

        publish("ORD-PENDING-1", payload);

        List<ConsumerRecord<byte[], byte[]>> results = recordsFor(PROCESSED, "ORD-PENDING-1", 2);
        assertThat(results).hasSize(2);
        JsonNode republished = json(results.get(1));
        assertThat(republished.get("eventId").asText()).isEqualTo(resultEventId);
        assertThat(apis.getAllServeEvents()).hasSize(callsBefore);
        await().atMost(WAIT).untilAsserted(() -> assertThat(
                stored("ORD-PENDING-1").get("publication", Document.class).getString("status")).isEqualTo("PUBLISHED"));
        assertThat(meters.get("orders_publication_pending").gauge().value()).isZero();
    }

    @Test
    void should_keep_the_published_result_and_annotate_the_failure_when_a_newer_version_fails() throws Exception {
        String resultEventId = approved("ORD-OVER-1", "evt-over-v1", 1);
        stubClientStatus("CLI-OK", 503);

        publish("ORD-OVER-1", event("ORD-OVER-1", "evt-over-v2", 2, "CLI-OK"));

        ConsumerRecord<byte[], byte[]> dead = recordsFor(DLT, "ORD-OVER-1", 1).getFirst();
        assertThat(header(dead, "x-error-category")).isEqualTo("EXTERNAL_TRANSIENT_EXHAUSTED");
        Document document = stored("ORD-OVER-1");
        assertThat(document.getString("status")).isEqualTo("APPROVED");
        assertThat(document.getLong("eventVersion")).isEqualTo(1L);
        assertThat(document.get("publication", Document.class).getString("eventId")).isEqualTo(resultEventId);
        assertThat(document.get("lastTechnicalFailure")).isNotNull();
    }

    private static void assertDltContract(ConsumerRecord<byte[], byte[]> dead, String orderId, String eventId,
            String originalPayload) {
        assertThat(new String(dead.value(), StandardCharsets.UTF_8)).isEqualTo(originalPayload);
        assertThat(header(dead, "x-original-topic")).isEqualTo(CREATED);
        assertThat(header(dead, "x-original-partition")).isEqualTo("0");
        assertThat(Long.parseLong(header(dead, "x-original-offset"))).isNotNegative();
        assertThat(header(dead, "x-order-id")).isEqualTo(orderId);
        assertThat(header(dead, "x-event-id")).isEqualTo(eventId);
        assertThat(header(dead, "x-error-reason")).isNotBlank().hasSizeLessThanOrEqualTo(512);
        assertThat(Integer.parseInt(header(dead, "x-attempts"))).isPositive();
        assertThat(header(dead, "x-failed-at")).endsWith("Z");
        assertThat(header(dead, "x-component")).isEqualTo("order-processor");
        assertThat(header(dead, "x-correlation-id")).isNotBlank();
    }
}
