#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
mkdir -p backups
out="backups/pulse-$(date -u +%Y%m%dT%H%M%SZ).dump"
tmp=$(mktemp "backups/.pulse-XXXXXX")
trap 'rm -f "$tmp"' EXIT
docker compose exec -T postgres pg_dump -U pulse -d pulse -Fc > "$tmp"
test -s "$tmp"
docker compose exec -T postgres pg_restore -l < "$tmp" > /dev/null
mv "$tmp" "$out"
printf 'Backup created: %s\n' "$out"
