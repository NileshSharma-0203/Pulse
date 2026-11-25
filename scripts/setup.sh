#!/usr/bin/env bash
# One-command local setup: prerequisites -> secrets -> images -> infra -> migrations -> app -> health.
# Never overwrites .env or deletes volumes.
source "$(dirname "$0")/lib.sh"
for t in docker openssl; do need "$t"; done
docker info >/dev/null 2>&1 || die "Docker is not running"
docker compose version >/dev/null || die "Docker Compose v2 is required"
mem=$(docker info --format '{{.MemTotal}}'); (( mem < 3500000000 )) && warn "Docker has $((mem/1024/1024)) MiB; 4 GiB+ recommended (or run fewer workers)."
[[ -f .env ]] && log ".env exists - keeping it" || scripts/generate-secrets.sh
scripts/preflight.sh
log "Building images (one backend image shared by all roles)"
scripts/build-images.sh
log "Starting datastores"
compose up -d --wait postgres redis rabbitmq mailpit
log "Starting API (runs Flyway migrations)"
compose up -d --wait api
log "Starting remaining services"
compose up -d --wait
scripts/verify-deployment.sh
cat <<MSG

Pulse is running:
  App            http://localhost:3000   (register, then open the email in Mailpit)
  Mail (dev)     http://localhost:8025
  API docs       http://localhost:8080/api/docs
  RabbitMQ UI    http://localhost:15672  (user: $(env_get RABBITMQ_USERNAME), password in .env)
  Test target    monitor http://e2e-target:8080/health
Stop safely with: make stop   (keeps all data)
MSG
