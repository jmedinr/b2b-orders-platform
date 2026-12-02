#!/usr/bin/env sh
# Post-deployment smoke test: verifies that the running platform is usable, not just that containers started.
# Exit code 0 = deployment healthy. Used manually and by the deployment pipeline.
set -eu

export MSYS_NO_PATHCONV=1   # Git Bash on Windows: keep container paths (/opt/...) untouched

PRODUCTS_URL="${PRODUCTS_API_URL:-http://127.0.0.1:8081}"
CLIENTS_URL="${CLIENTS_API_URL:-http://127.0.0.1:8082}"
ORDER_PROCESSOR_URL="${ORDER_PROCESSOR_URL:-http://127.0.0.1:8080}"
EXPECTED_TOPICS="orders.created.v1 orders.processed.v1 orders.processing.dlt"
CURL_TIMEOUT_SECONDS=5

failures=0
pass() { echo "  OK    $1"; }
fail() { echo "  FAIL  $1"; failures=$((failures + 1)); }

echo "Health endpoints"
for target in "products-api $PRODUCTS_URL" "clients-api $CLIENTS_URL" "order-processor $ORDER_PROCESSOR_URL"; do
  name="${target%% *}"
  url="${target#* }"
  body="$(curl -fsS --max-time "$CURL_TIMEOUT_SECONDS" "$url/health" 2>/dev/null || true)"
  case "$body" in
    *'"status":"UP"'*) pass "$name /health" ;;
    *) fail "$name /health (got: ${body:-no response})" ;;
  esac
done

echo "Kafka topics"
topics="$(docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list 2>/dev/null || true)"
for topic in $EXPECTED_TOPICS; do
  if printf '%s\n' "$topics" | grep -qxF "$topic"; then pass "topic $topic"; else fail "topic $topic missing"; fi
done

echo "MongoDB"
primary="$(docker compose exec -T mongodb mongosh --quiet --eval 'db.hello().isWritablePrimary' 2>/dev/null || true)"
if [ "$primary" = "true" ]; then pass "replica set primary"; else fail "replica set has no writable primary"; fi

if [ "$failures" -gt 0 ]; then
  echo "Smoke test FAILED: $failures check(s)"
  exit 1
fi
echo "Smoke test passed"
