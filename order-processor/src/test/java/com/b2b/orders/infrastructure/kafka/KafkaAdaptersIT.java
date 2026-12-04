package com.b2b.orders.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.b2b.orders.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.application.support.RecordingMetrics;
import com.b2b.orders.application.port.in.ProcessingOutcome;
import com.b2b.orders.application.port.out.TransientInfrastructureException;
import com.b2b.orders.domain.model.FailureCategory;
import com.b2b.orders.domain.validation.InvalidOrderException;
import com.b2b.orders.domain.validation.OrderDraft;
import com.b2b.orders.domain.validation.ValidationError;
import com.b2b.orders.domain.validation.ValidationErrorCode;
import com.b2b.orders.infrastructure.persistence.ResultFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/**
 * RF-11, RF-12, RF-21, RF-22, RNF-02, RNF-03, RS-07, RS-20: listener, DLT and error policy against a real broker
 * (apache/kafka:4.3.2, as in docker-compose.yml), with a scripted use case standing in for the business logic.
 */
@Testcontainers
class KafkaAdaptersIT {

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.2");

    private static final String VALID = """
            {"eventId":"evt-1","eventVersion":1,"orderId":"ORD-1","market":"MX","currency":"MXN","clientId":"CLI-1",
             "channel":"C1","items":[{"productId":"PRD-001","quantity":24,"unitPrice":35.5}]}
            """;

    private String created;
    private String processed;
    private String dlt;
    private String group;
    private final List<OrderDraft> seen = new CopyOnWriteArrayList<>();
    private volatile Function<OrderDraft, ProcessingOutcome> script = draft -> ProcessingOutcome.APPROVED;
    private AnnotationConfigApplicationContext context;
    private KafkaProducer<byte[], byte[]> producer;

    @BeforeEach
    void start() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        created = "created-" + suffix;
        processed = "processed-" + suffix;
        dlt = "dlt-" + suffix;
        group = "group-" + suffix;
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(created, 1, (short) 1), new NewTopic(processed, 1, (short) 1),
                    new NewTopic(dlt, 1, (short) 1))).all().get();
        }
        producer = new KafkaProducer<>(Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class));
        context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "order-processor.kafka.created-topic", created,
                "order-processor.kafka.listener-auto-startup", "true")));
        register();
        context.refresh();
    }

    @AfterEach
    void stop() {
        context.close();
        producer.close();
    }

    private OrderKafkaProperties properties() {
        return new OrderKafkaProperties(KAFKA.getBootstrapServers(), group, created, processed, dlt, 1, true, 3,
                Duration.ofMillis(300_000), 1_048_576, 262_144, Duration.ofSeconds(5), Duration.ofSeconds(12),
                Duration.ofSeconds(15), Duration.ofSeconds(5), Duration.ofMillis(200), Duration.ofSeconds(1),
                Duration.ofMillis(100), 3);
    }

    @Configuration
    @EnableKafka
    static class KafkaEnabled {}

    private void register() {
        context.registerBean(PropertySourcesPlaceholderConfigurer.class, PropertySourcesPlaceholderConfigurer::new);
        context.register(KafkaEnabled.class);
        context.registerBean("template", KafkaTemplate.class, () -> KafkaInfrastructure.template(properties()));
        context.registerBean(KafkaConstants.CONTAINER_FACTORY, ConcurrentKafkaListenerContainerFactory.class,
                () -> KafkaInfrastructure.containerFactory(properties(), template(), () -> UUID.randomUUID().toString(),
                        new RecordingMetrics(), Clock.systemUTC()));
        context.registerBean("listener", OrderCreatedListener.class, () -> {
            ProcessOrderUseCase useCase = (draft, trace) -> {
                seen.add(draft);
                return script.apply(draft);
            };
            return KafkaInfrastructure.listener(useCase, template(), properties(), () -> UUID.randomUUID().toString(),
                    new RecordingMetrics(), Clock.systemUTC());
        });
        context.registerBean("publisher", KafkaResultPublisher.class,
                () -> KafkaInfrastructure.resultPublisher(template(), properties()));
    }

    @SuppressWarnings("unchecked")
    private KafkaTemplate<String, byte[]> template() {
        return context.getBean("template", KafkaTemplate.class);
    }

    private void send(String key, String value, Map<String, String> headers) throws Exception {
        ProducerRecord<byte[], byte[]> record = new ProducerRecord<>(created, null,
                key == null ? null : key.getBytes(StandardCharsets.UTF_8), value.getBytes(StandardCharsets.UTF_8));
        headers.forEach((name, content) -> record.headers().add(name, content.getBytes(StandardCharsets.UTF_8)));
        producer.send(record).get();
    }

    private List<ConsumerRecord<byte[], byte[]>> read(String topic, int expected) {
        List<ConsumerRecord<byte[], byte[]>> records = new ArrayList<>();
        try (KafkaConsumer<byte[], byte[]> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "reader-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class))) {
            consumer.subscribe(List.of(topic));
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
                return records.size() >= expected;
            });
            consumer.poll(Duration.ofMillis(300)).forEach(records::add);
        }
        return records;
    }

    private void assertCommitted(long expectedNextOffset) throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                Map<TopicPartition, OffsetAndMetadata> offsets =
                        admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get();
                assertThat(offsets.get(new TopicPartition(created, 0))).isNotNull()
                        .extracting(OffsetAndMetadata::offset).isEqualTo(expectedNextOffset);
            });
        }
    }

    private static String header(ConsumerRecord<byte[], byte[]> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    @Test
    void should_process_a_valid_message_hand_the_domain_exact_decimals_and_commit_the_offset() throws Exception {
        send("ORD-1", VALID, Map.of());

        await().atMost(Duration.ofSeconds(30)).until(() -> !seen.isEmpty());
        assertThat(seen.getFirst().items().getFirst().unitPrice()).isEqualTo(new java.math.BigDecimal("35.5"));
        assertCommitted(1);
        assertThat(read(dlt, 0)).isEmpty();
    }

    @Test
    void should_accept_a_message_without_key() throws Exception {
        send(null, VALID, Map.of());

        await().atMost(Duration.ofSeconds(30)).until(() -> !seen.isEmpty());
        assertCommitted(1);
    }

    @Test
    void should_send_a_validation_failure_to_the_dlt_with_the_original_bytes_and_only_our_headers() throws Exception {
        script = draft -> {
            throw new InvalidOrderException(List.of(new ValidationError(ValidationErrorCode.ITEMS_EMPTY, "items")));
        };
        send("ORD-1", VALID, Map.of("x-error-category", "FAKE", "kafka_dlt-exception-stacktrace", "trace",
                "__TypeId__", "x"));

        ConsumerRecord<byte[], byte[]> dead = read(dlt, 1).getFirst();
        assertThat(new String(dead.value(), StandardCharsets.UTF_8)).isEqualTo(VALID);
        assertThat(new String(dead.key(), StandardCharsets.UTF_8)).isEqualTo("ORD-1");
        assertThat(header(dead, "x-original-topic")).isEqualTo(created);
        assertThat(header(dead, "x-original-partition")).isEqualTo("0");
        assertThat(header(dead, "x-original-offset")).isEqualTo("0");
        assertThat(header(dead, "x-order-id")).isEqualTo("ORD-1");
        assertThat(header(dead, "x-event-id")).isEqualTo("evt-1");
        assertThat(header(dead, "x-error-category")).isEqualTo("VALIDATION_ERROR");
        assertThat(header(dead, "x-error-reason")).isEqualTo("ITEMS_EMPTY:items");
        assertThat(header(dead, "x-attempts")).isEqualTo("1");
        assertThat(header(dead, "x-component")).isEqualTo("order-processor");
        assertThat(header(dead, "x-correlation-id")).isEqualTo("evt-1");
        assertThat(java.time.Instant.parse(header(dead, "x-failed-at"))).isBefore(java.time.Instant.now().plusSeconds(5));
        assertThat(dead.headers().headers("x-error-category")).hasSize(1);
        assertThat(dead.headers().toArray()).extracting(Header::key)
                .noneMatch(key -> key.startsWith("kafka_") || key.startsWith("__"));
        assertCommitted(1);
    }

    @Test
    void should_send_unparseable_bytes_to_the_dlt_keeping_the_original_key_and_no_ids() throws Exception {
        send("some-key", "{not json", Map.of());

        ConsumerRecord<byte[], byte[]> dead = read(dlt, 1).getFirst();
        assertThat(new String(dead.value(), StandardCharsets.UTF_8)).isEqualTo("{not json");
        assertThat(new String(dead.key(), StandardCharsets.UTF_8)).isEqualTo("some-key");
        assertThat(header(dead, "x-error-category")).isEqualTo("VALIDATION_ERROR");
        assertThat(header(dead, "x-order-id")).isNull();
        assertThat(header(dead, "x-event-id")).isNull();
        assertThat(header(dead, "x-correlation-id")).isNotBlank();
        assertThat(seen).isEmpty();
        assertCommitted(1);
    }

    @Test
    void should_send_a_key_that_is_not_the_order_id_to_the_dlt_without_processing_it() throws Exception {
        send("ORD-OTHER", VALID, Map.of());

        ConsumerRecord<byte[], byte[]> dead = read(dlt, 1).getFirst();
        assertThat(header(dead, "x-error-category")).isEqualTo("VALIDATION_ERROR");
        assertThat(seen).isEmpty();
        assertCommitted(1);
    }

    @Test
    void should_never_put_unsafe_identifiers_in_the_dlt_headers() throws Exception {
        script = draft -> {
            throw new InvalidOrderException(List.of(new ValidationError(ValidationErrorCode.INVALID_IDENTIFIER, "eventId")));
        };
        String hostile = VALID.replace("\"evt-1\"", "\"evt\\r\\nx-injected: 1\"");
        send(null, hostile, Map.of());

        ConsumerRecord<byte[], byte[]> dead = read(dlt, 1).getFirst();
        assertThat(header(dead, "x-event-id")).isNull();
        assertThat(header(dead, "x-correlation-id")).doesNotContain("\n");
    }

    @Test
    void should_map_every_non_success_outcome_to_its_dlt_category() throws Exception {
        List<ProcessingOutcome> outcomes = List.of(ProcessingOutcome.VERSION_CONFLICT,
                new ProcessingOutcome.TechnicalFailure(FailureCategory.EXTERNAL_TRANSIENT_EXHAUSTED, "PRODUCTS_API unavailable"),
                new ProcessingOutcome.TechnicalFailure(FailureCategory.EXTERNAL_DEFINITIVE_ERROR, "CLIENTS_API unusable"));
        AtomicInteger next = new AtomicInteger();
        script = draft -> outcomes.get(next.getAndIncrement());
        for (int i = 0; i < outcomes.size(); i++) {
            send("ORD-1", VALID, Map.of());
        }

        List<ConsumerRecord<byte[], byte[]>> dead = read(dlt, 3);
        assertThat(dead).extracting(r -> header(r, "x-error-category")).containsExactly("VERSION_CONFLICT",
                "EXTERNAL_TRANSIENT_EXHAUSTED", "EXTERNAL_DEFINITIVE_ERROR");
        assertCommitted(3);
    }

    @Test
    void should_send_an_oversized_payload_to_the_dlt_without_parsing_it() throws Exception {
        String huge = VALID.replace("\"channel\":\"C1\"", "\"channel\":\"" + "x".repeat(300_000) + "\"");
        send("ORD-1", huge, Map.of());

        ConsumerRecord<byte[], byte[]> dead = read(dlt, 1).getFirst();
        assertThat(header(dead, "x-error-category")).isEqualTo("VALIDATION_ERROR");
        assertThat(header(dead, "x-error-reason")).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(seen).isEmpty();
        assertCommitted(1);
    }

    @Test
    void should_report_the_kafka_delivery_attempt_in_x_attempts_for_a_message_handled_by_the_listener() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        script = draft -> {
            if (calls.incrementAndGet() <= 2) {
                throw new TransientInfrastructureException("no primary");
            }
            return ProcessingOutcome.VERSION_CONFLICT;
        };
        send("ORD-1", VALID, Map.of());

        ConsumerRecord<byte[], byte[]> dead = read(dlt, 1).getFirst();
        assertThat(header(dead, "x-error-category")).isEqualTo("VERSION_CONFLICT");
        assertThat(header(dead, "x-attempts")).isEqualTo("3");
    }

    @Test
    void should_not_use_the_dlt_for_duplicates_or_stale_events() throws Exception {
        script = draft -> ProcessingOutcome.DUPLICATE;
        send("ORD-1", VALID, Map.of());
        script = draft -> ProcessingOutcome.STALE;
        send("ORD-1", VALID, Map.of());

        assertCommitted(2);
        assertThat(read(dlt, 0)).isEmpty();
    }

    @Test
    void should_retry_infrastructure_failures_without_the_dlt_until_they_heal() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        script = draft -> {
            if (calls.incrementAndGet() <= 5) {
                throw new TransientInfrastructureException("no primary");
            }
            return ProcessingOutcome.APPROVED;
        };
        send("ORD-1", VALID, Map.of());

        await().atMost(Duration.ofSeconds(60)).until(() -> calls.get() >= 6);
        assertCommitted(1);
        assertThat(read(dlt, 0)).isEmpty();
    }

    @Test
    void should_cap_unexpected_failures_then_dlt_them_and_keep_the_partition_moving() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        script = draft -> {
            calls.incrementAndGet();
            throw new IllegalStateException("customer@example.com leaked in a bug message");
        };
        send("ORD-1", VALID, Map.of());

        ConsumerRecord<byte[], byte[]> dead = read(dlt, 1).getFirst();
        assertThat(calls.get()).isEqualTo(3);
        assertThat(header(dead, "x-error-category")).isEqualTo("UNEXPECTED_ERROR");
        assertThat(header(dead, "x-attempts")).isEqualTo("3");
        assertThat(header(dead, "x-error-reason")).isEqualTo("java.lang.IllegalStateException")
                .doesNotContain("customer");
        assertThat(header(dead, "x-order-id")).isEqualTo("ORD-1");
        assertThat(new String(dead.value(), StandardCharsets.UTF_8)).isEqualTo(VALID);
        assertCommitted(1);

        script = draft -> ProcessingOutcome.APPROVED;
        send("ORD-2", VALID.replace("ORD-1", "ORD-2").replace("evt-1", "evt-2"), Map.of());
        await().atMost(Duration.ofSeconds(30)).until(() -> seen.size() > 3);
        assertCommitted(2);
    }

    @Test
    void should_publish_the_result_keyed_by_order_id_and_wait_for_the_broker() {
        KafkaResultPublisher publisher = context.getBean(KafkaResultPublisher.class);

        publisher.publish(ResultFixtures.approved("ORD-1", "evt-1", 1));

        ConsumerRecord<byte[], byte[]> result = read(processed, 1).getFirst();
        assertThat(new String(result.key(), StandardCharsets.UTF_8)).isEqualTo("ORD-1");
        assertThat(new String(result.value(), StandardCharsets.UTF_8)).contains("\"status\":\"APPROVED\"",
                "\"eventId\":\"out-evt-1\"", "\"grandTotal\":958.67");
    }
}
