#!/bin/sh
# Blocks incompatible changes to the HTTP contracts (ADR-003).
#
#   1. Canaries: oasdiff must detect the known breaking changes in contracts/canaries/openapi. If an update of the
#      tool stops detecting them (e.g. loses OpenAPI 3.1 support), this check fails instead of passing silently.
#   2. Every contracts/openapi/*.yaml is compared with the same file on the base ref (default origin/main; CI
#      passes the target branch of the pull request). A specification that does not exist on the base yet is new,
#      so there is nothing to break; one that exists on the base but not here was removed, which fails.
#
# oasdiff returns 0 even when it finds breaking changes unless --fail-on is given, hence --fail-on ERR.
# Usage: sh scripts/check-openapi-breaking.sh [base-ref]
set -eu
export MSYS_NO_PATHCONV=1   # Git Bash on Windows: keep container paths untouched

# Pinned by digest: the canaries were verified with this exact build (ADR-003, version 079357f).
OASDIFF_IMAGE="tufin/oasdiff@sha256:5e6d21b8a51c7154c8a50ea794bec1e6e5b1a5f9d4e3fded3637391b9ff75da2"
BASE_REF="${1:-origin/main}"

cd "$(dirname "$0")/.."
host_dir() { (cd "$1" && (pwd -W 2>/dev/null || pwd)); }

# oasdiff_breaking <dir> <base> <revision>: paths relative to <dir>, mounted read-only.
oasdiff_breaking() {
  docker run --rm -v "$(host_dir "$1"):/w:ro" -w /w "$OASDIFF_IMAGE" breaking "$2" "$3" --fail-on ERR
}

status=0
canaries="contracts/canaries/openapi"

echo "== Canaries: known breaking changes must be detected"
oasdiff_breaking "$canaries" base.yaml base.yaml >/dev/null || { echo "FAIL: identical specs reported as breaking"; status=1; }
for broken in "$canaries"/broken-*.yaml; do
  name="$(basename "$broken")"
  # Detected = non-zero exit AND a reported breaking-change rule (e.g. "[request-parameter-enum-value-removed]").
  # A malformed canary also exits non-zero, but reports no rule, so it cannot pass as "detected".
  if out="$(oasdiff_breaking "$canaries" base.yaml "$name" 2>&1)"; then
    echo "FAIL: $name was not detected as breaking"
    status=1
  elif printf '%s\n' "$out" | grep -Eq '\[[a-z0-9-]+\]'; then
    echo "ok: $name detected"
  else
    echo "FAIL: $name made oasdiff fail without reporting a breaking change:"
    printf '%s\n' "$out"
    status=1
  fi
done

echo "== Contracts against ${BASE_REF}"
git rev-parse --verify --quiet "${BASE_REF}^{commit}" >/dev/null || { echo "base ref ${BASE_REF} not found (fetch it first)"; exit 1; }
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
# The whole contracts/openapi of the base, keeping its layout, so relative $refs (./common/problem.yaml) resolve.
mkdir -p "$work/base" "$work/head"
git archive "$BASE_REF" contracts/openapi | tar -x -C "$work/base"
cp -R contracts "$work/head/"
for spec in contracts/openapi/*.yaml; do
  if [ ! -f "$work/base/$spec" ]; then
    echo "new: $spec (not on ${BASE_REF})"
    continue
  fi
  # Both trees mounted under one directory, so the paths are relative to the same root.
  if oasdiff_breaking "$work" "base/$spec" "head/$spec"; then
    echo "ok: $spec"
  else
    echo "FAIL: $spec has breaking changes against ${BASE_REF}; version the API (/v2, expand and contract)"
    status=1
  fi
done
# Removing a whole specification is the biggest breaking change of all.
for spec in "$work"/base/contracts/openapi/*.yaml; do
  [ -e "$spec" ] || continue
  name="contracts/openapi/$(basename "$spec")"
  if [ ! -f "$name" ]; then
    echo "FAIL: $name exists on ${BASE_REF} but was removed"
    status=1
  fi
done
exit "$status"
