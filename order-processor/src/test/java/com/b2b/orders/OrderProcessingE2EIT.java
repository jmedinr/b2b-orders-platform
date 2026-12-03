package com.b2b.orders;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.bson.Document;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.containers.MongoDBContainer;

/**
 * Phase 3 verification: the whole slice (Kafka, MongoDB, WireMock standing for the two internal APIs) through the real
 * Spring context. Happy path and business rejection; the failure scenarios are the Phase 4 E2E.
 */
@Testcontainers
@SpringBootTest
class OrderProcessingE2EIT {

    private static final String CREATED = "orders.created.v1";
    private static final String PROCESSED = "orders.processed.v1";
    private static final String DLT = "orders.processing.dlt";

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.2");

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:8.0.38");

    @RegisterExtension
    static WireMockExtension apis =
            WireMockExtension.newInstance().options(WireMockConfiguration.wireMockConfig().dynamicPort()).build();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("order-processor.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("order-processor.mongodb.uri", () -> MONGO.getConnectionString() + "/?directConnection=true");
        registry.add("order-processor.mongodb.database", () -> "e2e");
        registry.add("order-processor.http.clients-base-url", apis::baseUrl);
        registry.add("order-processor.http.products-base-url", apis::baseUrl);
        registry.add("order-processor.kafka.concurrency", () -> "1");
    }

    @BeforeAll
    static void topics() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(CREATED, 1, (short) 1), new NewTopic(PROCESSED, 1, (short) 1),
                    new NewTopic(DLT, 1, (short) 1))).all().get();
        }
    }

    private static String event(String orderId, String eventId, String clientId) {
        return """
                {"eventId":"%s","eventVersion":1,"occurredAt":"2026-09-18T15:42:10Z","orderId":"%s","market":"MX",
                 "currency":"MXN","clientId":"%s","channel":"C1",
                 "items":[{"productId":"PRD-001","quantity":24,"unitPrice":35.5},{"productId":"PRD-008","quantity":12,"unitPrice":82.0}]}
                """.formatted(eventId, orderId, clientId);
    }

    private static void stubApis(String clientId, String clientStatus) {
        apis.stubFor(get(urlPathEqualTo("/clients/" + clientId)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("""
                        {"clientId":"%s","name":"Distribuidora","status":"%s","segment":"WHOLESALE",
                         "taxRegime":"GENERAL","market":"MX"}
                        """.formatted(clientId, clientStatus))));
        for (String product : List.of("PRD-001", "PRD-008")) {
            apis.stubFor(get(urlPathEqualTo("/products/" + product)).willReturn(aResponse().withStatus(200)
                    .withHeader("Content-Type", "application/json").withBody("""
                            {"productId":"%s","name":"Bebida","sku":"SKU-%s","status":"ACTIVE","taxCategory":"STANDARD"}
                            """.formatted(product, product))));
        }
    }

    private static void publish(String orderId, String payload) throws Exception {
        try (KafkaProducer<byte[], byte[]> producer = new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class))) {
            producer.send(new ProducerRecord<>(CREATED, orderId.getBytes(StandardCharsets.UTF_8),
                    payload.getBytes(StandardCharsets.UTF_8))).get();
        }
    }

    private static JsonNode resultFor(String orderId) throws Exception {
        List<ConsumerRecord<byte[], byte[]>> found = new ArrayList<>();
        try (KafkaConsumer<byte[], byte[]> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "reader-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class))) {
            consumer.subscribe(List.of(PROCESSED));
            await().atMost(Duration.ofSeconds(60)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(r -> {
                    if (orderId.equals(new String(r.key(), StandardCharsets.UTF_8))) {
                        found.add(r);
                    }
                });
                return !found.isEmpty();
            });
        }
        return new ObjectMapper().readTree(found.getFirst().value());
    }

    private static Document stored(String orderId) {
        try (MongoClient client = MongoClients.create(MONGO.getConnectionString() + "/?directConnection=true")) {
            return client.getDatabase("e2e").getCollection("orders").find(new Document("_id", orderId)).first();
        }
    }

    @Test
    void should_approve_a_valid_order_persist_it_and_publish_the_result() throws Exception {
        stubApis("CLI-99821", "ACTIVE");

        publish("ORD-MX-000147", event("ORD-MX-000147", "evt-approve-1", "CLI-99821"));

        JsonNode result = resultFor("ORD-MX-000147");
        assertThat(result.get("status").asText()).isEqualTo("APPROVED");
        assertThat(result.get("sourceEventId").asText()).isEqualTo("evt-approve-1");
        assertThat(result.get("reason").isNull()).isTrue();
        JsonNode totals = result.get("totals");
        assertThat(totals.get("grossSubtotal").decimalValue()).isEqualByComparingTo("1836.00");
        assertThat(totals.get("discount").decimalValue()).isEqualByComparingTo("25.56");
        assertThat(totals.get("netSubtotal").decimalValue()).isEqualByComparingTo("1810.44");
        assertThat(totals.get("tax").decimalValue()).isEqualByComparingTo("289.67");
        assertThat(totals.get("grandTotal").decimalValue()).isEqualByComparingTo("2100.11");

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Document document = stored("ORD-MX-000147");
            assertThat(document.getString("status")).isEqualTo("APPROVED");
            assertThat(document.get("publication", Document.class).getString("status")).isEqualTo("PUBLISHED");
            assertThat(document.get("publication", Document.class).getString("eventId"))
                    .isEqualTo(result.get("eventId").asText());
            assertThat(document.get("trace", Document.class).getString("topic")).isEqualTo(CREATED);
        });
    }

    @Test
    void should_reject_an_order_of_a_blocked_client_without_totals() throws Exception {
        stubApis("CLI-BLOCKED", "BLOCKED");

        publish("ORD-MX-000148", event("ORD-MX-000148", "evt-reject-1", "CLI-BLOCKED"));

        JsonNode result = resultFor("ORD-MX-000148");
        assertThat(result.get("status").asText()).isEqualTo("REJECTED");
        assertThat(result.get("totals").isNull()).isTrue();
        assertThat(result.get("reason").get("code").asText()).isEqualTo("CLIENT_BLOCKED");
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Document document = stored("ORD-MX-000148");
            assertThat(document.getString("status")).isEqualTo("REJECTED");
            assertThat(document.get("publication", Document.class).getString("status")).isEqualTo("PUBLISHED");
        });
    }
}
