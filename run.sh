#!/usr/bin/env bash
# Single entry point to run, test and deploy the platform locally (ADR-005). Only Docker is required:
# builds and tests run inside containers, so Go, Node and Java do not need to be installed. No credentials.
#
#   ./run.sh up                 build and start the development stack (b2b-orders-dev, ports 2808x) + smoke test
#   ./run.sh test               unit/integration tests of the three services, inside containers
#   ./run.sh openapi            export the OpenAPI generated from the code into contracts/openapi (ADR-003)
#   ./run.sh staging            build the committed code (HEAD), deploy staging (1808x) and verify it (smoke test).
#                               Deployment does NOT mark the version: that is QA's job (e2e staging)
#   ./run.sh e2e [env]          QA end-to-end suite against a RUNNING dev (default) or staging; never production.
#                               On staging, if it passes, marks the deployed code version as verified for production
#   ./run.sh production [ref]   deploy to production (808x) the SAME images that passed QA on staging (default: HEAD)
#   ./run.sh smoke [env]        smoke test an environment: dev (default), staging or production
#   ./run.sh status             running environments
#   ./run.sh down [env] [-v]    stop an environment (dev by default); -v also deletes its data volumes
#
# Images are identified by the git TREE of the code (not the commit): merging release into main creates a new
# commit with the same tree, so `./run.sh production` on main finds the images that passed staging on release.
set -euo pipefail
export MSYS_NO_PATHCONV=1                       # Git Bash on Windows: keep container paths untouched
cd "$(dirname "${BASH_SOURCE[0]}")"

SERVICES="products-api clients-api order-processor kafka-init"
GO_IMAGE="golang:1.27.4"
NODE_IMAGE="node:22.23.5-alpine"
JDK_IMAGE="eclipse-temurin:21.0.13_9-jdk-alpine"   # same as order-processor/Dockerfile; has unzip, so mvnw
                                                  # downloads the .zip whose SHA-256 is pinned
VERSION_LENGTH=12

die() { echo "error: $*" >&2; exit 1; }
usage() { sed -n '2,18p' "$0" | sed 's/^# \{0,1\}//'; }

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

verified_tag() { echo "b2b-orders/$1:staging-verified-$2"; }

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
    -v b2b-orders-go-cache:/go/pkg "$GO_IMAGE" sh -c 'go vet ./... && go test -race -count=1 ./...'
  echo "== clients-api (NestJS): typecheck, lint, unit and endpoint tests"
  # Anonymous volume for node_modules: Linux binaries never land in (or clash with) the host checkout.
  # contracts/ is mounted read-only next to /src, where the tests expect it (../contracts, as in the repository).
  docker run --rm -v "${root}/clients-api:/src" -v /src/node_modules -v "${root}/contracts:/contracts:ro" \
    -w /src "$NODE_IMAGE" sh -c 'npm ci --ignore-scripts --no-audit --no-fund --loglevel=error && npm run -s typecheck && npm run -s lint:ci && npm test -- --silent && npm run -s test:e2e -- --silent'
  echo "== order-processor (Java): build and tests (*IT classes need Docker for Testcontainers: they run in CI and with ./mvnw verify on the host)"
  # Anonymous volume for target/: on Linux hosts the build output would otherwise be root-owned in the checkout.
  docker run --rm -v "${root}/order-processor:/src" -v /src/target -w /src -v b2b-orders-m2:/root/.m2 "$JDK_IMAGE" \
    sh -c 'sh ./mvnw -B -q -C verify -DskipITs'
  echo "NOTE: order-processor integration tests (*IT, Testcontainers) were SKIPPED: this container has no Docker."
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

cmd_staging() {
  require_git
  [ -z "$(git status --porcelain)" ] || die "uncommitted changes: commit first, so the images match a real code version"
  local version svc src
  version="$(version_of HEAD)"
  # A previous verification of this version must not survive a new (possibly failing) attempt.
  for svc in $SERVICES; do docker image rm "$(verified_tag "$svc" "$version")" >/dev/null 2>&1 || true; done

  echo "== Building images for code version ${version} (commit $(git rev-parse --short HEAD))"
  # Build from `git archive HEAD`, not from the working directory: ignored files (node_modules, target, .env...)
  # can never end up in an image labelled with this version.
  src="$(mktemp -d)"
  # The path is expanded now: `src` is local and no longer exists when an EXIT trap runs (set -u would fail).
  # shellcheck disable=SC2064
  trap "rm -rf '${src}'" EXIT
  git -c core.autocrlf=false archive --format=tar HEAD | tar -x -C "$src"
  for svc in $SERVICES; do export "$(image_var "$svc")=b2b-orders/${svc}:${version}"; done
  docker compose -f "$(host_dir "$src")/docker-compose.yml" build
  rm -rf "$src"
  trap - EXIT

  DEPLOY_SOURCE="tree ${version}, commit $(git rev-parse --short HEAD)" bash scripts/deploy.sh staging
  # Deployment only verifies that the environment is healthy. Marking the version for production is QA's decision.
  echo "== Code version ${version} deployed on staging. Next: ./run.sh e2e staging (QA; if it passes, the version is"
  echo "   marked as verified and can be promoted with ./run.sh production)"
}

# Code version running on staging, taken from the images its containers were created from. All four services must
# run b2b-orders/<service>:<version> of the SAME version: anything else (rollback tags, digests, mixed versions)
# is not something QA can vouch for.
staging_deployed_version() {
  local project="$1" svc container containers image found="" ver
  for svc in $SERVICES; do
    containers="$(docker compose -p "$project" -f docker-compose.yml ps -a -q "$svc")" || die "cannot list the $svc containers"
    [ -n "$containers" ] || die "staging has no $svc container; deploy it first (./run.sh staging)"
    for container in $containers; do
      image="$(docker inspect -f '{{.Config.Image}}' "$container")" || die "cannot inspect the $svc container"
      [[ "$image" =~ ^b2b-orders/${svc}:([0-9a-f]{7,40})$ ]] \
        || die "staging runs '${image}' for $svc, not b2b-orders/${svc}:<version>; redeploy with ./run.sh staging"
      ver="${BASH_REMATCH[1]}"
      [ -z "$found" ] || [ "$found" = "$ver" ] || die "staging services run different versions (${found} and ${ver})"
      found="$ver"
    done
  done
  echo "$found"
}

cmd_production() {
  require_git
  local ref="${1:-HEAD}" version svc
  version="$(version_of "$ref")"
  for svc in $SERVICES; do
    docker image inspect "$(verified_tag "$svc" "$version")" >/dev/null 2>&1 \
      || die "the code of '${ref}' (version ${version}) has not passed staging; run ./run.sh staging and then ./run.sh e2e staging on it first"
    # Deploy the verified tag itself: it only ever points at the image that passed staging.
    export "$(image_var "$svc")=$(verified_tag "$svc" "$version")"
  done
  DEPLOY_SOURCE="tree ${version}, ref ${ref}" bash scripts/deploy.sh production
  echo "== Production runs code version ${version}: products-api :8081, clients-api :8082, order-processor :8080"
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

# FAULT_INJECTION_ENABLED a running service was given (false when the variable is absent).
service_fault_injection() {   # service_fault_injection <project> <service> <env name for messages>
  local container value
  container="$(docker compose -p "$1" -f docker-compose.yml ps -q "$2" | head -n 1)" \
    || die "cannot list the containers of '$3'"
  [ -n "$container" ] || die "environment '$3' is not running; start it first (./run.sh up, or ./run.sh staging)"
  value="$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$container" \
    | sed -n 's/^FAULT_INJECTION_ENABLED=//p')" || die "cannot inspect $2"
  echo "${value:-false}"
}

# QA end-to-end suite (e2e/): black-box tests of the running APIs, separate from deployment. It is built and run as
# the "qa" Compose profile inside the environment's own network; deploy.sh never calls it, and it refuses production
# (QA data and fault probes do not belong there).
#
# On staging QA is also the promotion gate: if the suite passes, the code version deployed there is marked as
# verified (staging-verified-<version> tags), which is all ./run.sh production accepts. To make the mark mean
# "this committed code passed QA", the QA image is built from `git archive HEAD` (like the staging images) and
# HEAD must be the version deployed on staging. dev never marks and builds from the working directory.
cmd_e2e() {
  local env="${1:-dev}" project faults clients_faults version="" svc src qa_compose
  [ "$env" != "production" ] || die "the QA end-to-end suite does not run against production (dev or staging)"
  project="$(project_of "$env")"
  # The expected fault-injection state is what the running APIs were actually given. Both are deployed with the same
  # value; if they differ, the environment is inconsistent and QA cannot tell what to expect.
  faults="$(service_fault_injection "$project" products-api "$env")"
  clients_faults="$(service_fault_injection "$project" clients-api "$env")"
  [ "$faults" = "$clients_faults" ] \
    || die "fault injection differs between services (products-api: ${faults}, clients-api: ${clients_faults}); redeploy '${env}' so both have the same FAULT_INJECTION_ENABLED"

  qa_compose="docker-compose.yml"
  export QA_E2E_IMAGE="b2b-orders/qa-e2e:dev"
  if [ "$env" = "staging" ]; then
    require_git
    version="$(staging_deployed_version "$project")"
    [ "$(version_of HEAD)" = "$version" ] \
      || die "staging runs code version ${version} but HEAD is $(version_of HEAD): QA the checked-out code or redeploy staging"
    # A previous verification of this version must not survive a new (possibly failing) QA run.
    for svc in $SERVICES; do docker image rm "$(verified_tag "$svc" "$version")" >/dev/null 2>&1 || true; done
    export QA_E2E_IMAGE="b2b-orders/qa-e2e:staging-${version}"
    src="$(mktemp -d)"
    # The path is expanded now: `src` is local and no longer exists when an EXIT trap runs (set -u would fail).
    # shellcheck disable=SC2064
    trap "rm -rf '${src}'" EXIT
    git -c core.autocrlf=false archive --format=tar HEAD | tar -x -C "$src"
    qa_compose="$(host_dir "$src")/docker-compose.yml"
  fi

  echo "== QA end-to-end against ${project} (fault injection: ${faults:-false})"
  docker compose -p "$project" -f "$qa_compose" --profile qa build qa-e2e || die "cannot build the QA image"
  [ -z "${src:-}" ] || { rm -rf "$src"; trap - EXIT; }
  # --no-deps: the target stack is never touched, recreated or rebuilt by a test run.
  FAULT_INJECTION_EXPECTED="${faults:-false}" \
    docker compose -p "$project" -f docker-compose.yml --profile qa run --rm --no-deps qa-e2e \
    || die "QA end-to-end FAILED against ${project}${version:+; code version ${version} is NOT marked as verified}"

  [ "$env" = "staging" ] || return 0
  for svc in $SERVICES; do
    docker tag "b2b-orders/${svc}:${version}" "$(verified_tag "$svc" "$version")" \
      || die "image b2b-orders/${svc}:${version} is missing; redeploy staging with ./run.sh staging"
  done
  echo "== QA passed: code version ${version} marked as verified. Promote with: ./run.sh production (from this commit"
  echo "   or any commit with the same code, e.g. main after merging release)"
}

case "${1:-help}" in
  up) cmd_up ;;
  test) cmd_test ;;
  openapi) cmd_openapi ;;
  staging) cmd_staging ;;
  production) shift; cmd_production "${1:-HEAD}" ;;
  smoke) shift; cmd_smoke "${1:-dev}" ;;
  e2e) shift; cmd_e2e "${1:-dev}" ;;
  status) docker compose ls --filter name=b2b-orders ;;
  down) shift; cmd_down "$@" ;;
  help|-h|--help) usage ;;
  *) usage; exit 2 ;;
esac
