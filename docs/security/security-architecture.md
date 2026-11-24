# Security architecture

## Threat model (summary)

| Threat | Controls |
|---|---|
| SSRF via monitor/webhook URLs | Connect-time IP validation, blocked ranges & hostnames, port allow-list, per-hop redirect checks, size/time caps — [ADR-0004](../adr/0004-ssrf-defense.md) · probe: `tests/security/ssrf-probe.sh` |
| Cross-tenant access | `OrgAccess.require()` on every org route; all queries filtered by `organization_id`; non-members get 404; integration tests cover reads and writes |
| Privilege escalation | Role hierarchy; can't grant/modify roles above your own; owner immutable; API keys never manage members/keys/integrations |
| Credential theft | BCrypt-12; in-memory access tokens; hashed rotating refresh tokens with reuse detection; hashed API keys shown once; session revocation on password change |
| Brute force / enumeration | Redis rate limits per IP and per email; constant-time login path (dummy hash); register / forgot-password responses don't reveal account existence; non-members get 404 |
| CSRF | Bearer tokens for API calls; cookie endpoints require a custom header plus SameSite=Lax; restricted CORS; the same-origin proxy only strips `Origin` for genuinely same-origin requests |
| Secrets at rest | AES-256-GCM for monitor headers and channel configs; RDS/S3/ElastiCache/MQ encryption; Secrets Manager |
| Secrets in logs | Headers never logged; error messages sanitized (`token=`/`key=` redaction); audit metadata redaction |
| XSS | React escaping; no `dangerouslySetInnerHTML` except the static theme script; status-page branding validated (https logo, `#RRGGBB` color) |
| CSV injection | Export cells are quoted and formula-leading characters neutralized |
| Abuse of monitoring | Plan limits on monitor count & interval; per-host concurrency; mutating methods need explicit authorization; Terms prohibit unauthorized targets |
| IP spoofing for rate limits | Tomcat `RemoteIpValve` trusts `X-Forwarded-For` only from internal proxies |
| Unsafe deploy config | Startup fails in staging/production without secrets, with private targets enabled, or with insecure cookies |

## HTTP security headers
API: HSTS, `X-Frame-Options: DENY`, `X-Content-Type-Options`, `Referrer-Policy`. Frontend:
`nosniff`, `DENY` framing, referrer and permissions policies.

## Infrastructure
Private subnets for tasks and data; security groups allow only ALB→tasks and tasks→data;
TLS 1.2+/1.3 ALB policy; `/actuator/*` blocked at the ALB; IAM least privilege (execution role
reads only the app and DB secrets; task role only the assets bucket); GitHub OIDC (no static AWS
keys); ECR immutable tags with scan-on-push; Trivy for dependencies and images in CI.

### Recommended next step: network egress isolation for workers
Run worker tasks in a dedicated subnet whose NACL denies traffic to the VPC CIDR except the
data-store subnets on 5432/6379/5671, so even an application-level bypass cannot reach internal
services. Not yet in Terraform.

## Reporting vulnerabilities
See [SECURITY.md](../../SECURITY.md).
