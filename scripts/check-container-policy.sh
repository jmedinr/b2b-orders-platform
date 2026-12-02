#!/usr/bin/env sh
# Container hardening policy (RS-09), checked on the resolved Compose model so it covers what actually deploys.
# Every exception is listed here on purpose, with its reason in docker-compose.yml: anything else fails.
set -eu

# --profile qa: the QA suite can also run on the host, so it must meet the same policy.
model="$(docker compose -f docker-compose.yml --profile qa config --format json)"

check() {   # check <description> <jq filter that returns the offending services, one per line>
  offenders="$(printf '%s' "$model" | jq -r "$2")"
  if [ -n "$offenders" ]; then
    echo "FAIL  $1: $(echo "$offenders" | tr '\n' ' ')"
    return 1
  fi
  echo "OK    $1"
}

status=0
check "every service drops all capabilities" \
  '.services | to_entries[] | select((.value.cap_drop // []) | index("ALL") | not) | .key' || status=1
check "every service sets no-new-privileges" \
  '.services | to_entries[] | select((.value.security_opt // []) | index("no-new-privileges:true") | not) | .key' || status=1
check "every service limits processes" \
  '.services | to_entries[] | select((.value.pids_limit // .value.deploy.resources.limits.pids // null) == null) | .key' || status=1
check "long-running services limit memory (exception: kafka-init, one-shot)" \
  '.services | to_entries[] | select(.key != "kafka-init") | select(.value.deploy.resources.limits.memory == null) | .key' || status=1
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

exit "$status"
