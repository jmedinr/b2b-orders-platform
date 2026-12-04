#!/usr/bin/env sh
# Container hardening policy (RS-09), checked on the resolved Compose model so it covers what actually deploys.
# Every exception is listed here on purpose, with its reason in docker-compose.yml: anything else fails.
set -eu

# The model includes the "qa" profile: the QA suite is not part of a deployment, but it runs on the host against
# one, so it must meet the same hardening. The deployment model (no profiles) is checked separately below.
model="$(docker compose -f docker-compose.yml --profile qa config --format json)"
deployment_model="$(COMPOSE_PROFILES='' docker compose -f docker-compose.yml config --format json)"

check_model() {   # check_model <model json> <description> <jq filter that returns the offending services, one per line>
  offenders="$(printf '%s' "$1" | jq -r "$3")"
  if [ -n "$offenders" ]; then
    echo "FAIL  $2: $(echo "$offenders" | tr '\n' ' ')"
    return 1
  fi
  echo "OK    $2"
}

check() { check_model "$model" "$@"; }   # the application stack (docker-compose.yml, with the "qa" profile)

status=0
check "every service drops all capabilities" \
  '.services | to_entries[] | select((.value.cap_drop // []) | index("ALL") | not) | .key' || status=1
check "every service sets no-new-privileges" \
  '.services | to_entries[] | select((.value.security_opt // []) | index("no-new-privileges:true") | not) | .key' || status=1
check "every service limits processes" \
  '.services | to_entries[] | select((.value.pids_limit // .value.deploy.resources.limits.pids // null) == null) | .key' || status=1
check "every service limits memory" \
  '.services | to_entries[] | select(.value.deploy.resources.limits.memory == null) | .key' || status=1
check "application services have a read-only filesystem (exceptions: kafka, mongodb, kafka-init)" \
  '.services | to_entries[] | select(.key | IN("kafka","mongodb","kafka-init") | not) | select(.value.read_only != true) | .key' || status=1
check "only mongodb adds capabilities, and only CHOWN SETUID SETGID DAC_OVERRIDE" \
  '.services | to_entries[] | select((.value.cap_add // []) | length > 0)
   | select(.key != "mongodb" or ((.value.cap_add | sort) != ["CHOWN","DAC_OVERRIDE","SETGID","SETUID"])) | .key' || status=1
check "no privileged containers" \
  '.services | to_entries[] | select(.value.privileged == true) | .key' || status=1
check "no host network or host PID" \
  '.services | to_entries[] | select(.value.network_mode == "host" or .value.pid == "host") | .key' || status=1
check "no Docker socket mounted into the stack" \
  '.services | to_entries[] | select([.value.volumes[]? | .source // ""] | any(test("docker.sock"))) | .key' || status=1
check "published ports bind to 127.0.0.1 only" \
  '.services | to_entries[] | select([.value.ports[]? | .host_ip // ""] | any(. != "127.0.0.1")) | .key' || status=1

# RS-10: the data network (Kafka, MongoDB) is reachable only by its own services and order-processor. The single
# explicit exception is the QA runner qa-e2e (order-flow tests publish to Kafka); it is excluded from deployments below.
check "only kafka, kafka-init, mongodb, order-processor and the QA runner (qa-e2e) join the data network"   '.services | to_entries[] | select((.value.networks // {}) | has("data"))
   | select(.key | IN("kafka","kafka-init","mongodb","order-processor","qa-e2e") | not) | .key' || status=1

if printf '%s' "$deployment_model" | jq -e '.services | has("qa-e2e")' >/dev/null; then
  echo "FAIL  the QA suite (qa-e2e) must not be part of the deployment model: qa-e2e"
  status=1
else
  echo "OK    the QA suite is excluded from the deployment model"
fi
check "our own images are never pulled from a registry (pull_policy never)" \
  '.services | to_entries[] | select(.key | IN("products-api","clients-api","order-processor","kafka-init","qa-e2e"))
   | select(.value.pull_policy != "never") | .key' || status=1

# Local QA tools (docker-compose.tools.yml): never deployed, but they run beside an environment, so same hardening.
# They join the data network only through the Kafka UI (read-only), which is the single exception (RS-10, RS-26).
tools_model="$(TOOLS_ENV=dev docker compose -f docker-compose.tools.yml config --format json)"
tcheck() { check_model "$tools_model" "tools: $1" "$2"; }
tcheck "every service drops all capabilities"   '.services | to_entries[] | select((.value.cap_drop // []) | index("ALL") | not) | .key' || status=1
tcheck "every service sets no-new-privileges"   '.services | to_entries[] | select((.value.security_opt // []) | index("no-new-privileges:true") | not) | .key' || status=1
tcheck "every service limits processes"   '.services | to_entries[] | select((.value.pids_limit // .value.deploy.resources.limits.pids // null) == null) | .key' || status=1
tcheck "every service limits memory"   '.services | to_entries[] | select(.value.deploy.resources.limits.memory == null) | .key' || status=1
tcheck "every service has a read-only filesystem"   '.services | to_entries[] | select(.value.read_only != true) | .key' || status=1
tcheck "no privileged, host network, host PID or added capabilities"   '.services | to_entries[] | select(.value.privileged == true or .value.network_mode == "host" or .value.pid == "host" or ((.value.cap_add // []) | length > 0)) | .key' || status=1
tcheck "no Docker socket mounted"   '.services | to_entries[] | select([.value.volumes[]? | .source // ""] | any(test("docker.sock"))) | .key' || status=1
tcheck "published ports bind to 127.0.0.1 only"   '.services | to_entries[] | select([.value.ports[]? | .host_ip // ""] | any(. != "127.0.0.1")) | .key' || status=1
tcheck "only kafka-ui joins the data network"   '.services | to_entries[] | select((.value.networks // {}) | has("data")) | select(.key != "kafka-ui") | .key' || status=1
tcheck "kafka-ui is read-only with dynamic configuration off"   '.services | to_entries[] | select(.key == "kafka-ui")
   | select(.value.environment.KAFKA_CLUSTERS_0_READONLY != "true" or .value.environment.DYNAMIC_CONFIG_ENABLED != "false") | .key' || status=1

exit "$status"
