#!/bin/sh
# Runner job-started hook (ACTIONS_RUNNER_HOOK_JOB_STARTED), baked into the runner image (ADR-004, RS-18a).
#
# This is the PREVENTIVE control that keeps the self-hosted runner deploy-only. Workflow files live in branches
# anyone with write access can push, so checks inside workflows are only detective. The image is built locally
# from `main` (run-runner.sh), so a branch cannot change this hook.
#
# Accepted job: repository jmedinr/b2b-orders-platform, workflow .github/workflows/deploy.yml from release or main,
# event push, job id `deploy`. Anything else fails before any step of the job runs.
set -eu

# Hardcoded on purpose: no environment override, so nothing outside this file can widen what the runner accepts.
EXPECTED_REPOSITORY="jmedinr/b2b-orders-platform"
EXPECTED_WORKFLOW="${EXPECTED_REPOSITORY}/.github/workflows/deploy.yml"

refuse() {
  echo "::error::Deploy runner refused this job: $1" >&2
  exit 1
}

[ "${GITHUB_REPOSITORY:-}" = "$EXPECTED_REPOSITORY" ] || refuse "repository '${GITHUB_REPOSITORY:-?}'"
case "${GITHUB_WORKFLOW_REF:-}" in
  "${EXPECTED_WORKFLOW}@refs/heads/release" | "${EXPECTED_WORKFLOW}@refs/heads/main") ;;
  *) refuse "workflow '${GITHUB_WORKFLOW_REF:-?}'" ;;
esac
[ "${GITHUB_EVENT_NAME:-}" = "push" ] || refuse "event '${GITHUB_EVENT_NAME:-?}'"
[ "${GITHUB_JOB:-}" = "deploy" ] || refuse "job '${GITHUB_JOB:-?}'"

echo "Deploy runner accepted ${GITHUB_WORKFLOW_REF} (job ${GITHUB_JOB}, run ${GITHUB_RUN_ID:-?})"
