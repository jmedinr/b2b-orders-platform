#!/usr/bin/env sh
# Production gate for T-35, sourced by scripts/deploy.sh and tested by scripts/test-fault-gate.sh.
# POSIX sh: no bashisms, so both callers can use it.

FAULT_GATE_VARIABLE="FAULT_INJECTION_ENABLED"

# fault_gate_offenders <compose-project> <service>...
# Prints one line "<service> (<reason>)" per service that is not provably off. ALL containers of a service are
# checked, stopped ones included (a stale container can be restarted by `compose up`). Reads the configuration the
# container was started with, not its behaviour. Only the exact value "false" or an unset variable counts as off:
# anything else ("true", "TRUE", "0", "") is reported, so a lenient parser elsewhere can never be trusted by accident.
fault_gate_offenders() {
  gate_project="$1"
  shift
  for gate_service in "$@"; do
    gate_containers="$(docker ps -a -q \
      --filter "label=com.docker.compose.project=${gate_project}" \
      --filter "label=com.docker.compose.service=${gate_service}")" || {
      echo "${gate_service} (cannot list its containers)"
      continue
    }
    if [ -z "$gate_containers" ]; then
      echo "${gate_service} (no container)"
      continue
    fi
    for gate_container in $gate_containers; do
      gate_env="$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$gate_container")" || {
        echo "${gate_service} (cannot inspect its configuration)"
        continue
      }
      if printf '%s\n' "$gate_env" | grep -q "^${FAULT_GATE_VARIABLE}="; then
        gate_value="$(printf '%s\n' "$gate_env" | sed -n "s/^${FAULT_GATE_VARIABLE}=//p" | head -n 1)"
        [ "$gate_value" = "false" ] || echo "${gate_service} (${FAULT_GATE_VARIABLE}=${gate_value})"
      fi
    done
  done
}
