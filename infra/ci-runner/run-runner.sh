#!/usr/bin/env bash
# Runs the deploy-only self-hosted runner on this machine (ADR-004).
#
# Each iteration:
#   1. asks GitHub for a single-use JIT runner configuration, using YOUR existing `gh` login
#      (the token never leaves the gh keyring and is never written to disk);
#   2. starts a FRESH container that runs exactly one job and is removed afterwards.
#
# Usage:  bash infra/ci-runner/run-runner.sh          (Ctrl+C to stop)
# Needs:  gh (authenticated, admin access to the repo), Docker running.
set -euo pipefail
export MSYS_NO_PATHCONV=1   # Git Bash on Windows: keep /var/run/docker.sock untouched

REPO="${RUNNER_REPO:-jmedinr/b2b-orders-platform}"
LABEL="b2b-deploy"
IMAGE="b2b-orders/ci-runner:local"
RUNNER_GROUP_ID=1            # "Default" group: the only one available to personal repositories
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RETRY_DELAY_SECONDS=15

command -v gh >/dev/null || { echo "gh CLI is required" >&2; exit 1; }
gh auth status >/dev/null 2>&1 || { echo "Run 'gh auth login' first" >&2; exit 1; }

echo "Building runner image ${IMAGE}..."
docker build --quiet -t "${IMAGE}" "${SCRIPT_DIR}" >/dev/null

echo "Deploy runner for ${REPO} (label ${LABEL}). Ctrl+C to stop."
while true; do
  name="b2b-deploy-$(date +%Y%m%d%H%M%S)"
  if ! jit_config="$(gh api -X POST "repos/${REPO}/actions/runners/generate-jitconfig" \
        -f name="${name}" -F runner_group_id="${RUNNER_GROUP_ID}" -f 'labels[]='"${LABEL}" \
        -f work_folder=_work --jq .encoded_jit_config)"; then
    echo "Could not get a JIT configuration; retrying in ${RETRY_DELAY_SECONDS}s" >&2
    sleep "${RETRY_DELAY_SECONDS}"
    continue
  fi

  echo "[$(date -u +%FT%TZ)] ${name} waiting for one deploy job..."
  # --group-add 0: the Docker Desktop socket is root:root 0660. Socket access is root-equivalent by design
  # (accepted risk T-34); the container itself has no sudo, no extra capabilities and no host network.
  docker run --rm --name "${name}" \
    --group-add 0 \
    --security-opt no-new-privileges:true \
    --cap-drop ALL \
    -v /var/run/docker.sock:/var/run/docker.sock \
    "${IMAGE}" --jitconfig "${jit_config}" || echo "runner exited with an error" >&2
  unset jit_config
done
