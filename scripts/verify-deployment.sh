#!/usr/bin/env bash
# Post-start verification: health, identical backend image across roles, non-root, read-only root fs,
# no unexpected published ports, API readiness and frontend reachability. Exit 1 on any failure.
source "$(dirname "$0")/lib.sh"
fail=0; ok(){ printf '  ok   %s\n' "$*"; }; bad(){ printf '  FAIL %s\n' "$*"; fail=1; }
log "Container health"
for c in $(compose ps -q); do
  name=$(docker inspect -f '{{.Name}}' "$c" | tr -d /); state=$(docker inspect -f '{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{end}}' "$c")
  [[ "$state" == "running healthy" || "$state" == "running " ]] && ok "$name ($state)" || bad "$name ($state)"
done
log "Backend roles share one image"
ids=$(for s in api scheduler worker incident notifier; do for c in $(compose ps -q "$s"); do docker inspect -f '{{.Image}}' "$c"; done; done | sort -u)
n=$(printf '%s\n' "$ids" | grep -c . || true)
[[ "$n" == 1 ]] && ok "all backend roles run ${ids:7:12}" || bad "backend roles run $n different images: $(echo $ids)"
log "Runtime hardening"
for s in api worker frontend postgres redis; do
  c=$(compose ps -q "$s" | head -1); [[ -z "$c" ]] && continue
  u=$(docker exec "$c" id -u 2>/dev/null || echo "?"); ro=$(docker inspect -f '{{.HostConfig.ReadonlyRootfs}}' "$c")
  nnp=$(docker inspect -f '{{json .HostConfig.SecurityOpt}}' "$c")
  [[ "$u" != 0 ]] && ok "$s runs as uid $u" || bad "$s runs as root"
  [[ "$ro" == true ]] && ok "$s read-only root filesystem" || bad "$s writable root filesystem"
  [[ "$nnp" == *no-new-privileges* ]] && ok "$s no-new-privileges" || bad "$s missing no-new-privileges"
done
log "Published ports"
docker ps --format '{{.Names}} {{.Ports}}' | grep -E '0\.0\.0\.0:|:::' | grep -vE ':(80|443)->' && bad "ports published on all interfaces (see above)" || ok "only loopback (dev) or 80/443 (prod) published"
log "Application"
if [[ "$PULSE_TARGET" == dev ]]; then
  curl -fsS --noproxy '*' http://127.0.0.1:8080/actuator/health/readiness >/dev/null && ok "API ready" || bad "API not ready"
  curl -fsS --noproxy '*' -o /dev/null http://127.0.0.1:3000/ && ok "frontend reachable" || bad "frontend unreachable"
  code=$(curl -s --noproxy '*' -o /dev/null -w '%{http_code}' http://127.0.0.1:3000/api/v1/organizations); [[ "$code" == 401 ]] && ok "API proxy enforces auth (401)" || bad "API proxy returned $code"
else
  d=$(env_get DOMAIN); code=$(curl -s -o /dev/null -w '%{http_code}' "https://$d/api/v1/organizations"); [[ "$code" == 401 ]] && ok "https://$d API (401 unauthenticated)" || bad "https://$d returned $code"
  code=$(curl -s -o /dev/null -w '%{http_code}' "https://$d/actuator/health"); [[ "$code" == 404 ]] && ok "actuator hidden" || bad "actuator exposed ($code)"
fi
(( fail == 0 )) && log "deployment verified" || die "deployment verification failed"
