#!/usr/bin/env bash
# Production single-host deployment of an already built + scanned version.
#   scripts/deploy-compose.sh 1.0.0
# Steps: preflight -> backup -> pull -> start datastores -> API (migrations) -> roles -> verify.
# The previously running version is recorded in .deploy/previous-version for scripts/rollback.sh.
PULSE_TARGET=prod source "$(dirname "$0")/lib.sh"
VERSION=${1:?usage: deploy-compose.sh VERSION}
mkdir -p .deploy
current=$(env_get PULSE_VERSION || true)
cp .env.production .deploy/env.before-deploy && chmod 600 .deploy/env.before-deploy
sed -i.bak "s/^PULSE_VERSION=.*/PULSE_VERSION=$VERSION/" .env.production && rm -f .env.production.bak
scripts/preflight.sh --production
if [[ -n "$(compose ps -q postgres 2>/dev/null)" ]]; then log "pre-deployment backup"; PULSE_TARGET=prod scripts/backup.sh; fi
# Images come from a registry (PULSE_IMAGE_REPO) or from scripts/build-images.sh on this host.
compose pull --ignore-pull-failures --quiet 2>/dev/null || true
missing=$(for i in $(compose config --images); do docker image inspect "$i" >/dev/null 2>&1 || echo "$i"; done)
[[ -z "$missing" ]] || die "images not available locally or in the registry: $(echo $missing). Build them with scripts/build-images.sh $VERSION or push them to PULSE_IMAGE_REPO."
compose up -d --wait postgres redis rabbitmq
compose up -d --wait api            # Flyway migrations (must be backward compatible: expand/contract)
compose up -d --wait scheduler incident notifier worker frontend caddy
if PULSE_TARGET=prod scripts/verify-deployment.sh; then
  [[ -n "$current" && "$current" != "$VERSION" ]] && echo "$current" > .deploy/previous-version
  echo "$VERSION" > .deploy/current-version
  log "deployed $VERSION"
else
  warn "verification failed - run scripts/rollback.sh to return to ${current:-the previous version}"; exit 1
fi
