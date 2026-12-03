package com.b2b.orders.infrastructure.kafka;

import static com.b2b.orders.infrastructure.persistence.ResultFixtures.approved;
import static com.b2b.orders.infrastructure.persistence.ResultFixtures.rejected;
import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.domain.event.OrderResultEvent;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** What the publisher really writes to orders.processed.v1 must satisfy the contract the consumers rely on. */
class ProcessedEventContractTest {

    private static final Path SCHEMA = Path.of("..", "contracts", "events", "orders.processed.v1.schema.json");
    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonSchema schema;

    @BeforeAll
    static void loadSchema() throws IOException {
        schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
                .getSchema(Files.readString(SCHEMA));
    }

    private static Set<String> violations(ProcessedOrder processed) throws IOException {
        JsonNode published = JSON.readTree(KafkaResultPublisher.serialize(OrderResultEvent.from(processed)));
        return schema.validate(published).stream().map(Object::toString).collect(java.util.stream.Collectors.toSet());
    }

    @Test
    void should_publish_an_approved_result_that_satisfies_the_schema() throws IOException {
        assertThat(violations(approved("ORD-1", "evt-1", 1))).isEmpty();
    }

    @Test
    void should_publish_a_rejected_result_that_satisfies_the_schema() throws IOException {
        assertThat(violations(rejected("ORD-1", "evt-1", 1))).isEmpty();
    }

    @Test
    void should_detect_a_payload_that_breaks_the_contract() throws IOException {
        JsonNode broken = JSON.readTree("{\"eventId\":\"x\"}");

        assertThat(schema.validate(broken)).isNotEmpty();
    }
}
