#!/usr/bin/env bash
# Local validation only. Never deploys, pushes, or deletes existing application data.
set -euo pipefail
cd "$(dirname "$0")/.."
missing=0
for tool in docker mvn node npm terraform; do
  if ! command -v "$tool" >/dev/null; then echo "Missing prerequisite: $tool" >&2; missing=1; fi
done
[[ "$missing" == 0 ]] || exit 2
docker compose version
docker info >/dev/null
if [[ ! -f .env ]]; then
  echo 'Create .env from .env.example and set unique JWT_SECRET and ENCRYPTION_KEY first.' >&2
  exit 2
fi
umask 077
mkdir -p verification
exec > >(tee "verification/release-$(date -u +%Y%m%dT%H%M%SZ).log") 2>&1
(cd backend && mvn -B verify)
(cd frontend && npm ci && npm run lint && npm run typecheck && npm test && npm run build)
docker compose config --quiet
docker compose up -d --build --wait --scale worker=3
(cd frontend && npx playwright install chromium && npm run e2e)
for directory in infrastructure/terraform/bootstrap infrastructure/terraform/environments/staging infrastructure/terraform/environments/production; do
  (cd "$directory" && terraform init -backend=false -input=false && terraform validate)
done
scripts/backup-local.sh
backup=$(find backups -name 'pulse-*.dump' -type f | sort | tail -1)
scripts/verify-restore-local.sh "$backup"
printf '\nCore local checks passed. Security scans, coverage review, fault injection, benchmarks and AWS network verification remain separate release gates.\n'
