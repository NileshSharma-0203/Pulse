# Contributing

1. Fork and create a branch from `main`.
2. Run the stack: `docker compose up -d postgres redis rabbitmq mailpit`, then the backend and frontend (see README).
3. Keep changes tested:
   * backend: `mvn verify` (unit + Testcontainers integration)
   * frontend: `npm run lint && npm run typecheck && npm test`
4. Database changes are new Flyway migrations (`V<n>__description.sql`); never edit an applied
   one. Keep them backward compatible with the previous release (expand/contract).
5. Anything that makes outbound requests to user-controlled destinations **must** use
   `SafeHttpClient` / `SsrfGuard`.
6. Every org-scoped endpoint must call `OrgAccess.require(orgId, Permission.X)` before touching
   data and filter queries by `organization_id`.
7. Open a PR; CI must pass.
