#!/usr/bin/env bash
# Validates configuration before starting or deploying. --production checks .env.production.
source "$(dirname "$0")/lib.sh"
[[ "${1:-}" == --production ]] && { PULSE_TARGET=prod; source "$(dirname "$0")/lib.sh"; }
[[ -f "$ENV_FILE" ]] || die "$ENV_FILE not found (scripts/generate-secrets.sh${PULSE_TARGET/dev/}${PULSE_TARGET/prod/ --production})"
perm=$(stat -c %a "$ENV_FILE" 2>/dev/null || stat -f %Lp "$ENV_FILE"); [[ "$perm" == 600 || "$perm" == 400 ]] || warn "$ENV_FILE permissions are $perm (expected 600)"
fail=0
check() { local name=$1 rule=$2 val; val=$(env_get "$name"); if ! eval "$rule"; then printf '  %-24s %s\n' "$name" "invalid or missing" >&2; fail=1; fi; }
check JWT_SECRET '[[ ${#val} -ge 32 && "$val" != change-me* ]]'
check ENCRYPTION_KEY '[[ $(printf %s "$val" | base64 -d 2>/dev/null | wc -c | tr -d " ") == 32 ]]'
check POSTGRES_PASSWORD '[[ ${#val} -ge 16 ]]'
check REDIS_PASSWORD '[[ ${#val} -ge 16 ]]'
check RABBITMQ_PASSWORD '[[ ${#val} -ge 16 ]]'
if [[ "$PULSE_TARGET" == prod ]]; then
  check PUBLIC_BASE_URL '[[ "$val" == https://* ]]'
  check DOMAIN '[[ -n "$val" && "$val" != *example.com ]]'
  check ACME_EMAIL '[[ "$val" == *@* ]]'
  check SMTP_HOST '[[ -n "$val" ]]'
  check PULSE_VERSION '[[ -n "$val" && "$val" != local ]]'
  [[ -f infrastructure/deployment/redis/redis.conf ]] || { echo "  redis.conf missing (generate-secrets --production)" >&2; fail=1; }
  grep -qiE '^ALLOW_PRIVATE_TARGETS=true' "$ENV_FILE" && { echo "  ALLOW_PRIVATE_TARGETS=true is forbidden in production" >&2; fail=1; }
fi
# Data safety: existing Pulse data under a different project prefix would be ignored (new empty volumes).
if command -v docker >/dev/null && ! docker volume inspect "$(project)_pgdata" >/dev/null 2>&1; then
  other=$(docker volume ls -q 2>/dev/null | grep -E '_pgdata$' | grep -v "^$(project)_pgdata$" || true)
  [[ -n "$other" ]] && warn "no $(project)_pgdata volume, but found: $(echo $other). If that is your Pulse data, set COMPOSE_PROJECT_NAME=<prefix> in $ENV_FILE before starting."
fi
(( fail == 0 )) || die "configuration invalid ($ENV_FILE)"
compose config --quiet || die "compose configuration invalid"
log "preflight OK ($PULSE_TARGET)"
