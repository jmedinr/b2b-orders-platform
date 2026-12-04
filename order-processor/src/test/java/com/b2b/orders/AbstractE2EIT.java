package com.b2b.orders;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import io.micrometer.core.instrument.MeterRegistry;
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
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.bson.Document;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/**
 * The whole slice (Kafka, MongoDB, WireMock standing for the two internal APIs) through the real Spring context.
 * Each subclass gets its own ephemeral containers; the context is dropped afterwards so a cached listener never
 * points to containers that no longer exist.
 */
@Testcontainers
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class AbstractE2EIT {

    static final String CREATED = "orders.created.v1";
    static final String PROCESSED = "orders.processed.v1";
    static final String DLT = "orders.processing.dlt";
    static final String DB = "e2e";
    private static final Duration WAIT = Duration.ofSeconds(60);
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    MeterRegistry meters;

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
        registry.add("order-processor.cache.products.ttl", () -> "0s"); // every scenario must reach the stubbed API
        registry.add("order-processor.mongodb.uri", () -> MONGO.getConnectionString() + "/?directConnection=true");
        registry.add("order-processor.mongodb.database", () -> DB);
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

    static String event(String orderId, String eventId, long version, String clientId) {
        return """
                {"eventId":"%s","eventVersion":%d,"occurredAt":"2026-09-18T15:42:10Z","orderId":"%s","market":"MX",
                 "currency":"MXN","clientId":"%s","channel":"C1",
                 "items":[{"productId":"PRD-001","quantity":24,"unitPrice":35.5},{"productId":"PRD-008","quantity":12,"unitPrice":82.0}]}
                """.formatted(eventId, version, orderId, clientId);
    }

    static void stubApis(String clientId, String clientStatus) {
        apis.stubFor(get(urlPathEqualTo("/clients/" + clientId)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("""
                        {"clientId":"%s","name":"Distribuidora","status":"%s","segment":"WHOLESALE",
                         "taxRegime":"GENERAL","market":"MX"}
                        """.formatted(clientId, clientStatus))));
        stubProducts();
    }

    static void stubProducts() {
        for (String product : List.of("PRD-001", "PRD-008")) {
            apis.stubFor(get(urlPathEqualTo("/products/" + product)).willReturn(aResponse().withStatus(200)
                    .withHeader("Content-Type", "application/json").withBody("""
                            {"productId":"%s","name":"Bebida","sku":"SKU-%s","status":"ACTIVE","taxCategory":"STANDARD"}
                            """.formatted(product, product))));
        }
    }

    static void stubClientStatus(String clientId, int status) {
        stubProducts();
        apis.stubFor(get(urlPathEqualTo("/clients/" + clientId)).willReturn(aResponse().withStatus(status)));
    }

    static void publish(String orderId, String payload) throws Exception {
        try (KafkaProducer<byte[], byte[]> producer = new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class))) {
            producer.send(new ProducerRecord<>(CREATED, orderId.getBytes(StandardCharsets.UTF_8),
                    payload.getBytes(StandardCharsets.UTF_8))).get();
        }
    }

    /**
     * Waits until at least {@code atLeast} records of the topic carry the order as key, then drains up to the end of
     * the topic as it was at that moment, so "exactly N" and "none" assertions do not miss late records.
     */
    static List<ConsumerRecord<byte[], byte[]>> recordsFor(String topic, String orderId, int atLeast) {
        List<ConsumerRecord<byte[], byte[]>> found = new ArrayList<>();
        try (KafkaConsumer<byte[], byte[]> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "reader-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class))) {
            consumer.subscribe(List.of(topic));
            await().atMost(WAIT).until(() -> {
                collect(consumer.poll(Duration.ofMillis(200)), orderId, found);
                return found.size() >= atLeast && !consumer.assignment().isEmpty();
            });
            Map<TopicPartition, Long> end = consumer.endOffsets(consumer.assignment());
            await().atMost(WAIT).until(() -> {
                collect(consumer.poll(Duration.ofMillis(200)), orderId, found);
                return end.entrySet().stream().allMatch(e -> consumer.position(e.getKey()) >= e.getValue());
            });
        }
        return found;
    }

    private static void collect(ConsumerRecords<byte[], byte[]> polled, String orderId,
            List<ConsumerRecord<byte[], byte[]>> found) {
        polled.forEach(r -> {
            if (orderId.equals(new String(r.key(), StandardCharsets.UTF_8))) {
                found.add(r);
            }
        });
    }

    static JsonNode resultFor(String orderId) throws Exception {
        return JSON.readTree(recordsFor(PROCESSED, orderId, 1).getFirst().value());
    }

    static JsonNode json(ConsumerRecord<byte[], byte[]> record) throws Exception {
        return JSON.readTree(record.value());
    }

    static String header(ConsumerRecord<byte[], byte[]> record, String name) {
        return new String(record.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }

    static Document stored(String orderId) {
        try (MongoClient client = MongoClients.create(MONGO.getConnectionString() + "/?directConnection=true")) {
            return client.getDatabase(DB).getCollection("orders").find(new Document("_id", orderId)).first();
        }
    }

    static void update(String orderId, Document set) {
        try (MongoClient client = MongoClients.create(MONGO.getConnectionString() + "/?directConnection=true")) {
            client.getDatabase(DB).getCollection("orders")
                    .updateOne(new Document("_id", orderId), new Document("$set", set));
        }
    }
}
