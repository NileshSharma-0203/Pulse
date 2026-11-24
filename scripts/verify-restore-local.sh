#!/usr/bin/env bash
# Restore into a disposable database, never the running application database.
set -euo pipefail
cd "$(dirname "$0")/.."
file=${1:?Usage: scripts/verify-restore-local.sh backups/file.dump}
test -s "$file"
name="pulse_restore_$(date +%s)_$$"
docker compose exec -T postgres createdb -U pulse "$name"
trap 'docker compose exec -T postgres dropdb -U pulse --if-exists "$name"' EXIT
docker compose exec -T postgres pg_restore -U pulse -d "$name" --exit-on-error --no-owner --no-privileges < "$file"
docker compose exec -T postgres psql -U pulse -d "$name" -v ON_ERROR_STOP=1 -c 'SELECT count(*) AS migration_records FROM flyway_schema_history;'
printf 'Disposable restore succeeded; application-level integrity still requires verification.\n'
