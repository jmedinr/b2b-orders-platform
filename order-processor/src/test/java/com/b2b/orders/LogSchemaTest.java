package com.b2b.orders;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Guards the platform log schema shared by the three services (README "Logs"). The `[@timestamp]` rename in
 * application.yml is easy to break silently: this test fails if it does.
 */
@SpringBootTest
@ActiveProfiles("web-only")
@ExtendWith(OutputCaptureExtension.class)
class LogSchemaTest {

    private static final String PROBE_MESSAGE = "log-schema-probe";

    @Test
    void logLinesFollowThePlatformSchema(CapturedOutput output) throws Exception {
        LoggerFactory.getLogger(LogSchemaTest.class).info(PROBE_MESSAGE);

        String line = Arrays.stream(output.getOut().split("\\R"))
                .filter(candidate -> candidate.contains(PROBE_MESSAGE))
                .findFirst()
                .orElseThrow(() -> new AssertionError("probe log line not found"));
        JsonNode json = new ObjectMapper().readTree(line);

        assertThat(json.path("level").asText()).isEqualTo("INFO");
        assertThat(json.path("service").asText()).isEqualTo("order-processor");
        assertThat(json.path("message").asText()).isEqualTo(PROBE_MESSAGE);
        assertThat(OffsetDateTime.parse(json.path("timestamp").asText())).isNotNull();
        assertThat(json.has("@timestamp")).as("legacy key must be renamed").isFalse();
        assertThat(json.has("@version")).isFalse();
        assertThat(json.has("level_value")).isFalse();
    }
}
