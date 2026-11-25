#!/usr/bin/env bash
# Production single-host deployment of an already built + scanned version.
#   scripts/deploy-compose.sh 1.0.0
# Steps: preflight -> backup -> pull -> start datastores -> API (migrations) -> roles -> verify.
# The previously running version is recorded in .deploy/previous-version for scripts/rollback.sh.
PULSE_TARGET=prod source "$(dirname "$0")/lib.sh"
VERSION=${1:?usage: deploy-compose.sh VERSION}
mkdir -p .deploy
current=$(env_get PULSE_VERSION || true)
sed -i.bak "s/^PULSE_VERSION=.*/PULSE_VERSION=$VERSION/" .env.production && rm -f .env.production.bak
scripts/preflight.sh --production
if [[ -n "$(compose ps -q postgres 2>/dev/null)" ]]; then log "pre-deployment backup"; PULSE_TARGET=prod scripts/backup.sh; fi
compose pull --ignore-buildable 2>/dev/null || compose pull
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
