# ADR-0001: One image, role-based services

**Status:** accepted

## Context
The brief describes separate API, scheduler, worker, incident and notification services. Five
Spring Boot applications sharing entities, migrations and security code would multiply build,
versioning and deployment work for a small team, with schema drift between services as the main risk.

## Decision
Build one backend artifact. `PULSE_ROLES` enables components via a custom `@Roles` condition.
Each role is deployed as its **own ECS service** with its own scaling policy, so the runtime
topology matches the target architecture while the codebase stays one module. Only the `api` role
runs Flyway.

## Consequences
* ✅ One version for all services, atomic schema/code changes, simple local dev (all roles in one JVM).
* ✅ Independent scaling and failure isolation at runtime.
* ⚠️ Images contain code for roles they don't run (a modest size cost).
* ⚠️ Extracting a role into its own repo later means splitting packages (they already have no cross-role calls besides shared domain code).
