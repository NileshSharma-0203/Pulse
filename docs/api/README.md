# REST API

* Base URL: `/api/v1` · OpenAPI JSON: `/api/v1/openapi.json` · Swagger UI: `/api/docs`
* Auth: `Authorization: Bearer <access token>` (users) or `Authorization: Bearer pulse_<prefix>_<secret>` (API keys, Pro/Team).
* Every response carries `X-Request-Id`. Errors use one envelope:

```json
{ "code": "validation_failed", "message": "Request validation failed", "requestId": "…", "timestamp": "…", "fieldErrors": { "name": "must not be blank" } }
```

| Status | `code` | Meaning |
|---|---|---|
| 400 | `bad_request`, `validation_failed` | invalid input |
| 401 | `unauthorized`, `invalid_credentials` | missing/invalid credentials |
| 402 | `plan_limit` | plan limit reached |
| 403 | `forbidden`, `email_not_verified` | insufficient role or API-key scope |
| 404 | `not_found` | not found **or not a member** (no tenant enumeration) |
| 409 | `conflict` | uniqueness / state conflict |
| 429 | `rate_limited` | rate limit (per user / key: 600/min by default) |

## API key scopes

`org:read`, `monitors:read`, `monitors:write`, `incidents:read`, `incidents:write`,
`analytics:read`, `status-pages:read`, `status-pages:write`, `maintenance:write`.
Member management, integrations, API keys and audit logs are never available to API keys.

## Examples

```bash
# Create a monitor from CI
curl -X POST https://pulse.example.com/api/v1/organizations/$ORG/monitors \
  -H "Authorization: Bearer $PULSE_KEY" -H 'Content-Type: application/json' \
  -d '{"name":"Checkout API","monitorType":"JSON","targetUrl":"https://api.example.com/health",
       "intervalSeconds":60,"responseAssertions":[{"type":"JSON_PATH_EQUALS","path":"$.status","value":"ok"}]}'

# Heartbeat from a cron job (no auth; the token in the URL is the credential)
curl -fsS -X POST https://pulse.example.com/api/v1/heartbeat/<token>

# Uptime for the last 30 days
curl -H "Authorization: Bearer $PULSE_KEY" "https://pulse.example.com/api/v1/organizations/$ORG/analytics/uptime?range=30d"
```

## Webhook payloads

`POST` with JSON body:

```json
{ "event": "MONITOR_DOWN", "title": "Checkout API is down", "message": "Failed 2 consecutive checks…",
  "severity": "CRITICAL", "incidentId": "…", "monitorId": "…", "monitorName": "Checkout API",
  "target": "https://api.example.com/health", "url": "https://pulse.example.com/app/incidents/…",
  "occurredAt": "2026-01-01T12:00:00Z" }
```

If a signing secret is set: `X-Pulse-Timestamp: <unix seconds>` and
`X-Pulse-Signature: sha256=<hex HMAC-SHA256(secret, timestamp + "." + body)>`. Reject
timestamps older than 5 minutes to prevent replay.

Events: `MONITOR_DOWN`, `MONITOR_RECOVERED`, `LATENCY_HIGH`, `LATENCY_RECOVERED`, `SSL_EXPIRING`,
`INCIDENT_CREATED`, `INCIDENT_ACKNOWLEDGED`, `INCIDENT_RESOLVED`, `TEST`.
