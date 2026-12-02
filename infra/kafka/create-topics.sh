#!/bin/sh
# One-shot topic provisioning. Topics are created explicitly (broker auto-creation is disabled)
# so partitions and retention are a reviewed decision, not an accident of the first producer.
set -eu

BOOTSTRAP="${KAFKA_BOOTSTRAP:-kafka:9092}"
PARTITIONS="${TOPIC_PARTITIONS:-3}"
REPLICATION="${TOPIC_REPLICATION_FACTOR:-1}"
TOPICS_BIN=/opt/kafka/bin/kafka-topics.sh

create_topic() {
  name="$1"
  retention_ms="$2"
  "$TOPICS_BIN" --bootstrap-server "$BOOTSTRAP" --create --if-not-exists \
    --topic "$name" --partitions "$PARTITIONS" --replication-factor "$REPLICATION" \
    --config "retention.ms=$retention_ms"
}

SEVEN_DAYS_MS=604800000
FOURTEEN_DAYS_MS=1209600000   # DLT keeps messages longer: replay needs time for diagnosis

create_topic orders.created.v1 "$SEVEN_DAYS_MS"
create_topic orders.processed.v1 "$SEVEN_DAYS_MS"
create_topic orders.processing.dlt "$FOURTEEN_DAYS_MS"

"$TOPICS_BIN" --bootstrap-server "$BOOTSTRAP" --describe --topic 'orders\..*'
echo "Topics ready."
