#!/usr/bin/env bash
# Single entry point to run, test and deploy the platform locally (ADR-005). Only Docker is required:
# builds and tests run inside containers, so Go, Node and Java do not need to be installed. No credentials.
#
#   ./run.sh up                 build and start the development stack (b2b-orders-dev, ports 2808x) + smoke test
#   ./run.sh test               unit/integration tests of the three services, inside containers
#   ./run.sh staging            build images tagged with the current commit, deploy staging (1808x), smoke test;
#                               if it passes, mark that commit as verified for production
#   ./run.sh production [sha]   deploy to production (808x) the SAME images that passed staging (default: HEAD)
#   ./run.sh smoke [env]        smoke test an environment: dev (default), staging or production
#   ./run.sh status             running environments
#   ./run.sh down [env] [-v]    stop an environment (dev by default); -v also deletes its data volumes
set -euo pipefail
export MSYS_NO_PATHCONV=1                       # Git Bash on Windows: keep container paths untouched
cd "$(dirname "${BASH_SOURCE[0]}")"

SERVICES="products-api clients-api order-processor kafka-init"
GO_IMAGE="golang:1.27.4"
NODE_IMAGE="node:22.23.5-alpine"
JDK_IMAGE="eclipse-temurin:21.0.13_9-jdk-alpine"   # same as order-processor/Dockerfile; has unzip, so mvnw
                                                  # downloads the .zip whose SHA-256 is pinned

die() { echo "error: $*" >&2; exit 1; }
usage() { sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//'; }

project_of() {
  case "${1:-dev}" in
    dev) echo "b2b-orders-dev" ;;
    staging) echo "b2b-orders-staging" ;;
    production) echo "b2b-orders-production" ;;
    *) die "unknown environment '$1' (dev, staging, production)" ;;
  esac
}

# Host path for bind mounts: Windows form under Git Bash, POSIX elsewhere.
host_dir() { (cd "$1" && (pwd -W 2>/dev/null || pwd)); }

image_var() { local name="${1//-/_}"; echo "${name^^}_IMAGE"; }   # products-api -> PRODUCTS_API_IMAGE

current_sha() {
  git rev-parse --is-inside-work-tree >/dev/null 2>&1 || die "staging/production need a git checkout (the commit identifies the images)"
  git rev-parse --short=12 HEAD
}

cmd_up() {
  docker compose up -d --build --wait
  sh scripts/smoke-test.sh "$(project_of dev)"
  echo "Development stack ready: products-api :28081, clients-api :28082, order-processor :28080 (GET /health)"
}

cmd_test() {
  local root; root="$(host_dir .)"
  echo "== products-api (Go): vet + tests with the race detector"
  docker run --rm -v "${root}/products-api:/src" -w /src -v b2b-orders-go-cache:/go/pkg "$GO_IMAGE" \
    sh -c 'go vet ./... && go test -race -count=1 ./...'
  echo "== clients-api (NestJS): typecheck, lint, unit and endpoint tests"
  # Anonymous volume for node_modules: Linux binaries never land in (or clash with) the host checkout.
  docker run --rm -v "${root}/clients-api:/src" -v /src/node_modules -w /src "$NODE_IMAGE" \
    sh -c 'npm ci --no-audit --no-fund --loglevel=error && npm run -s typecheck && npm run -s lint:ci && npm test -- --silent && npm run -s test:e2e -- --silent'
  echo "== order-processor (Java): build and tests"
  # Anonymous volume for target/: on Linux hosts the build output would otherwise be root-owned in the checkout.
  docker run --rm -v "${root}/order-processor:/src" -v /src/target -w /src -v b2b-orders-m2:/root/.m2 "$JDK_IMAGE" \
    sh -c 'sh ./mvnw -B -q -C verify'
  echo "All tests passed"
}

cmd_staging() {
  [ -z "$(git status --porcelain 2>/dev/null)" ] || die "uncommitted changes: commit first, so the images are identified by a real commit"
  local sha svc; sha="$(current_sha)"
  echo "== Building images for commit ${sha}"
  for svc in $SERVICES; do export "$(image_var "$svc")=b2b-orders/${svc}:${sha}"; done
  docker compose -f docker-compose.yml build
  bash scripts/deploy.sh staging
  # Only reached when staging passed health checks and the smoke test (deploy.sh exits non-zero otherwise).
  for svc in $SERVICES; do docker tag "b2b-orders/${svc}:${sha}" "b2b-orders/${svc}:staging-verified-${sha}"; done
  echo "== Commit ${sha} verified on staging. Promote with: ./run.sh production ${sha}"
}

cmd_production() {
  local sha="${1:-}" svc
  [ -n "$sha" ] || sha="$(current_sha)"
  [[ "$sha" =~ ^[0-9a-f]{7,40}$ ]] || die "'$sha' is not a commit sha"
  for svc in $SERVICES; do
    docker image inspect "b2b-orders/${svc}:staging-verified-${sha}" >/dev/null 2>&1 \
      || die "commit ${sha} has not passed staging (missing b2b-orders/${svc}:staging-verified-${sha}); run ./run.sh staging first"
    export "$(image_var "$svc")=b2b-orders/${svc}:${sha}"
  done
  bash scripts/deploy.sh production
  echo "== Production runs commit ${sha}: products-api :8081, clients-api :8082, order-processor :8080"
}

cmd_down() {
  local env="dev" volumes=""
  for arg in "$@"; do
    case "$arg" in -v|--volumes) volumes="-v" ;; *) env="$arg" ;; esac
  done
  local project; project="$(project_of "$env")"
  # -f docker-compose.yml: dev's override only adds ports, so it is not needed to tear any environment down.
  docker compose -p "$project" -f docker-compose.yml down $volumes
}

case "${1:-help}" in
  up) cmd_up ;;
  test) cmd_test ;;
  staging) cmd_staging ;;
  production) shift; cmd_production "${1:-}" ;;
  smoke) sh scripts/smoke-test.sh "$(project_of "${2:-dev}")" ;;
  status) docker compose ls --filter name=b2b-orders ;;
  down) shift; cmd_down "$@" ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
