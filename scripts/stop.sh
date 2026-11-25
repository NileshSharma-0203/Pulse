#!/usr/bin/env bash
# Stops containers. NEVER removes volumes (no `down -v`): your data is kept.
source "$(dirname "$0")/lib.sh"
compose stop
log "stopped (data volumes preserved). Start again with: make dev"
