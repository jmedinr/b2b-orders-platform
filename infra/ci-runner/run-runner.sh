#!/usr/bin/env bash
# Runs the deploy-only self-hosted runner on this machine (ADR-004).
#
# Each iteration:
#   1. asks GitHub for a single-use JIT runner configuration, using YOUR existing `gh` login
#      (the token never leaves the gh keyring and is never written to disk);
#   2. starts a FRESH container that runs exactly one job and is removed afterwards.
#
# The runner image (and its job-started hook, the control that keeps the runner deploy-only) is built from a git
# ref, `origin/main` by default, never from the working tree: a branch checked out locally cannot change it.
#
# Usage:  bash infra/ci-runner/run-runner.sh          (Ctrl+C to stop)
#         RUNNER_SOURCE_REF=origin/release bash infra/ci-runner/run-runner.sh   (first bootstrap, see README)
# Needs:  git, gh (authenticated, admin access to the repo), Docker running.
set -euo pipefail

REPO="${RUNNER_REPO:-jmedinr/b2b-orders-platform}"
SOURCE_REF="${RUNNER_SOURCE_REF:-origin/main}"
IMAGE="b2b-orders/ci-runner:local"
RUNNER_GROUP_ID=1            # "Default" group: the only one available to personal repositories
RETRY_DELAY_SECONDS=15
RUNNER_MEMORY="2g"
RUNNER_PIDS=512

command -v gh >/dev/null || { echo "gh CLI is required" >&2; exit 1; }
gh auth status >/dev/null 2>&1 || { echo "Run 'gh auth login' first" >&2; exit 1; }

trap 'echo; echo "Stopping deploy runner"; exit 130' INT TERM

cd "$(git rev-parse --show-toplevel)"
git fetch --quiet origin
echo "Building runner image ${IMAGE} from ${SOURCE_REF}:infra/ci-runner ..."
# The archive of that tree is the build context: no host paths involved (also avoids Git Bash path translation).
git archive --format=tar "${SOURCE_REF}:infra/ci-runner" | docker build --quiet -t "${IMAGE}" - >/dev/null

echo "Deploy runner for ${REPO} (labels self-hosted, b2b-deploy). Ctrl+C to stop."
while true; do
  name="b2b-deploy-$(date +%Y%m%d%H%M%S)-${RANDOM}"
  if ! jit="$(gh api -X POST "repos/${REPO}/actions/runners/generate-jitconfig" \
        -f name="${name}" -F runner_group_id="${RUNNER_GROUP_ID}" \
        -f 'labels[]=self-hosted' -f 'labels[]=b2b-deploy' -f work_folder=_work \
        --jq '"\(.runner.id) \(.encoded_jit_config)"')"; then
    echo "Could not get a JIT configuration; retrying in ${RETRY_DELAY_SECONDS}s" >&2
    sleep "${RETRY_DELAY_SECONDS}"
    continue
  fi
  runner_id="${jit%% *}"
  jit_config="${jit#* }"
  unset jit

  echo "[$(date -u +%FT%TZ)] ${name} waiting for one deploy job..."
  # --group-add 0: the Docker Desktop socket is root:root 0660. Socket access is root-equivalent by design
  # (accepted risk T-34); the container has no sudo, no capabilities, no host network, and bounded resources.
  # The JIT config is visible in the container arguments while it lives (single-use; documented in RS-18d).
  if ! MSYS_NO_PATHCONV=1 docker run --rm --name "${name}" \
      --group-add 0 \
      --security-opt no-new-privileges:true \
      --cap-drop ALL \
      --memory "${RUNNER_MEMORY}" --pids-limit "${RUNNER_PIDS}" \
      -v /var/run/docker.sock:/var/run/docker.sock \
      "${IMAGE}" --jitconfig "${jit_config}"; then
    echo "Runner exited with an error; retrying in ${RETRY_DELAY_SECONDS}s" >&2
    sleep "${RETRY_DELAY_SECONDS}"
  fi
  unset jit_config
  # Ephemeral runners deregister after their job; this also removes one that never got a job.
  gh api -X DELETE "repos/${REPO}/actions/runners/${runner_id}" >/dev/null 2>&1 || true
done
