#!/usr/bin/env sh
# Publishes one order event to orders.created.v1 of a RUNNING environment, using the console producer inside its Kafka
# container, so a manual end-to-end run needs only Docker. It is a manual aid, not a deployment step or a test:
# deployment verification stays in scripts/smoke-test.sh and functional checks in the QA suite (./run.sh e2e).
#
#   sh scripts/publish-sample-order.sh [env] [event-file]
#     env         dev (default) or staging. Production is refused: a sample order must never reach it.
#     event-file  defaults to contracts/examples/orders.created.v1.valid.json. The Kafka key is its orderId (contract).
#
# Publishing the same file twice shows idempotency (the second is a duplicate); a different orderId is a new order.
# See the result with: docker compose -p <project> exec kafka /opt/kafka/bin/kafka-console-consumer.sh \
#   --bootstrap-server kafka:9092 --topic orders.processed.v1 --from-beginning
set -eu

export MSYS_NO_PATHCONV=1   # Git Bash on Windows: keep container paths (/opt/...) untouched

ENVIRONMENT="${1:-dev}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
EVENT_FILE="${2:-$ROOT/contracts/examples/orders.created.v1.valid.json}"
TOPIC="orders.created.v1"
ID_PATTERN='^[A-Za-z0-9_-]{1,64}$'

case "$ENVIRONMENT" in
  dev) PROJECT="b2b-orders-dev" ;;
  staging) PROJECT="b2b-orders-staging" ;;
  *) echo "error: environment must be dev or staging (got '$ENVIRONMENT')" >&2; exit 2 ;;
esac

[ -r "$EVENT_FILE" ] || { echo "error: cannot read $EVENT_FILE" >&2; exit 2; }

# The console producer takes one message per line: compact the JSON (no jq needed).
PAYLOAD="$(tr -d '\r\n' < "$EVENT_FILE")"
ORDER_ID="$(printf '%s' "$PAYLOAD" | sed -n 's/.*"orderId"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p')"
printf '%s' "$ORDER_ID" | grep -Eq "$ID_PATTERN" || { echo "error: no valid orderId found in $EVENT_FILE" >&2; exit 2; }

KAFKA_CONTAINER="$(docker ps --filter "label=com.docker.compose.project=$PROJECT" \
  --filter "label=com.docker.compose.service=kafka" --format '{{.ID}}' | head -n 1)"
[ -n "$KAFKA_CONTAINER" ] || { echo "error: no running Kafka container in project '$PROJECT' (start it first)" >&2; exit 1; }

printf '%s|%s\n' "$ORDER_ID" "$PAYLOAD" | docker exec -i "$KAFKA_CONTAINER" \
  /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:9092 --topic "$TOPIC" \
  --property parse.key=true --property key.separator='|'

echo "Published order $ORDER_ID to $TOPIC in $PROJECT"
