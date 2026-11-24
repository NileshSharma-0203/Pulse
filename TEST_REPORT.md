# Pulse RC2 — Test report

## Actual results, 2026-11-24

| Check | Outcome |
|---|---|
| Java 21 parsing | 102 files, zero syntax errors |
| TypeScript/TSX parsing | 61 files, zero syntax errors |
| Isolated JDK assertions | 33 passed; only SSRF address/URL logic, histogram and state machine; minimal annotation stubs |
| JSON/YAML/XML and shell syntax | Passed |
| Node config syntax | Passed |
| Full release script | Exit 2: Docker, Maven and Terraform missing |
| npm/Maven registry connectivity | DNS lookup returned no addresses |
| Maven compile/JUnit/Testcontainers | Not run |
| Next build/typecheck/lint/Vitest | Not run |
| Playwright | Not run |
| Terraform format/validate | Not run |
| Trivy/dependency CVE scans | Not run |
| Backup/restore | Not run |
| k6 load/worker scaling | Not run |
| Production deployment | Not attempted |

Previous reports of 119 passing tests and 55% line/37% branch coverage apply to the supplied earlier implementation. No new full-suite count or coverage is available.

## Reproduce

`./scripts/verify-source-java.sh` (Java 21 only) performs parser and isolated smoke checks. This does not replace Maven.

On a development machine with Docker, Maven, Java 21, Node/npm and Terraform, configure a local `.env` (preserve existing encryption key if using existing data). Run `./scripts/verify-release.sh` in the project root. Use an isolated local test deployment, not a live production installation. Review generated local verification logs, JaCoCo reports and Playwright output. Do not share secrets, live customer data or database dumps.

See RELEASE_READINESS.md for security scans, fault injection, benchmarks, network verification and release gating still required.
