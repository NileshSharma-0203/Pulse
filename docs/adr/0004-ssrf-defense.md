# ADR-0004: SSRF defence by connect-time address validation

**Status:** accepted

## Context
Users supply URLs that our servers fetch. Validating the hostname once and then letting the
HTTP client resolve it again leaves a DNS-rebinding window (first answer public, second answer
`169.254.169.254`).

## Decision
All outbound requests to user-controlled destinations go through `SafeHttpClient` (Apache
HttpClient 5) whose **DNS resolver is `SsrfGuard.resolve`**: every address that the client may
connect to is validated in the same call that produces it. Additional controls: scheme
allow-list, no credentials in URLs, HTTP port allow-list, blocked hostnames (`localhost`,
`*.internal`, metadata names), manual redirect following with per-hop validation (max 5),
response size cap (1 MiB), hard deadline watchdog, no proxies, no cookies, no connection reuse.
Blocked ranges include RFC1918, loopback, link-local, CGNAT, multicast, reserved, ULA, and IPv4
embedded in IPv6 (mapped, compatible, NAT64, 6to4) plus Teredo. Mutating methods require explicit
authorization confirmation.

## Consequences
* ✅ No time-of-check/time-of-use gap.
* ✅ The same client protects webhook notifications.
* ⚠️ Monitoring private networks needs separate, explicitly authorized agents (future work).
* ⚠️ `ALLOW_PRIVATE_TARGETS` exists for dev/tests and is rejected at startup in staging/production.
