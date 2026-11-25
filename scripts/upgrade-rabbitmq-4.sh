#!/usr/bin/env bash
# One-time upgrade of an EXISTING RabbitMQ 3.13 volume to 4.2 (verified on a copy of real 3.13 data:
# queues and persistent messages preserved). RabbitMQ 4 refuses to start unless every stable feature
# flag was enabled on 3.13 first. The node name is derived from the hostname, and the old compose
# file used a random container hostname, so the existing node name is detected and pinned in .env.
source "$(dirname "$0")/lib.sh"
vol=$(docker volume ls -q | grep -E "(^|_)rabbitdata$" | head -1); [[ -n "$vol" ]] || { log "no RabbitMQ volume - nothing to upgrade"; exit 0; }
node=$(docker run --rm -v "$vol":/d docker.io/library/busybox:1.37 sh -c 'ls /d/mnesia 2>/dev/null | grep -o "^rabbit@[^.-]*$" | head -1' | cut -d@ -f2)
[[ -n "$node" ]] || die "could not detect node name in volume $vol"
log "volume $vol holds node rabbit@$node"
scripts/backup.sh || warn "database backup failed (continuing: RabbitMQ is upgraded in place)"
compose stop rabbitmq 2>/dev/null || true
log "starting RabbitMQ 3.13 on the existing data to enable all feature flags"
docker run -d --name pulse-rmq-313 --hostname "$node" -v "$vol":/var/lib/rabbitmq rabbitmq:3.13-management-alpine >/dev/null
trap 'docker rm -f pulse-rmq-313 >/dev/null 2>&1 || true' EXIT
for i in $(seq 1 60); do docker exec pulse-rmq-313 rabbitmq-diagnostics -q ping >/dev/null 2>&1 && break; sleep 3; done
docker exec pulse-rmq-313 rabbitmqctl enable_feature_flag all
docker exec pulse-rmq-313 rabbitmqctl -q list_queues name messages
docker stop pulse-rmq-313 >/dev/null
grep -q '^RABBITMQ_HOSTNAME=' .env && sed -i.bak "s/^RABBITMQ_HOSTNAME=.*/RABBITMQ_HOSTNAME=$node/" .env || echo "RABBITMQ_HOSTNAME=$node" >> .env
rm -f .env.bak
compose up -d --wait rabbitmq
compose exec -T rabbitmq rabbitmqctl -q list_queues name messages
log "RabbitMQ upgraded to $(compose exec -T rabbitmq rabbitmqctl -q version)"
