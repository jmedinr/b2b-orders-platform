#!/usr/bin/env bash
# Deploys already-built images to a local environment (ADR-005). ./run.sh builds them and calls this.
#   staging:    project b2b-orders-staging,    host ports 1808x
#   production: project b2b-orders-production, host ports 808x, fault injection always off
# Requires PRODUCTS_API_IMAGE, CLIENTS_API_IMAGE, ORDER_PROCESSOR_IMAGE and KAFKA_INIT_IMAGE.
set -euo pipefail
export MSYS_NO_PATHCONV=1
cd "$(dirname "${BASH_SOURCE[0]}")/.."

TARGET="${1:?usage: deploy.sh staging|production}"

case "$TARGET" in
  staging)
    export COMPOSE_PROJECT_NAME="b2b-orders-staging"
    export PRODUCTS_API_HOST_PORT=18081 CLIENTS_API_HOST_PORT=18082 ORDER_PROCESSOR_HOST_PORT=18080 ;;
  production)
    export COMPOSE_PROJECT_NAME="b2b-orders-production"
    export PRODUCTS_API_HOST_PORT=8081 CLIENTS_API_HOST_PORT=8082 ORDER_PROCESSOR_HOST_PORT=8080
    export FAULT_INJECTION_ENABLED=false ;;   # an exported value wins over .env
  *) echo "unknown target '$TARGET' (staging|production)" >&2; exit 2 ;;
esac

: "${PRODUCTS_API_IMAGE:?}" "${CLIENTS_API_IMAGE:?}" "${ORDER_PROCESSOR_IMAGE:?}" "${KAFKA_INIT_IMAGE:?}"

echo "== Deploy to $TARGET ($COMPOSE_PROJECT_NAME)"
# docker-compose.yml alone: the override would publish Kafka and MongoDB ports (RS-10)
docker compose -f docker-compose.yml up -d --no-build --pull missing --remove-orphans --wait --wait-timeout 300
sh scripts/smoke-test.sh "$COMPOSE_PROJECT_NAME"
echo "== $TARGET deployed"
