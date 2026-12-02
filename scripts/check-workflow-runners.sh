#!/usr/bin/env sh
# DETECTIVE check (RS-18a): only deploy.yml may target the self-hosted deploy runner, and no workflow may call
# reusable workflows from other repositories. The PREVENTIVE control is the runner's job-started hook
# (infra/ci-runner/job-started.sh), which a branch cannot change; this check reports attempts early in PRs.
#
# Allowlist, not denylist: outside deploy.yml every `runs-on` must be a single literal GitHub-hosted label
# (ubuntu-*, windows-*, macos-*). Lists, mappings, expressions and custom labels all fail.
set -eu

WORKFLOWS_DIR="${1:-.github/workflows}"
ALLOWED="deploy.yml"
HOSTED='^[[:space:]]*runs-on:[[:space:]]*(ubuntu|windows|macos)-[A-Za-z0-9.-]+[[:space:]]*(#.*)?$'
status=0

for file in "$WORKFLOWS_DIR"/*.yml "$WORKFLOWS_DIR"/*.yaml; do
  [ -e "$file" ] || continue

  if [ "$(basename "$file")" != "$ALLOWED" ]; then
    offending="$(grep -nE '^[[:space:]]*runs-on:' "$file" | grep -vE "^[0-9]+:${HOSTED#^}" || true)"
    if [ -n "$offending" ]; then
      echo "FAIL  $file uses a runner that is not a literal GitHub-hosted label:"
      printf '%s\n' "$offending" | sed 's/^/        /'
      status=1
    fi
  fi

  # Reusable workflows must come from this repository (./.github/workflows/...).
  external="$(grep -inE '^[[:space:]]*uses:[[:space:]]*[^.[:space:]][^@]*/\.github/workflows/' "$file" || true)"
  if [ -n "$external" ]; then
    echo "FAIL  $file calls a reusable workflow from another repository:"
    printf '%s\n' "$external" | sed 's/^/        /'
    status=1
  fi
done

[ "$status" -eq 0 ] && echo "OK    only $ALLOWED may target the deploy runner; no external reusable workflows"
exit "$status"
