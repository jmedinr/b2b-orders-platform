#!/usr/bin/env sh
# Rollback snapshot, sourced by scripts/deploy.sh and tested by scripts/test-deploy-rollback.sh. POSIX sh.

# snapshot_service <container> <rollback-tag>
# Tags the image a container runs so a rollback can redeploy it. Returns 1 (never aborts a caller running under
# set -e) when that image no longer exists: with the containerd image store an image loses its record once its last
# name is moved or removed, even while a container keeps running from it.
snapshot_service() {
  snapshot_image="$(docker inspect -f '{{.Image}}' "$1" 2>/dev/null)" || return 1
  docker tag "$snapshot_image" "$2" >/dev/null 2>&1 || return 1
}
