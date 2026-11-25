#!/usr/bin/env bash
# Restore a backup.
#   scripts/restore.sh --verify backups/pulse-X.dump|latest   restore into a disposable DB, run integrity checks, drop it
#   scripts/restore.sh --live   backups/pulse-X.dump   REPLACE the live database (asks for confirmation,
#                                                      takes a safety backup first, stops app services)
source "$(dirname "$0")/lib.sh"
mode=${1:?usage: restore.sh --verify|--live FILE|latest}; file=${2:?backup file or "latest"}
if [[ "$file" == latest ]]; then file=$(ls -1t backups/pulse-*.dump 2>/dev/null | head -1); [[ -n "$file" ]] || die "no backups in backups/"; log "latest backup: $file"; fi
test -s "$file" || die "no such backup: $file"
if [[ -f "$file.sha256" ]]; then ( cd "$(dirname "$file")" && sha256 -c "$(basename "$file").sha256" >/dev/null ) || die "checksum mismatch"; log "checksum OK"; else warn "no checksum file"; fi
integrity() { # $1 = database
  compose exec -T postgres psql -U pulse -d "$1" -v ON_ERROR_STOP=1 -At <<'SQL'
SELECT 'flyway_version=' || max(version::int) FROM flyway_schema_history WHERE success;
SELECT 'failed_migrations=' || count(*) FROM flyway_schema_history WHERE NOT success;
SELECT 'users=' || count(*) FROM users;
SELECT 'organizations=' || count(*) FROM organizations;
SELECT 'monitors=' || count(*) FROM monitors;
SELECT 'health_checks=' || count(*) FROM health_checks;
SELECT 'incidents=' || count(*) FROM incidents;
SELECT 'orphan_monitors=' || count(*) FROM monitors m LEFT JOIN organizations o ON o.id = m.organization_id WHERE o.id IS NULL;
SELECT 'orphan_members=' || count(*) FROM organization_members x LEFT JOIN users u ON u.id = x.user_id WHERE u.id IS NULL;
SQL
}
case "$mode" in
  --verify)
    db="pulse_restore_$(date +%s)_$$"
    compose exec -T postgres createdb -U pulse "$db"
    trap 'compose exec -T postgres dropdb -U pulse --if-exists "$db" >/dev/null' EXIT
    compose exec -T postgres pg_restore -U pulse -d "$db" --exit-on-error --no-owner --no-privileges < "$file"
    out=$(integrity "$db"); echo "$out" | sed 's/^/  /'
    grep -q 'failed_migrations=0' <<<"$out" && grep -q 'orphan_monitors=0' <<<"$out" && grep -q 'orphan_members=0' <<<"$out" || die "integrity checks failed"
    log "restore verified in disposable database $db (dropped afterwards)";;
  --live)
    read -r -p "This REPLACES the live '$PULSE_TARGET' database with $file. Type RESTORE to continue: " ans
    [[ "$ans" == RESTORE ]] || die "aborted"
    exists=$(compose exec -T postgres psql -U pulse -d postgres -Atc "SELECT 1 FROM pg_database WHERE datname='pulse_previous'")
    [[ -z "$exists" ]] || die "database 'pulse_previous' (kept by an earlier restore) still exists. Check it, then drop it yourself: docker compose exec postgres dropdb -U pulse pulse_previous"
    log "safety backup of the current database"; scripts/backup.sh
    log "stopping application services (datastores stay up)"
    compose stop api scheduler worker incident notifier frontend
    compose exec -T postgres psql -U pulse -d postgres -v ON_ERROR_STOP=1 -c "ALTER DATABASE pulse RENAME TO pulse_previous" -c "CREATE DATABASE pulse OWNER pulse"
    if ! compose exec -T postgres pg_restore -U pulse -d pulse --exit-on-error --no-owner --no-privileges < "$file"; then
      warn "restore failed - putting the previous database back"
      compose exec -T postgres psql -U pulse -d postgres -c "DROP DATABASE pulse" -c "ALTER DATABASE pulse_previous RENAME TO pulse"
      compose start api scheduler worker incident notifier frontend; die "live restore failed; previous database reinstated"
    fi
    integrity pulse | sed 's/^/  /'
    compose up -d --wait api scheduler worker incident notifier frontend
    log "live restore complete. The pre-restore database is kept as 'pulse_previous' until you drop it.";;
  *) die "usage: restore.sh --verify|--live FILE";;
esac
