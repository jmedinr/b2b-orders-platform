package com.b2b.orders.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.MountableFile;

/** M-1, M-2, T-29: the real provisioning script, run inside an ephemeral broker, sets size and timestamp policy. */
@Testcontainers
class TopicProvisioningIT {

    private static final String SCRIPT = "/tmp/create-topics.sh";

    @Container
    /** Inside the container the client port advertises the host mapping; the broker listener on 9093 is reachable. */
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.2")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../infra/kafka/create-topics.sh")), SCRIPT);

    private static ExecResult provision(int partitions) throws Exception {
        return KAFKA.execInContainer("sh", "-c",
                "KAFKA_BOOTSTRAP=localhost:9093 TOPIC_PARTITIONS=" + partitions + " sh " + SCRIPT);
    }

    private static Map<String, String> configOf(String topic) throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            ConfigResource resource = new ConfigResource(ConfigResource.Type.TOPIC, topic);
            Config config = admin.describeConfigs(List.of(resource)).all().get().get(resource);
            return Map.of(
                    "max.message.bytes", config.get("max.message.bytes").value(),
                    "message.timestamp.type", config.get("message.timestamp.type").value(),
                    "retention.ms", config.get("retention.ms").value());
        }
    }

    @Test
    void should_create_the_topics_with_size_and_timestamp_policy_and_be_idempotent_and_strict_on_partitions()
            throws Exception {
        ExecResult first = provision(3);
        assertThat(first.getExitCode()).describedAs(first.getStderr()).isZero();
        ExecResult again = provision(3);
        assertThat(again.getExitCode()).describedAs(again.getStderr()).isZero();

        assertThat(configOf("orders.created.v1")).containsEntry("max.message.bytes", "262144")
                .containsEntry("message.timestamp.type", "LogAppendTime").containsEntry("retention.ms", "604800000");
        assertThat(configOf("orders.processed.v1")).containsEntry("max.message.bytes", "262144")
                .containsEntry("message.timestamp.type", "LogAppendTime");
        assertThat(configOf("orders.processing.dlt")).containsEntry("max.message.bytes", "524288")
                .containsEntry("message.timestamp.type", "LogAppendTime").containsEntry("retention.ms", "1209600000");

        assertThat(provision(5).getExitCode()).isNotZero();
    }
}
