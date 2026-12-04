#!/bin/sh
# One-shot topic provisioning. Topics are created explicitly (broker auto-creation is disabled)
# so partitions and retention are a reviewed decision, not an accident of the first producer.
set -eu

BOOTSTRAP="${KAFKA_BOOTSTRAP:-kafka:9092}"
PARTITIONS="${TOPIC_PARTITIONS:-3}"
REPLICATION="${TOPIC_REPLICATION_FACTOR:-1}"
TOPICS_BIN=/opt/kafka/bin/kafka-topics.sh
CONFIGS_BIN=/opt/kafka/bin/kafka-configs.sh

SEVEN_DAYS_MS=604800000
FOURTEEN_DAYS_MS=1209600000   # DLT keeps messages longer: replay needs time for diagnosis
# Message size (M-1): the consumer guards 256 KiB before parsing; the DLT must hold the original plus its headers.
MAX_MESSAGE_BYTES=262144
DLT_MAX_MESSAGE_BYTES=524288
# Timestamps are set by the broker (T-29): a producer cannot back- or post-date a message to skew lag or retention.
TIMESTAMP_TYPE=LogAppendTime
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

# One JVM start per Kafka CLI call is the dominant cost here, so each topic takes two calls: create, then a single
# describe that serves both the config convergence check and the partition guard.
describe_topic() {
  "$TOPICS_BIN" --bootstrap-server "$BOOTSTRAP" --describe --topic "$1"
}

create_topic() {
  name="$1"
  retention_ms="$2"
  max_message_bytes="$3"
  "$TOPICS_BIN" --bootstrap-server "$BOOTSTRAP" --create --if-not-exists \
    --topic "$name" --partitions "$PARTITIONS" --replication-factor "$REPLICATION" \
    --config "retention.ms=$retention_ms" --config "max.message.bytes=$max_message_bytes" --config "message.timestamp.type=$TIMESTAMP_TYPE"
  description="$(describe_topic "$name")"
  # --if-not-exists leaves an existing topic untouched, so a topic created by an earlier version of this script
  # converges here: alter only when a value differs (idempotent, and a no-op for a freshly created topic).
  case "$description" in
    *"retention.ms=$retention_ms"*"max.message.bytes=$max_message_bytes"*) matches=1 ;;
    *) matches=0 ;;
  esac
  case "$description" in *"message.timestamp.type=$TIMESTAMP_TYPE"*) ;; *) matches=0 ;; esac
  if [ "$matches" -eq 0 ]; then
    "$CONFIGS_BIN" --bootstrap-server "$BOOTSTRAP" --alter --entity-type topics --entity-name "$name" \
      --add-config "retention.ms=$retention_ms,max.message.bytes=$max_message_bytes,message.timestamp.type=$TIMESTAMP_TYPE"
    description="$(describe_topic "$name")"
  fi
  check_partitions "$name" "$description"
}

# --if-not-exists keeps re-runs idempotent, but it would silently ignore a changed TOPIC_PARTITIONS on an
# existing topic. Fail loudly instead: partition counts are part of the ordering guarantees (ADR-001).
check_partitions() {
  name="$1"
  actual="$(echo "$2" | sed -n 's/.*PartitionCount: *\([0-9]*\).*/\1/p' | head -n 1)"
  if [ "$actual" != "$PARTITIONS" ]; then
    echo "Topic $name has $actual partitions, expected $PARTITIONS. Kafka cannot reduce partitions and adding" >&2
    echo "them changes key-to-partition mapping: change it deliberately, not through this script." >&2
    exit 1
  fi
}

for spec in "orders.created.v1 $SEVEN_DAYS_MS $MAX_MESSAGE_BYTES" "orders.processed.v1 $SEVEN_DAYS_MS $MAX_MESSAGE_BYTES" "orders.processing.dlt $FOURTEEN_DAYS_MS $DLT_MAX_MESSAGE_BYTES"; do
  # shellcheck disable=SC2086  # the three fields are numbers and a name: splitting is the point
  set -- $spec
  name="$1"
  retention="$2"
  create_topic "$name" "$retention" "$3"
done

"$TOPICS_BIN" --bootstrap-server "$BOOTSTRAP" --describe --topic 'orders\..*'
echo "Topics ready."
