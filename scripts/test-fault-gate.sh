#!/usr/bin/env sh
# Test of the production fault-injection gate (T-35) against real containers in a throwaway Compose-labelled
# project: no stack is needed, only Docker and the busybox image the smoke test already uses.
# Usage: sh scripts/test-fault-gate.sh
set -eu
export MSYS_NO_PATHCONV=1

cd "$(dirname "$0")/.."
. scripts/lib/fault-gate.sh

PROJECT="b2b-orders-gatetest-$$"
IMAGE="busybox:1.37.0"
failures=0

cleanup() { docker ps -a -q --filter "label=com.docker.compose.project=${PROJECT}" | xargs -r docker rm -f >/dev/null 2>&1 || true; }
trap cleanup EXIT INT TERM

start() {   # start <service> [VAR=value]
  svc="$1"; shift
  docker run -d --label "com.docker.compose.project=${PROJECT}" --label "com.docker.compose.service=${svc}" \
    "$@" "$IMAGE" sleep 300 >/dev/null
}

expect() {   # expect <description> <expected output of the gate>
  actual="$(fault_gate_offenders "$PROJECT" products-api clients-api)"
  if [ "$actual" = "$2" ]; then
    echo "  OK    $1"
  else
    echo "  FAIL  $1: expected [$2], got [$actual]"
    failures=$((failures + 1))
  fi
}

echo "Fault-injection gate"
expect "no containers are reported" "products-api (no container)
clients-api (no container)"

start products-api -e FAULT_INJECTION_ENABLED=false
start clients-api
expect "false and absent pass" ""

start products-api -e FAULT_INJECTION_ENABLED=true
expect "a second container of the service with true is flagged" "products-api (FAULT_INJECTION_ENABLED=true)"

cleanup
start products-api -e FAULT_INJECTION_ENABLED=false
start clients-api -e FAULT_INJECTION_ENABLED=TRUE
expect "a non-strict value is flagged" "clients-api (FAULT_INJECTION_ENABLED=TRUE)"

cleanup
start products-api -e FAULT_INJECTION_ENABLED=false
start clients-api -e FAULT_INJECTION_ENABLED=
expect "an empty value is flagged" "clients-api (FAULT_INJECTION_ENABLED=)"

if [ "$failures" -gt 0 ]; then
  echo "Gate test FAILED: $failures check(s)"
  exit 1
fi
echo "Gate test passed"
