#!/usr/bin/env sh
# Post-deployment smoke test: verifies that the running platform is up and correctly isolated (health endpoints,
# network isolation, Kafka topics, MongoDB primary), not just that containers started. Exit code 0 = deployment
# healthy. It is deliberately NOT functional: API behaviour is covered by the QA end-to-end suite (./run.sh e2e).
#
# Every probe runs from a short-lived container attached to the Compose networks, so the test does not depend on
# host ports and behaves the same in every environment and on every host OS.
#
# Usage: sh scripts/smoke-test.sh [compose-project]       (default: $COMPOSE_PROJECT_NAME or b2b-orders-dev)
set -eu

export MSYS_NO_PATHCONV=1   # Git Bash on Windows: keep container paths (/opt/...) untouched

PROJECT="${1:-${COMPOSE_PROJECT_NAME:-b2b-orders-dev}}"
APPS_NETWORK="${PROJECT}_apps"
PROBE_IMAGE="busybox:1.37.0"
PROBE_TIMEOUT_SECONDS=5
EXPECTED_TOPICS="orders.created.v1 orders.processed.v1 orders.processing.dlt"

failures=0
pass() { echo "  OK    $1"; }
fail() { echo "  FAIL  $1"; failures=$((failures + 1)); }

probe() {   # probe <network> <shell command>
  docker run --rm --network "$1" "$PROBE_IMAGE" sh -c "$2" 2>/dev/null
}

echo "Smoke test for project '$PROJECT'"

echo "Health endpoints (from the apps network)"
for target in products-api:8081 clients-api:8082 order-processor:8080; do
  body="$(probe "$APPS_NETWORK" "wget -q -T $PROBE_TIMEOUT_SECONDS -O - http://$target/health" || true)"
  case "$body" in
    *'"status":"UP"'*) pass "$target /health" ;;
    *) fail "$target /health (got: ${body:-no response})" ;;
  esac
done

echo "Network isolation (RS-10: the apps network must not reach Kafka or MongoDB)"
for target in "kafka 9092" "mongodb 27017"; do
  if probe "$APPS_NETWORK" "nc -z -w $PROBE_TIMEOUT_SECONDS $target"; then
    fail "apps network can reach ${target% *}"
  else
    pass "apps network cannot reach ${target% *}"
  fi
done

echo "Kafka topics"
topics="$(docker compose -p "$PROJECT" exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list 2>/dev/null || true)"
for topic in $EXPECTED_TOPICS; do
  if printf '%s\n' "$topics" | grep -qxF "$topic"; then pass "topic $topic"; else fail "topic $topic missing"; fi
done

echo "MongoDB"
primary="$(docker compose -p "$PROJECT" exec -T mongodb mongosh --quiet --eval 'db.hello().isWritablePrimary' 2>/dev/null || true)"
if [ "$primary" = "true" ]; then pass "replica set primary"; else fail "replica set has no writable primary"; fi

if [ "$failures" -gt 0 ]; then
  echo "Smoke test FAILED: $failures check(s)"
  exit 1
fi
echo "Smoke test passed"
