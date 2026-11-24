# Cross-cutting tests

| Suite | Where | How to run |
|---|---|---|
| Backend unit (JUnit 5, Mockito-free pure logic, WireMock) | `backend/src/test` | `cd backend && mvn test` |
| Backend integration (Testcontainers: PostgreSQL, RabbitMQ, Redis) | `backend/src/test/.../it` | `cd backend && mvn verify` |
| Frontend unit (Vitest + Testing Library) | `frontend/tests` | `cd frontend && npm test` |
| End-to-end (Playwright, full stack) | `frontend/e2e` | `docker compose up -d && cd frontend && npx playwright test` |
| Load (k6) | `tests/load` | see `tests/load/README.md` |
| Security probes | `tests/security` | `tests/security/ssrf-probe.sh <base> <token> <org>` |
