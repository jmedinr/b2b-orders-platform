#!/usr/bin/env sh
# Post-deployment smoke test: verifies that the running platform is usable and correctly isolated,
# not just that containers started. Exit code 0 = deployment healthy.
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

echo "products-api"
body="$(probe "$APPS_NETWORK" "wget -q -T $PROBE_TIMEOUT_SECONDS -O - 'http://products-api:8081/products/PRD-001?market=MX'" || true)"
case "$body" in
  *'"productId":"PRD-001"'*) pass "GET /products/PRD-001?market=MX" ;;
  *) fail "GET /products/PRD-001?market=MX (got: ${body:-no response})" ;;
esac
# Fault injection (RF-27, T-35): the expected state is the one the running container was given, except in
# production, where it must always be off. busybox wget prints the status of a failed request on stderr.
container="$(docker compose -p "$PROJECT" ps -q products-api 2>/dev/null | head -n 1 || true)"
configured="$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$container" 2>/dev/null \
  | sed -n 's/^FAULT_INJECTION_ENABLED=//p' || true)"
case "$PROJECT" in *-production) expected_faults=false ;; *) expected_faults="${configured:-false}" ;; esac
fault="$(probe "$APPS_NETWORK" "wget -q -T $PROBE_TIMEOUT_SECONDS -O - 'http://products-api:8081/products/PRD-FAIL-503?market=MX' 2>&1" || true)"
case "$expected_faults:$fault" in
  true:*503*) pass "fault injection on, as configured (PRD-FAIL-503 -> 503)" ;;
  false:*404*) pass "fault injection off (PRD-FAIL-503 -> 404)" ;;
  *) fail "fault injection must be ${expected_faults} (configured: ${configured:-unset}); PRD-FAIL-503 got: ${fault:-no response}" ;;
esac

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
