#!/usr/bin/env sh
# Regression test: the rollback snapshot must not abort the deploy when the image of the running container is
# gone (containerd image store drops the image record once its last tag is removed/moved, containers keep running).
# Docker is stubbed: no daemon needed. Usage: sh scripts/test-deploy-rollback.sh
set -eu
cd "$(dirname "$0")/.."
. scripts/lib/rollback-snapshot.sh   # defines snapshot_service <container> <rollback-tag>; returns 1 if no snapshot

docker() {
  case "$1" in
    inspect) echo "sha256:${FAKE_IMAGE_ID}" ;;
    tag) [ "$FAKE_IMAGE_EXISTS" = yes ] || { echo "Error response from daemon: No such image: $2" >&2; return 1; } ;;
    *) return 0 ;;
  esac
}

failures=0
check() {  # check <description> <expected exit code> <image exists yes|no>
  FAKE_IMAGE_ID=da33; FAKE_IMAGE_EXISTS="$3"; export FAKE_IMAGE_ID FAKE_IMAGE_EXISTS
  # set -e must survive: the snapshot reports through its exit code, it never kills the caller.
  rc=0; (set -e; snapshot_service c1 b2b-orders/products-api:rollback-x 2>/dev/null) || rc=$?
  if [ "$rc" -eq "$2" ]; then echo "ok   $1"; else echo "FAIL $1 (exit $rc, expected $2)"; failures=$((failures + 1)); fi
}
check "image present -> snapshot taken" 0 yes
check "image gone -> reports no snapshot, no abort" 1 no

# The deploy.sh call pattern: under set -e, a failed snapshot must flow into the || handler and the script go on.
FAKE_IMAGE_ID=da33; FAKE_IMAGE_EXISTS=no; export FAKE_IMAGE_ID FAKE_IMAGE_EXISTS
out="$( (set -e; snapshot_service c1 t 2>/dev/null || echo handled; echo continued) )"
if [ "$out" = "handled
continued" ]; then echo "ok   set -e continues after a failed snapshot"; else echo "FAIL set -e continuation: [$out]"; failures=$((failures + 1)); fi
[ "$failures" -eq 0 ]
