#!/usr/bin/env bash
# Builds every Pulse image once with the same PULSE_VERSION and records the resulting image IDs,
# so all backend roles provably run the identical build.
source "$(dirname "$0")/lib.sh"
VERSION="${1:-$(env_get PULSE_VERSION || true)}"; VERSION="${VERSION:-local}"
export PULSE_VERSION="$VERSION"
log "Building pulse-server:$VERSION, pulse-frontend:$VERSION and infrastructure images"
compose build --pull=false api frontend postgres mailpit e2e-target
mkdir -p verification
{ echo "version=$VERSION built=$(date -u +%FT%TZ)"
  for i in pulse-server:$VERSION pulse-frontend:$VERSION pulse-postgres:16-hardened; do
    echo "$i $(docker image inspect --format '{{.Id}} {{.Architecture}}' "$i")"; done; } | tee "verification/images-$VERSION.txt"
