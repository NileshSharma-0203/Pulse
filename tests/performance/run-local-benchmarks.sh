#!/usr/bin/env bash
# Local capacity benchmark of the check pipeline (scheduler -> outbox -> RabbitMQ -> workers ->
# results -> incident processor) with 1, 3 and 5 worker replicas, plus API read latency measured
# with k6 while the pipeline drains.
#
#   tests/performance/run-local-benchmarks.sh            # workers 1 3 5, 3000 checks per round
#   CHECKS=1000 tests/performance/run-local-benchmarks.sh 1 3
#
# Requirements: the dev stack (make dev), k6, python3, ALLOW_PRIVATE_TARGETS=true (dev default).
# Note: workers cap checks per destination hostname (DESTINATION_CHECKS_PER_MINUTE, default 120) and
# skip - not defer - throttled executions. compose.bench.yml raises the cap for the benchmark only.
# Memory: each worker is limited to 576 MiB. 5 workers + the rest of the stack need ~5.5 GiB of
# Docker memory; on an 8 GB Mac with ~3.8 GiB for Docker run "1 3" only.
#
# What it does per round: marks CHECKS benchmark monitors due *now* (interval 1 h, so each is checked
# exactly once), then measures how long the pipeline takes to record every result, plus the
# enqueue->completed latency distribution (execution created_at -> completed_at). Benchmark monitors live in a dedicated organization
# created by this script and are deleted at the end (only that organization's rows).
source "$(dirname "$0")/../../scripts/lib.sh"
need docker; need python3
K6=${K6:-$(command -v k6 || true)}; [[ -n "$K6" ]] || die "k6 not found (brew install k6)"
WORKERS=("${@:-1 3 5}"); [[ $# -eq 0 ]] && WORKERS=(1 3 5)
CHECKS=${CHECKS:-3000}
API=http://localhost:8080/api/v1; MAIL=http://localhost:8025
OUT="tests/performance/results/$(date -u +%Y%m%dT%H%M%SZ)"; mkdir -p "$OUT"
BENCH=(-f docker-compose.yml -f tests/performance/compose.bench.yml)
psqlq() { compose exec -T postgres psql -U pulse -d pulse -v ON_ERROR_STOP=1 -At "$@"; }
j() { python3 -c "import json,sys; print(json.load(sys.stdin)$1)"; }

[[ "$(env_get ALLOW_PRIVATE_TARGETS)" == true ]] || die "benchmark targets the local test container: needs ALLOW_PRIVATE_TARGETS=true (dev only)"
log "starting stack with benchmark target aliases"
docker compose "${BENCH[@]}" up -d --wait >/dev/null

log "creating benchmark owner and organization"
email="bench-$(date +%s)@example.com"; pw="bench-$(openssl rand -hex 8)"; xff="10.250.$((RANDOM%250)).$((RANDOM%250))"
curl -sf -X POST "$API/auth/register" -H 'Content-Type: application/json' -H "X-Forwarded-For: $xff" \
  -d "{\"email\":\"$email\",\"password\":\"$pw\",\"fullName\":\"Benchmark\"}" >/dev/null
for _ in $(seq 30); do id=$(curl -s "$MAIL/api/v1/search?query=to:$email" | j "['messages'][0]['ID']" 2>/dev/null) && break; sleep 1; done
tok=$(curl -s "$MAIL/api/v1/message/$id" | j "['Text']" | grep -oE 'token=[A-Za-z0-9_-]+' | head -1 | cut -d= -f2)
curl -sf -X POST "$API/auth/verify-email" -H 'Content-Type: application/json' -d "{\"token\":\"$tok\"}" >/dev/null
TOKEN=$(curl -sf -X POST "$API/auth/login" -H 'Content-Type: application/json' -H "X-Forwarded-For: $xff" -d "{\"email\":\"$email\",\"password\":\"$pw\"}" | j "['accessToken']")
AUTH=(-H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json')
relogin() { TOKEN=$(curl -sf -X POST "$API/auth/login" -H 'Content-Type: application/json' -H "X-Forwarded-For: $xff" -d "{\"email\":\"$email\",\"password\":\"$pw\"}" | j "['accessToken']"); AUTH=(-H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json'); }
ORG=$(curl -sf -X POST "$API/organizations" "${AUTH[@]}" -d '{"name":"Benchmark"}' | j "['id']")
MON=$(curl -sf -X POST "$API/organizations/$ORG/monitors" "${AUTH[@]}" \
  -d '{"name":"bench template","targetUrl":"http://target-01:8080/health","monitorType":"HTTP","intervalSeconds":3600}' | j "['id']")
log "cloning the template into $CHECKS monitors across 16 target hostnames (direct SQL, benchmark org only)"
psqlq -c "INSERT INTO monitors (organization_id, name, target_url, target_host, monitor_type, http_method, interval_seconds,
            timeout_ms, created_by, next_check_at, is_active)
          SELECT m.organization_id, 'bench ' || g, 'http://target-' || lpad(((g % 16) + 1)::text, 2, '0') || ':8080/health',
                 'target-' || lpad(((g % 16) + 1)::text, 2, '0'), 'HTTP', 'GET', 3600, 5000, m.created_by, now() + interval '1 day', true
          FROM monitors m, generate_series(2, $CHECKS) g WHERE m.id = '$MON'" >/dev/null
psqlq -c "UPDATE monitors SET next_check_at = now() + interval '1 day' WHERE organization_id = '$ORG'" >/dev/null

summary="$OUT/summary.md"
{ echo "# Pulse local benchmark $(date -u +%FT%TZ)"; echo; echo "Host: $(uname -sm), $(nproc 2>/dev/null || sysctl -n hw.ncpu) CPUs; Docker memory: $(docker info --format '{{.MemTotal}}' | awk '{printf "%.1f GiB", $1/1073741824}')"
  echo "Image: pulse-server:$(env_get PULSE_VERSION); checks per round: $CHECKS; worker concurrency: 32 per replica; per-host concurrency: 4 per replica"; echo
  echo "| workers | drain time (s) | checks/s | enqueue→done p50 (s) | p95 (s) | max (s) | failed checks | API p50 (ms) | API p95 (ms) | API p99 (ms) | API errors |"
  echo "|---|---|---|---|---|---|---|---|---|---|---|"; } > "$summary"

for n in "${WORKERS[@]}"; do
  log "round: $n worker(s)"; relogin
  docker compose "${BENCH[@]}" up -d --wait --scale worker="$n" >/dev/null
  sleep 5
  t0=$(psqlq -c "SELECT to_char(now() AT TIME ZONE 'utc', 'YYYY-MM-DD\"T\"HH24:MI:SS.US')")
  psqlq -c "UPDATE monitors SET next_check_at = now() WHERE organization_id = '$ORG'" >/dev/null
  "$K6" run --quiet --summary-export "$OUT/k6-$n.json" -e TOKEN="$TOKEN" -e ORG="$ORG" -e MONITOR="$MON" \
    tests/performance/api-latency.js > "$OUT/k6-$n.txt" 2>&1 &
  k6pid=$!
  start=$(date +%s); done_n=0
  while (( done_n < CHECKS )); do
    sleep 2
    done_n=$(psqlq -c "SELECT count(*) FROM health_checks WHERE organization_id = '$ORG' AND checked_at >= '$t0'::timestamp AT TIME ZONE 'utc'")
    (( $(date +%s) - start > ${ROUND_TIMEOUT:-420} )) && { warn "round timed out at $done_n/$CHECKS"; break; }
  done
  drain=$(( $(date +%s) - start ))
  wait "$k6pid" || warn "k6 thresholds not met in round $n (see $OUT/k6-$n.txt)"
  read -r p50 p95 pmax failed <<<"$(psqlq -F ' ' -c "
    SELECT round(percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM e.completed_at - e.created_at))::numeric, 2),
           round(percentile_cont(0.95) WITHIN GROUP (ORDER BY extract(epoch FROM e.completed_at - e.created_at))::numeric, 2),
           round(max(extract(epoch FROM e.completed_at - e.created_at))::numeric, 2),
           (SELECT count(*) FROM health_checks h WHERE h.organization_id = '$ORG' AND h.checked_at >= '$t0'::timestamp AT TIME ZONE 'utc' AND NOT h.is_successful)
    FROM monitor_executions e JOIN monitors m ON m.id = e.monitor_id
    WHERE m.organization_id = '$ORG' AND e.created_at >= '$t0'::timestamp AT TIME ZONE 'utc' AND e.completed_at IS NOT NULL")"
  read -r a50 a95 a99 aerr <<<"$(python3 - "$OUT/k6-$n.json" <<'PY'
import json, sys
m = json.load(open(sys.argv[1]))["metrics"]
d = m["http_req_duration"]; f = m["http_req_failed"]
print(f'{d["med"]:.1f} {d["p(95)"]:.1f} {d["p(99)"]:.1f} {f.get("value", f.get("rate", 0))*100:.2f}%')
PY
)"
  rate=$(python3 -c "print(f'{$done_n/max($drain,1):.1f}')")
  echo "| $n | $drain | $rate | $p50 | $p95 | $pmax | $failed | $a50 | $a95 | $a99 | $aerr |" >> "$summary"
  log "workers=$n: $done_n checks in ${drain}s ($rate/s), p95 enqueue->done ${p95}s, API p95 ${a95}ms"
  psqlq -c "UPDATE monitors SET next_check_at = now() + interval '1 day' WHERE organization_id = '$ORG'" >/dev/null
done

relogin; log "cleaning up the benchmark organization"
curl -sf -X DELETE "$API/organizations/$ORG" "${AUTH[@]}" >/dev/null || warn "could not delete benchmark org $ORG"
docker compose up -d --wait --scale worker=1 >/dev/null
{ echo; echo "Raw k6 output and JSON summaries are in this folder. Drain time is measured by polling every 2 s (±2 s)."; } >> "$summary"
cat "$summary"
