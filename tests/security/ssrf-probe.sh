#!/usr/bin/env bash
# Verifies the API refuses to create monitors for internal destinations (run against staging,
# where ALLOW_PRIVATE_TARGETS must be false). Usage: ssrf-probe.sh <base-url> <token> <org-id>
set -euo pipefail
BASE=$1; TOKEN=$2; ORG=$3; fail=0
for url in http://127.0.0.1/ http://localhost/ http://169.254.169.254/latest/meta-data/ http://[::1]/ \
           http://10.0.0.1/ http://192.168.1.1/ http://metadata.google.internal/ http://2130706433/ \
           http://127.1/ http://[::ffff:127.0.0.1]/ file:///etc/passwd gopher://x/ http://example.com:22/; do
  code=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$BASE/api/v1/organizations/$ORG/monitors" \
    -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
    -d "{\"name\":\"ssrf\",\"targetUrl\":\"$url\",\"intervalSeconds\":300}")
  if [[ "$code" == "400" ]]; then echo "blocked  $url"; else echo "ALLOWED  $url ($code)"; fail=1; fi
done
exit $fail
