#!/usr/bin/env bash
# Sets the Postgres role "pulse" password to POSTGRES_PASSWORD from the env file. Use it to rotate the
# DB password (edit the env file, run this, then restart backend roles) or to recover when an existing
# volume was initialised with a different password than the current env file. No data is touched.
#   scripts/rotate-db-password.sh            (dev, .env)
#   PULSE_TARGET=prod scripts/rotate-db-password.sh
source "$(dirname "$0")/lib.sh"
pw=$(env_get POSTGRES_PASSWORD); [[ ${#pw} -ge 16 ]] || die "POSTGRES_PASSWORD missing or shorter than 16 characters in $ENV_FILE"
compose up -d --wait postgres >/dev/null
# Over the container's local socket (trust auth inside the container); the password travels on stdin, not argv.
printf "ALTER ROLE pulse PASSWORD '%s';\n" "${pw//\'/\'\'}" | compose exec -T postgres psql -q -v ON_ERROR_STOP=1 -U pulse -d postgres >/dev/null
log "password for role pulse updated; restart backend roles: docker compose up -d --force-recreate api scheduler worker incident notifier"
