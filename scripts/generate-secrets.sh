#!/usr/bin/env bash
# Creates an env file with fresh, cryptographically random secrets (never overwrites one).
#   scripts/generate-secrets.sh                 -> .env             (development)
#   scripts/generate-secrets.sh --production    -> .env.production  (production template filled with secrets)
# Randomness: openssl rand (CSPRNG). Formats:
#   JWT_SECRET          base64, 48 bytes (>= 32 bytes required, HS256)
#   ENCRYPTION_KEY      base64, exactly 32 bytes (AES-256-GCM)  <-- NEVER regenerate for existing data
#   *_PASSWORD          hex, 24 bytes
set -euo pipefail
cd "$(dirname "$0")/.."
command -v openssl >/dev/null || { echo "openssl is required" >&2; exit 1; }

MODE=development; OUT=.env; TEMPLATE=.env.example
if [[ "${1:-}" == "--production" ]]; then MODE=production; OUT=.env.production; TEMPLATE=.env.production.example; fi
if [[ -e "$OUT" ]]; then
  echo "$OUT already exists - refusing to overwrite (existing ENCRYPTION_KEY protects stored secrets)." >&2
  echo "Edit it by hand or move it aside first." >&2
  exit 1
fi

b64() { openssl rand -base64 "$1" | tr -d '\n'; }
hex() { openssl rand -hex "$1"; }

umask 077
sed -e "s|^JWT_SECRET=.*|JWT_SECRET=$(b64 48)|" \
    -e "s|^ENCRYPTION_KEY=.*|ENCRYPTION_KEY=$(b64 32)|" \
    -e "s|^POSTGRES_PASSWORD=.*|POSTGRES_PASSWORD=$(hex 24)|" \
    -e "s|^REDIS_PASSWORD=.*|REDIS_PASSWORD=$(hex 24)|" \
    -e "s|^RABBITMQ_PASSWORD=.*|RABBITMQ_PASSWORD=$(hex 24)|" \
    -e "s|^GRAFANA_ADMIN_PASSWORD=.*|GRAFANA_ADMIN_PASSWORD=$(hex 16)|" \
    "$TEMPLATE" > "$OUT"
chmod 600 "$OUT"
if [[ $MODE == production ]]; then
  conf=infrastructure/deployment/redis/redis.conf
  if [[ -e $conf ]]; then echo "$conf exists - left unchanged" >&2; else
    sed "s|^requirepass .*|requirepass $(grep '^REDIS_PASSWORD=' "$OUT" | cut -d= -f2-)|" "$conf.example" > "$conf"
    chmod 0444 "$conf"   # readable by the redis container user; keep the host directory private
  fi
fi
echo "Wrote $OUT ($MODE) with fresh secrets, permissions 600."
[[ $MODE == production ]] && echo "Now fill in PUBLIC_BASE_URL, DOMAIN, SMTP_* and PLATFORM_ADMIN_EMAILS, then run scripts/preflight.sh --production."
exit 0
