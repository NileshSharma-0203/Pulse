#!/usr/bin/env bash
# Roll the application containers back to the previous version (or a given one). Volumes are never
# touched. Database migrations are forward-only: Pulse migrations are additive (expand/contract) so
# the previous version runs against the newer schema. If a data rollback is truly needed, use
# scripts/restore.sh --live with the pre-deployment backup.
PULSE_TARGET=prod source "$(dirname "$0")/lib.sh"
target=${1:-$(cat .deploy/previous-version 2>/dev/null || true)}
[[ -n "$target" ]] || die "no previous version recorded; pass one explicitly"
log "rolling back to $target"
sed -i.bak "s/^PULSE_VERSION=.*/PULSE_VERSION=$target/" .env.production && rm -f .env.production.bak
compose up -d --wait api scheduler incident notifier worker frontend
PULSE_TARGET=prod scripts/verify-deployment.sh && echo "$target" > .deploy/current-version && log "rolled back to $target"
