#!/usr/bin/env bash
# Single entry point to run, test and deploy the platform locally (ADR-005). Only Docker is required.
#
#   ./run.sh up                 build and start the development stack (b2b-orders-dev, ports 2808x) + smoke test
#   ./run.sh test               unit/integration tests of the three services, inside containers
#   ./run.sh openapi            export the OpenAPI generated from the code into contracts/openapi (ADR-003)
#   ./run.sh staging            build the committed code (HEAD), deploy staging (1808x) + smoke test
#   ./run.sh production         build the committed code (HEAD), deploy production (808x, fault injection off) + smoke test
#   ./run.sh e2e [env]          QA end-to-end regression suite (Playwright) against a RUNNING dev (default) or staging; never
#                               production. HTML report and traces: e2e/playwright-report/ (E2E_REPORT_DIR to change it)
#   ./run.sh load [env]         small load test (LOAD_ORDERS=1000, LOAD_RATE=50/s) against a RUNNING dev or staging; never production
#   ./run.sh tools up|down [env]  Kafka UI (read-only) + Prometheus (local QA) beside a RUNNING dev (default) or staging; never production
#   ./run.sh smoke [env]        smoke test an environment: dev (default), staging or production
#   ./run.sh status             running environments
#   ./run.sh down [env] [-v]    stop an environment (dev by default); -v also deletes its data volumes
#
# Images are tagged with the git tree of the code and with the platform version (PLATFORM_VERSION).
set -euo pipefail
export MSYS_NO_PATHCONV=1                       # Git Bash on Windows: keep container paths untouched
cd "$(dirname "${BASH_SOURCE[0]}")"

SERVICES="products-api clients-api order-processor kafka-init"
GO_IMAGE="golang:1.27.4"
NODE_IMAGE="node:22.23.5-alpine"
JDK_IMAGE="eclipse-temurin:21.0.13_9-jdk-alpine"   # same as order-processor/Dockerfile; has unzip, so mvnw
                                                  # downloads the .zip whose SHA-256 is pinned
PLATFORM_VERSION="1.0.0"
VERSION_LENGTH=12

die() { echo "error: $*" >&2; exit 1; }
usage() { sed -n '2,17p' "$0" | sed 's/^# \{0,1\}//'; }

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

# products-api -> PRODUCTS_API_IMAGE (portable: macOS ships bash 3.2, without ${var^^}).
image_var() { printf '%s_IMAGE' "$(printf '%s' "$1" | tr 'a-z-' 'A-Z_')"; }

require_git() {
  git rev-parse --is-inside-work-tree >/dev/null 2>&1 || die "staging/production need a git checkout (images are identified by the code version)"
}

# Code version of a git ref = abbreviated tree hash. Refs are validated before reaching git.
version_of() {
  local ref="$1"
  [[ "$ref" =~ ^[A-Za-z0-9][A-Za-z0-9._/-]*$ ]] || die "'$ref' is not a valid git ref"
  git rev-parse --verify --quiet "${ref}^{tree}" >/dev/null || die "'$ref' is not a commit in this repository"
  git rev-parse --short="$VERSION_LENGTH" "${ref}^{tree}"
}

cmd_up() {
  docker compose up -d --build --wait
  sh scripts/smoke-test.sh "$(project_of dev)"
  echo "Development stack ready: products-api :28081, clients-api :28082, order-processor :28080 (GET /health)"
}

cmd_test() {
  local root; root="$(host_dir .)"
  echo "== products-api (Go): vet + tests with the race detector"
  # The whole checkout, read-only: the tests compare against contracts/ and cannot leave files behind.
  docker run --rm -v "${root}:/src:ro" -w /src/products-api -e GOFLAGS=-buildvcs=false \
    -v b2b-orders-go-cache:/go/pkg "$GO_IMAGE" sh -c 'go vet ./... && go test -race -count=1 -coverprofile=/tmp/c.out ./internal/... && go tool cover -func=/tmp/c.out | awk '"'"'/^total:/ {sub("%","",$3); if ($3+0 < 90) {print "coverage " $3 "% < 90%"; exit 1}}'"'"''
  echo "== clients-api (NestJS): typecheck, lint, unit and endpoint tests"
  # Anonymous volume for node_modules: Linux binaries never land in (or clash with) the host checkout.
  # contracts/ is mounted read-only next to /src, where the tests expect it (../contracts, as in the repository).
  docker run --rm -v "${root}/clients-api:/src" -v /src/node_modules -v "${root}/contracts:/contracts:ro" \
    -w /src "$NODE_IMAGE" sh -c 'npm ci --ignore-scripts --no-audit --no-fund --loglevel=error && npm run -s typecheck && npm run -s lint:ci && npm run -s test:cov -- --silent && npm run -s test:e2e -- --silent'
  echo "== order-processor (Java): build and tests (*IT classes need Docker for Testcontainers: they run in CI and with ./mvnw verify on the host)"
  # Anonymous volume for target/: on Linux hosts the build output would otherwise be root-owned in the checkout.
  docker run --rm -v "${root}/order-processor:/src" -v /src/target -v "${root}/contracts:/contracts:ro" -w /src -v b2b-orders-m2:/root/.m2 "$JDK_IMAGE" \
    sh -c 'sh ./mvnw -B -q -C verify -DskipITs -Djacoco.skip=true'
  echo "NOTE: order-processor integration tests (*IT, Testcontainers) were SKIPPED: this container has no Docker."
  echo "      The JaCoCo 90% gate is skipped too (it needs unit+IT coverage together); it is enforced by ./mvnw verify and CI."
  echo "      Run them with: cd order-processor && ./mvnw -B verify   (needs Docker; CI runs them too)"
  echo "All tests passed"
}

# Regenerates the specifications from the code. Review the result with `git diff contracts/openapi`: a contract
# change travels in the same PR as the code (ADR-003). Written to a temporary file first, so a failed export
# never truncates the committed contract.
cmd_openapi() {
  local root; root="$(host_dir .)"
  export_spec products-api contracts/openapi/products-api.yaml \
    docker run --rm -v "${root}/products-api:/src:ro" -w /src -e GOFLAGS=-buildvcs=false \
    -v b2b-orders-go-cache:/go/pkg "$GO_IMAGE" go run ./cmd/products-api openapi
  # npm's own output goes to stderr: stdout must contain only the specification.
  export_spec clients-api contracts/openapi/clients-api.yaml \
    docker run --rm -v "${root}/clients-api:/src:ro" -v /src/node_modules -w /src "$NODE_IMAGE" \
    sh -c 'npm ci --ignore-scripts --no-audit --no-fund --loglevel=error >&2 && npm run -s openapi:export'
  echo "== Review the changes with: git diff contracts/openapi"
}

# export_spec <service> <output file> <command...>: the command prints the specification on stdout.
export_spec() {
  local service="$1" out="$2"; shift 2
  if ! "$@" > "${out}.tmp"; then
    rm -f "${out}.tmp"   # never leave a partial file that could be committed by mistake
    die "OpenAPI export of ${service} failed"
  fi
  mv "${out}.tmp" "$out"
  echo "== Exported ${out}"
}

# Builds from `git archive HEAD`, so ignored files (node_modules, .env...) never end up in an image.
build_and_deploy() {
  local target="$1" version svc src
  require_git
  [ -z "$(git status --porcelain)" ] || die "uncommitted changes: commit first, so the images match a real code version"
  version="$(version_of HEAD)"
  echo "== Building code version ${version} (platform ${PLATFORM_VERSION})"
  src="$(mktemp -d)"
  # shellcheck disable=SC2064
  trap "rm -rf '${src}'" EXIT
  git -c core.autocrlf=false archive --format=tar HEAD | tar -x -C "$src"
  for svc in $SERVICES; do export "$(image_var "$svc")=b2b-orders/${svc}:${version}"; done
  docker compose -f "$(host_dir "$src")/docker-compose.yml" build
  rm -rf "$src"
  trap - EXIT
  for svc in $SERVICES; do docker tag "b2b-orders/${svc}:${version}" "b2b-orders/${svc}:${PLATFORM_VERSION}"; done
  bash scripts/deploy.sh "$target"
}

cmd_down() {
  local env="dev" volumes="" project arg
  for arg in "$@"; do
    case "$arg" in -v|--volumes) volumes="-v" ;; *) env="$arg" ;; esac
  done
  project="$(project_of "$env")"
  # -f docker-compose.yml: dev's override only adds ports, so it is not needed to tear any environment down.
  docker compose -p "$project" -f docker-compose.yml down $volumes
}

cmd_smoke() {
  local project; project="$(project_of "${1:-dev}")"
  sh scripts/smoke-test.sh "$project"
}

# FAULT_INJECTION_ENABLED the running products-api was given (false when absent).
fault_injection_of() {
  local container
  container="$(docker compose -p "$1" -f docker-compose.yml ps -q products-api | head -n 1)"
  [ -n "$container" ] || die "environment '$2' is not running; start it first (./run.sh up, or ./run.sh staging)"
  docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$container" | sed -n 's/^FAULT_INJECTION_ENABLED=//p'
}

# QA test runner (e2e/): a "qa" Compose profile that joins the environment's networks. Deployments never run it,
# and it refuses production. The HTML report and traces land in a host directory (default e2e/playwright-report).
# qa_run <env> <label> <command...>: command is the container command (empty: the image default, the e2e suite).
qa_run() {
  local env="$1" label="$2" project faults report; shift 2
  [ "$env" != "production" ] || die "the QA suite does not run against production (dev or staging)"
  project="$(project_of "$env")"
  faults="$(fault_injection_of "$project" "$env")"
  report="${E2E_REPORT_DIR:-$(host_dir .)/e2e/playwright-report}"
  # Fresh report dir on every run, created by the host user: leftovers from earlier runs (possibly written by another
  # uid) cannot collide, and the container, running as this same uid/gid (--user below), can write it without 0777.
  rm -rf "$report" || true
  [ ! -e "$report" ] || die "cannot remove the previous report directory '$report'; delete it manually (it may belong to another user) and retry"
  mkdir -p "$report" || die "cannot create the report directory '$report'"
  chmod 0775 "$report"
  echo "== ${label} against ${project} (fault injection: ${faults:-false})"
  export E2E_REPORT_DIR="$report"
  docker compose -p "$project" -f docker-compose.yml --profile qa build qa-e2e
  # --no-deps: the target stack is never touched by a test run. --user: the report is written as the host user.
  # The exit code is the test run's own (docker compose run propagates the container's status).
  local rc=0
  FAULT_INJECTION_EXPECTED="${faults:-false}" docker compose -p "$project" -f docker-compose.yml --profile qa run --rm --no-deps --user "$(id -u):$(id -g)" qa-e2e "$@" || rc=$?
  return "$rc"
}

cmd_e2e() {
  qa_run "${1:-dev}" "QA end-to-end"
}

# Load figures are meaningless with fault injection on, so it must be off in the target.
cmd_load() {
  local env="${1:-dev}"
  [ "$env" = "production" ] || [ "$(fault_injection_of "$(project_of "$env")" "$env")" != "true" ] \
    || die "fault injection is enabled in '${env}': restart it with FAULT_INJECTION_ENABLED=false for a load test"
  qa_run "$env" "Load test" node dist/load/load-test.js
}

# Local QA tools (docker-compose.tools.yml): their own Compose project beside a RUNNING dev or staging, never production.
# Deployments (scripts/deploy.sh) load docker-compose.yml only, so these tools can never reach production.
cmd_tools() {
  local action="${1:-}" env="${2:-dev}" project console prometheus
  case "$action" in up|down) ;; *) die "usage: ./run.sh tools up|down [dev|staging]" ;; esac
  [ "$env" != "production" ] || die "the local tools do not run against production (dev or staging)"
  project="$(project_of "$env")"
  case "$env" in
    dev) console=28085; prometheus=28090 ;;
    *) console=18085; prometheus=18090 ;;
  esac
  export TOOLS_ENV="$env" TOOLS_CONSOLE_PORT="${TOOLS_CONSOLE_PORT:-$console}" TOOLS_PROMETHEUS_PORT="${TOOLS_PROMETHEUS_PORT:-$prometheus}"
  local port
  for port in "$TOOLS_CONSOLE_PORT" "$TOOLS_PROMETHEUS_PORT"; do
    [[ "$port" =~ ^[0-9]{1,5}$ ]] && [ "$port" -ge 1 ] && [ "$port" -le 65535 ]       || die "invalid port '${port}' (TOOLS_CONSOLE_PORT / TOOLS_PROMETHEUS_PORT must be 1-65535)"
  done
  if [ "$action" = "down" ]; then
    docker compose -p "${project}-tools" -f docker-compose.tools.yml down
    return
  fi
  docker network inspect "${project}_data" >/dev/null 2>&1 \
    || die "environment '${env}' is not running (network ${project}_data not found); start it first (./run.sh up, or ./run.sh staging)"
  docker compose -p "${project}-tools" -f docker-compose.tools.yml up -d --wait
  echo "Kafka UI: http://127.0.0.1:${TOOLS_CONSOLE_PORT}   Prometheus: http://127.0.0.1:${TOOLS_PROMETHEUS_PORT} (alerts: /alerts)"
}

case "${1:-help}" in
  up) cmd_up ;;
  test) cmd_test ;;
  openapi) cmd_openapi ;;
  staging) build_and_deploy staging ;;
  production) build_and_deploy production ;;
  smoke) shift; cmd_smoke "${1:-dev}" ;;
  e2e) shift; cmd_e2e "${1:-dev}" ;;
  load) shift; cmd_load "${1:-dev}" ;;
  tools) shift; cmd_tools "$@" ;;
  status) docker compose ls --filter name=b2b-orders ;;
  down) shift; cmd_down "$@" ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
