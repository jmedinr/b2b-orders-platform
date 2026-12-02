#!/bin/sh
# One-shot topic provisioning. Topics are created explicitly (broker auto-creation is disabled)
# so partitions and retention are a reviewed decision, not an accident of the first producer.
set -eu

BOOTSTRAP="${KAFKA_BOOTSTRAP:-kafka:9092}"
PARTITIONS="${TOPIC_PARTITIONS:-3}"
REPLICATION="${TOPIC_REPLICATION_FACTOR:-1}"
TOPICS_BIN=/opt/kafka/bin/kafka-topics.sh

SEVEN_DAYS_MS=604800000
FOURTEEN_DAYS_MS=1209600000   # DLT keeps messages longer: replay needs time for diagnosis
READY_ATTEMPTS=30
READY_DELAY_SECONDS=5

# The broker healthcheck only proves the port is open. Protocol-level readiness is checked here, once:
# fail (and keep dependants from starting) if the broker does not answer within ~2.5 minutes.
attempt=1
until "$TOPICS_BIN" --bootstrap-server "$BOOTSTRAP" --list >/dev/null 2>&1; do
  if [ "$attempt" -ge "$READY_ATTEMPTS" ]; then
    echo "Kafka at $BOOTSTRAP did not answer after $READY_ATTEMPTS attempts" >&2
    exit 1
  fi
  echo "Waiting for Kafka at $BOOTSTRAP (attempt $attempt/$READY_ATTEMPTS)..."
  attempt=$((attempt + 1))
  sleep "$READY_DELAY_SECONDS"
done

create_topic() {
  name="$1"
  retention_ms="$2"
  "$TOPICS_BIN" --bootstrap-server "$BOOTSTRAP" --create --if-not-exists \
    --topic "$name" --partitions "$PARTITIONS" --replication-factor "$REPLICATION" \
    --config "retention.ms=$retention_ms"
}

# --if-not-exists keeps re-runs idempotent, but it would silently ignore a changed TOPIC_PARTITIONS on an
# existing topic. Fail loudly instead: partition counts are part of the ordering guarantees (ADR-001).
check_partitions() {
  name="$1"
  actual="$("$TOPICS_BIN" --bootstrap-server "$BOOTSTRAP" --describe --topic "$name" \
    | sed -n 's/.*PartitionCount: *\([0-9]*\).*/\1/p' | head -n 1)"
  if [ "$actual" != "$PARTITIONS" ]; then
    echo "Topic $name has $actual partitions, expected $PARTITIONS. Kafka cannot reduce partitions and adding" >&2
    echo "them changes key-to-partition mapping: change it deliberately, not through this script." >&2
    exit 1
  fi
}

for spec in "orders.created.v1 $SEVEN_DAYS_MS" "orders.processed.v1 $SEVEN_DAYS_MS" "orders.processing.dlt $FOURTEEN_DAYS_MS"; do
  name="${spec% *}"
  retention="${spec#* }"
  create_topic "$name" "$retention"
  check_partitions "$name"
done

"$TOPICS_BIN" --bootstrap-server "$BOOTSTRAP" --describe --topic 'orders\..*'
echo "Topics ready."
