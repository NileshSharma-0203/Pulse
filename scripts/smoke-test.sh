#!/usr/bin/env bash
# Post-deploy smoke test: health, landing page, OpenAPI spec, auth rejection, public status 404.
set -euo pipefail
BASE="${1:?base url}"
check() { local code; code=$(curl -s -o /dev/null -w '%{http_code}' "$2"); [[ "$code" == "$1" ]] || { echo "FAIL $2 → $code (want $1)"; exit 1; }; echo "ok  $2 → $code"; }
for i in {1..30}; do curl -fsS "$BASE/" >/dev/null && break; sleep 5; done
check 200 "$BASE/"
check 200 "$BASE/login"
check 200 "$BASE/api/v1/openapi.json"
check 401 "$BASE/api/v1/organizations"
check 404 "$BASE/api/v1/public/status/smoke-test-does-not-exist"
echo "Smoke test passed"
