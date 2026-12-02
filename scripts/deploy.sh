#!/usr/bin/env bash
# Deploys already-built images to a local environment (ADR-005). Never builds; ./run.sh builds and calls this.
#
#   staging:    project b2b-orders-staging,    host ports 1808x
#   production: project b2b-orders-production, host ports 808x, fault injection always off
#
# Both are health-gated and verified after deploying with the read-only, non-functional smoke test (health, network
# isolation, topics, database). In production it also checks the running containers' configuration: fault injection
# must be off (T-35). That is a deployment safety gate, not a test: API behaviour is checked by the separate QA
# end-to-end suite (./run.sh e2e), which this script never runs.
#
# Required environment: PRODUCTS_API_IMAGE, CLIENTS_API_IMAGE, ORDER_PROCESSOR_IMAGE, KAFKA_INIT_IMAGE, each either a
# local tag b2b-orders/<service>:[staging-verified-]<code version> (built by ./run.sh) or an image pinned by digest.
#
# On failure (unhealthy services, failed verification, or Ctrl+C) it redeploys the images that were deployed before,
# for ALL four services, and exits non-zero. Data (MongoDB, Kafka) is never rolled back.
set -euo pipefail
export MSYS_NO_PATHCONV=1
cd "$(dirname "${BASH_SOURCE[0]}")/.."   # always run from the repository root

TARGET="${1:?usage: deploy.sh staging|production}"
DEPLOY_COMPOSE_FILE="docker-compose.yml"   # never the override: no Kafka/MongoDB host ports in deployments (RS-10)
WAIT_TIMEOUT_SECONDS="${DEPLOY_WAIT_TIMEOUT_SECONDS:-300}"
DIGEST_REF_PATTERN='^[a-z0-9./_-]+(:[0-9]+)?(/[a-z0-9._-]+)*@sha256:[0-9a-f]{64}$'
# Local build tagged with the code version (git tree) it came from, or its staging-verified tag. Never "latest".
# The tag must identify the source.
LOCAL_REF_PATTERN='^b2b-orders/(products-api|clients-api|order-processor|kafka-init):(staging-verified-)?[0-9a-f]{7,40}$'
# service -> variable holding its image (kafka-init included: a broken provisioning image must roll back too)
SERVICES="products-api:PRODUCTS_API_IMAGE clients-api:CLIENTS_API_IMAGE order-processor:ORDER_PROCESSOR_IMAGE kafka-init:KAFKA_INIT_IMAGE"

FAULT_INJECTION_SERVICES="products-api clients-api"   # services that can simulate failures (RF-27)

case "$TARGET" in
  staging)
    export COMPOSE_PROJECT_NAME="b2b-orders-staging"
    export PRODUCTS_API_HOST_PORT=18081 CLIENTS_API_HOST_PORT=18082 ORDER_PROCESSOR_HOST_PORT=18080 ;;
  production)
    export COMPOSE_PROJECT_NAME="b2b-orders-production"
    export PRODUCTS_API_HOST_PORT=8081 CLIENTS_API_HOST_PORT=8082 ORDER_PROCESSOR_HOST_PORT=8080
    # Never simulate failures in production, whatever the shell or .env says (an exported value wins over .env).
    export FAULT_INJECTION_ENABLED=false ;;
  *) echo "unknown target '$TARGET' (staging|production)" >&2; exit 2 ;;
esac

for entry in $SERVICES; do
  var="${entry#*:}"
  value="${!var:-}"
  if ! [[ "$value" =~ $DIGEST_REF_PATTERN || "$value" =~ $LOCAL_REF_PATTERN ]]; then
    echo "$var must be b2b-orders/<service>:[staging-verified-]<version> or pinned by digest (got '${value}')" >&2
    exit 2
  fi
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
# Audit line. The OS user is a hint, not proof of identity: this is a single-person local deployment (ADR-005).
echo "   os_user=$(id -un 2>/dev/null || echo unknown) at=$(date -u +%FT%TZ) source=${DEPLOY_SOURCE:-manual}"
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

# --pull missing: our images are local builds tagged by commit; infrastructure images keep their exact tags.
if ! compose up -d --no-build --pull missing --remove-orphans --wait --wait-timeout "$WAIT_TIMEOUT_SECONDS"; then
  compose ps -a
  rollback
  exit 1
fi

# T-35: fault injection must be off in production. Reads the configuration of the RUNNING containers, so it
# also catches a value that came from somewhere other than this script. A service that does not define the
# variable (yet) counts as off.
fault_injection_services_not_off() {
  local svc container env_list value
  for svc in $FAULT_INJECTION_SERVICES; do
    container="$(compose ps -q "$svc" 2>/dev/null | head -n 1 || true)"
    [ -n "$container" ] || { echo "$svc (no running container)"; continue; }
    env_list="$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$container")" \
      || { echo "$svc (cannot inspect its configuration)"; continue; }
    value="$(printf '%s\n' "$env_list" | sed -n 's/^FAULT_INJECTION_ENABLED=//p')"
    [ "${value:-false}" = "false" ] || echo "$svc (FAULT_INJECTION_ENABLED=${value})"
  done
}

if [ "$TARGET" = production ]; then
  offenders="$(fault_injection_services_not_off)"
  if [ -n "$offenders" ]; then
    echo "Production gate failed: fault injection is not off in: ${offenders}" >&2
    rollback
    exit 1
  fi
  echo "   production gate: fault injection is off in $FAULT_INJECTION_SERVICES"
fi

if ! sh scripts/smoke-test.sh "$COMPOSE_PROJECT_NAME"; then
  rollback
  exit 1
fi

trap - INT TERM
compose ps
echo "== $TARGET deployed"
