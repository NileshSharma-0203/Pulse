#!/usr/bin/env bash
# PostgreSQL logical backup (custom format) + RabbitMQ definitions, with SHA-256 and retention.
#   scripts/backup.sh                  dev stack
#   PULSE_TARGET=prod scripts/backup.sh
# RETENTION_DAYS (default 14) prunes old backups in ./backups. Copy backups off-host (S3, etc.)!
source "$(dirname "$0")/lib.sh"
umask 077; mkdir -p backups
ts=$(date -u +%Y%m%dT%H%M%SZ); out="backups/pulse-$ts.dump"; tmp=$(mktemp backups/.pulse-XXXXXX)
trap 'rm -f "$tmp"' EXIT
log "pg_dump -> $out"
compose exec -T postgres pg_dump -U pulse -d pulse -Fc --no-owner > "$tmp"
test -s "$tmp" || die "empty dump"
compose exec -T postgres pg_restore -l < "$tmp" > /dev/null || die "dump is not readable by pg_restore"
mv "$tmp" "$out"; trap - EXIT
( cd backups && sha256sum "$(basename "$out")" > "$(basename "$out").sha256" )
if compose ps -q rabbitmq >/dev/null 2>&1 && [[ -n "$(compose ps -q rabbitmq)" ]]; then
  compose exec -T rabbitmq rabbitmqctl -q export_definitions - > "backups/rabbitmq-definitions-$ts.json" 2>/dev/null \
    && log "RabbitMQ definitions -> backups/rabbitmq-definitions-$ts.json" || warn "RabbitMQ definitions export failed"
fi
find backups -name 'pulse-*.dump*' -mtime +"${RETENTION_DAYS:-14}" -print -delete | sed 's/^/pruned /' || true
find backups -name 'rabbitmq-definitions-*.json' -mtime +"${RETENTION_DAYS:-14}" -delete || true
log "backup complete: $out ($(du -h "$out" | cut -f1)), checksum $(cut -c1-16 "$out.sha256")…"
