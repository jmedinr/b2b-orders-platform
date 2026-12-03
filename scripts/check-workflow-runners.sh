#!/usr/bin/env sh
# Guards the ADR-005 decision: CI runs only on GitHub-hosted runners, and no workflow calls reusable workflows from
# other repositories. No self-hosted runner exists, so a workflow that tried to target one would be a regression.
#
# Allowlist, not denylist: every `runs-on` must be a single literal GitHub-hosted label (ubuntu-*, windows-*,
# macos-*). Lists, mappings, expressions and custom labels all fail.
set -eu

WORKFLOWS_DIR="${1:-.github/workflows}"
HOSTED='^[[:space:]]*runs-on:[[:space:]]*(ubuntu|windows|macos)-[A-Za-z0-9.-]+[[:space:]]*(#.*)?$'
status=0

for file in "$WORKFLOWS_DIR"/*.yml "$WORKFLOWS_DIR"/*.yaml; do
  [ -e "$file" ] || continue

  offending="$(grep -nE '^[[:space:]]*runs-on:' "$file" | grep -vE "^[0-9]+:${HOSTED#^}" || true)"
  if [ -n "$offending" ]; then
    echo "FAIL  $file uses a runner that is not a literal GitHub-hosted label:"
    printf '%s\n' "$offending" | sed 's/^/        /'
    status=1
  fi

  # Reusable workflows must come from this repository (./.github/workflows/...).
  external="$(grep -inE '^[[:space:]]*uses:[[:space:]]*[^.[:space:]][^@]*/\.github/workflows/' "$file" || true)"
  if [ -n "$external" ]; then
    echo "FAIL  $file calls a reusable workflow from another repository:"
    printf '%s\n' "$external" | sed 's/^/        /'
    status=1
  fi
done

[ "$status" -eq 0 ] && echo "OK    every job runs on a GitHub-hosted runner; no external reusable workflows"
exit "$status"
