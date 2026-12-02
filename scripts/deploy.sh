#!/usr/bin/env bash
# Deploys already-built images, pinned by digest, to a local environment (ADR-004). Never builds.
#
#   staging    (branch release): project b2b-orders-staging,    host ports 1808x, smoke test after deploying
#   production (branch main):    project b2b-orders-production, host ports 808x,  health-gated deploy only
#
# Required environment: PRODUCTS_API_IMAGE, CLIENTS_API_IMAGE, ORDER_PROCESSOR_IMAGE, KAFKA_INIT_IMAGE,
# each in the form registry/name@sha256:<64 hex>.
#
# On failure (unhealthy services, failed smoke test, or the job being cancelled) it redeploys the images that were
# deployed before, for ALL four services, and exits non-zero. Data (MongoDB, Kafka) is never rolled back.
set -euo pipefail
export MSYS_NO_PATHCONV=1
cd "$(dirname "${BASH_SOURCE[0]}")/.."   # always run from the repository root

TARGET="${1:?usage: deploy.sh staging|production}"
DEPLOY_COMPOSE_FILE="docker-compose.yml"   # never the override: no Kafka/MongoDB host ports in deployments (RS-10)
WAIT_TIMEOUT_SECONDS="${DEPLOY_WAIT_TIMEOUT_SECONDS:-300}"
DIGEST_REF_PATTERN='^[a-z0-9./_-]+(:[0-9]+)?(/[a-z0-9._-]+)*@sha256:[0-9a-f]{64}$'
# service -> variable holding its image (kafka-init included: a broken provisioning image must roll back too)
SERVICES="products-api:PRODUCTS_API_IMAGE clients-api:CLIENTS_API_IMAGE order-processor:ORDER_PROCESSOR_IMAGE kafka-init:KAFKA_INIT_IMAGE"

case "$TARGET" in
  staging)
    export COMPOSE_PROJECT_NAME="b2b-orders-staging"
    export PRODUCTS_API_HOST_PORT=18081 CLIENTS_API_HOST_PORT=18082 ORDER_PROCESSOR_HOST_PORT=18080
    RUN_SMOKE_TEST=true ;;
  production)
    export COMPOSE_PROJECT_NAME="b2b-orders-production"
    export PRODUCTS_API_HOST_PORT=8081 CLIENTS_API_HOST_PORT=8082 ORDER_PROCESSOR_HOST_PORT=8080
    RUN_SMOKE_TEST=false ;;
  *) echo "unknown target '$TARGET' (staging|production)" >&2; exit 2 ;;
esac

for entry in $SERVICES; do
  var="${entry#*:}"
  value="${!var:-}"
  [[ "$value" =~ $DIGEST_REF_PATTERN ]] || { echo "$var must be an image pinned by digest (got '${value}')" >&2; exit 2; }
done

compose() { docker compose -p "$COMPOSE_PROJECT_NAME" -f "$DEPLOY_COMPOSE_FILE" "$@"; }

# Before environments had their own project names, everything ran as "b2b-orders" on ports 808x. A leftover of that
# stack would make the first production deployment fail on busy ports with nothing to roll back to.
LEGACY_PROJECT="b2b-orders"
if [ -n "$(docker compose -p "$LEGACY_PROJECT" ps -q 2>/dev/null || true)" ]; then
  echo "A stack from the old project name '$LEGACY_PROJECT' is still running and may hold ports 808x." >&2
  echo "Stop it once (keeps its volumes):  docker compose -p $LEGACY_PROJECT down" >&2
  exit 2
fi
rollback_tag() { echo "b2b-orders/$1:rollback-${COMPOSE_PROJECT_NAME}"; }

echo "== Deploy to $TARGET ($COMPOSE_PROJECT_NAME)"
echo "   actor=${GITHUB_ACTOR:-local} commit=${GITHUB_SHA:-unknown} run=${GITHUB_RUN_ID:-local}"
for entry in $SERVICES; do var="${entry#*:}"; echo "   $var=${!var}"; done

# Snapshot the previous deployment: every service, running or not (kafka-init is a one-shot that has exited).
# Stale tags from older deployments are removed first, so a rollback can never mix versions.
rollback_available=true
for entry in $SERVICES; do
  svc="${entry%%:*}"
  docker image rm "$(rollback_tag "$svc")" >/dev/null 2>&1 || true
  container="$(compose ps -a -q "$svc" 2>/dev/null | head -n 1 || true)"
  if [ -n "$container" ]; then
    docker tag "$(docker inspect -f '{{.Image}}' "$container")" "$(rollback_tag "$svc")"
  else
    rollback_available=false
  fi
done

rolled_back=false
rollback() {
  $rolled_back && return
  rolled_back=true
  if [ "$rollback_available" != true ]; then
    echo "== No complete previous deployment to roll back to; leaving $COMPOSE_PROJECT_NAME as is" >&2
    return
  fi
  echo "== Rolling back $COMPOSE_PROJECT_NAME to the previous images (data is not rolled back)" >&2
  for entry in $SERVICES; do
    export "${entry#*:}=$(rollback_tag "${entry%%:*}")"
  done
  if compose up -d --no-build --pull never --wait --wait-timeout "$WAIT_TIMEOUT_SECONDS"; then
    echo "== Rollback done" >&2
  else
    echo "== Rollback FAILED: manual intervention needed" >&2
  fi
}
trap 'echo "== Deployment interrupted" >&2; rollback; exit 130' INT TERM

# --pull missing: our images are pinned by digest; infrastructure images keep the exact tags in the compose file.
if ! compose up -d --no-build --pull missing --remove-orphans --wait --wait-timeout "$WAIT_TIMEOUT_SECONDS"; then
  compose ps -a
  rollback
  exit 1
fi

if [ "$RUN_SMOKE_TEST" = true ] && ! sh scripts/smoke-test.sh "$COMPOSE_PROJECT_NAME"; then
  rollback
  exit 1
fi

trap - INT TERM
compose ps
echo "== $TARGET deployed"
