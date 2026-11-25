#!/usr/bin/env bash
# Builds every Pulse image once with the same version and records the image IDs, so all backend
# roles provably run the identical build. Works on a dev machine and on a production host (plain
# `docker build`; no env file or secrets needed).
#   scripts/build-images.sh [VERSION]          default: PULSE_VERSION from the env file, else "local"
#   DEV_IMAGES=false scripts/build-images.sh   skip the dev-only Mailpit and e2e-target images
# Optional: MAVEN_IMAGE / NODE_IMAGE / JRE_IMAGE override the pinned base images (e.g. a registry
# mirror); BUILD_NETWORK=host for builds behind a local proxy; APK_UPGRADE=false skips `apk upgrade` where the Alpine CDN is unreachable.
source "$(dirname "$0")/lib.sh"
need docker
VERSION="${1:-$(env_get PULSE_VERSION || true)}"; VERSION="${VERSION:-local}"
APK=${APK_UPGRADE:-$(env_get APK_UPGRADE || true)}; APK=${APK:-true}
repo=$(ENV_FILE=.env.production env_get PULSE_IMAGE_REPO 2>/dev/null || true); repo=${repo:-pulse}
net=(); [[ -n "${BUILD_NETWORK:-}" ]] && net=(--network "$BUILD_NETWORK")   # e.g. host, behind a proxy
opt=(${net[@]+"${net[@]}"})
for a in MAVEN_IMAGE JRE_IMAGE NODE_IMAGE; do [[ -n "${!a:-}" ]] && opt+=(--build-arg "$a=${!a}"); done

log "pulse-server:$VERSION"
docker build ${opt[@]+"${opt[@]}"} --build-arg PULSE_VERSION="$VERSION" -t "pulse-server:$VERSION" -t "$repo/pulse-server:$VERSION" backend
log "pulse-frontend:$VERSION"
docker build ${opt[@]+"${opt[@]}"} --build-arg PULSE_VERSION="$VERSION" -t "pulse-frontend:$VERSION" -t "$repo/pulse-frontend:$VERSION" frontend
log "pulse-postgres:16-hardened (APK_UPGRADE=$APK)"
docker build ${net[@]+"${net[@]}"} --build-arg APK_UPGRADE="$APK" -t pulse-postgres:16-hardened -t "$repo/pulse-postgres:16-hardened" infrastructure/docker/postgres
if [[ "${DEV_IMAGES:-true}" == true ]]; then
  log "dev-only images: pulse-mailpit:dev, pulse-e2e-target:local"
  docker build ${net[@]+"${net[@]}"} --build-arg APK_UPGRADE="$APK" -t pulse-mailpit:dev infrastructure/docker/mailpit
  docker build -t pulse-e2e-target:local infrastructure/docker/e2e-target
fi
mkdir -p verification
{ echo "version=$VERSION built=$(date -u +%FT%TZ)"
  for i in pulse-server:$VERSION pulse-frontend:$VERSION pulse-postgres:16-hardened; do
    echo "$i $(docker image inspect --format '{{.Id}} {{.Architecture}} user={{.Config.User}}' "$i")"; done; } | tee "verification/images-$VERSION.local.txt"
