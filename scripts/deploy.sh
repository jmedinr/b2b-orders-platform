#!/usr/bin/env bash
# Deploys already-built images, pinned by digest, to a local environment (ADR-004). Never builds.
#
#   staging    (branch release): project b2b-orders-staging, host ports 1808x, smoke test after deploying
#   production (branch main):    project b2b-orders,         host ports 808x,  health-gated deploy only
#
# Required environment: PRODUCTS_API_IMAGE, CLIENTS_API_IMAGE, ORDER_PROCESSOR_IMAGE, KAFKA_INIT_IMAGE,
# each in the form registry/name@sha256:<digest>.
# On failure it redeploys the images that were running before and exits non-zero.
set -euo pipefail
export MSYS_NO_PATHCONV=1

TARGET="${1:?usage: deploy.sh staging|production}"
COMPOSE_FILE="docker-compose.yml"   # never the override: no Kafka/MongoDB host ports in deployments (RS-10)
WAIT_TIMEOUT_SECONDS=${DEPLOY_WAIT_TIMEOUT_SECONDS:-300}
APP_SERVICES="products-api clients-api order-processor"

case "$TARGET" in
  staging)
    export COMPOSE_PROJECT_NAME="b2b-orders-staging"
    export PRODUCTS_API_HOST_PORT=18081 CLIENTS_API_HOST_PORT=18082 ORDER_PROCESSOR_HOST_PORT=18080
    RUN_SMOKE_TEST=true ;;
  production)
    export COMPOSE_PROJECT_NAME="b2b-orders"
    export PRODUCTS_API_HOST_PORT=8081 CLIENTS_API_HOST_PORT=8082 ORDER_PROCESSOR_HOST_PORT=8080
    RUN_SMOKE_TEST=false ;;
  *) echo "unknown target '$TARGET' (staging|production)" >&2; exit 2 ;;
esac

for var in PRODUCTS_API_IMAGE CLIENTS_API_IMAGE ORDER_PROCESSOR_IMAGE KAFKA_INIT_IMAGE; do
  value="${!var:-}"
  [[ "$value" == *@sha256:* ]] || { echo "$var must be pinned by digest (got '${value}')" >&2; exit 2; }
done

compose() { docker compose -p "$COMPOSE_PROJECT_NAME" -f "$COMPOSE_FILE" "$@"; }
image_var() { local name="${1//-/_}"; echo "${name^^}_IMAGE"; }   # products-api -> PRODUCTS_API_IMAGE

echo "== Deploy to $TARGET ($COMPOSE_PROJECT_NAME)"
echo "   actor=${GITHUB_ACTOR:-local} commit=${GITHUB_SHA:-unknown} run=${GITHUB_RUN_ID:-local}"
for var in PRODUCTS_API_IMAGE CLIENTS_API_IMAGE ORDER_PROCESSOR_IMAGE KAFKA_INIT_IMAGE; do
  echo "   $var=${!var}"
done

# Remember what is running now, under a local tag, so a failed deployment can return to it.
rollback_available=false
for svc in $APP_SERVICES; do
  container="$(compose ps -q "$svc" 2>/dev/null || true)"
  if [ -n "$container" ]; then
    docker tag "$(docker inspect -f '{{.Image}}' "$container")" "b2b-orders/${svc}:rollback-${COMPOSE_PROJECT_NAME}"
    rollback_available=true
  fi
done

rollback() {
  if [ "$rollback_available" != true ]; then
    echo "== No previous deployment to roll back to" >&2
    return
  fi
  echo "== Rolling back $COMPOSE_PROJECT_NAME to the previous images" >&2
  for svc in $APP_SERVICES; do
    export "$(image_var "$svc")=b2b-orders/${svc}:rollback-${COMPOSE_PROJECT_NAME}"
  done
  compose up -d --no-build --pull never --wait --wait-timeout "$WAIT_TIMEOUT_SECONDS" \
    && echo "== Rollback done" >&2 || echo "== Rollback FAILED: manual intervention needed" >&2
}

if ! compose up -d --no-build --pull always --remove-orphans --wait --wait-timeout "$WAIT_TIMEOUT_SECONDS"; then
  compose ps
  rollback
  exit 1
fi

if [ "$RUN_SMOKE_TEST" = true ] && ! sh scripts/smoke-test.sh "$COMPOSE_PROJECT_NAME"; then
  rollback
  exit 1
fi

compose ps
echo "== $TARGET deployed"
