# ADR-0006: Access tokens in memory, rotating refresh tokens in HttpOnly cookies

**Status:** accepted

## Decision
* Access token: 15-minute HS256 JWT returned in the response body and kept only in JavaScript memory.
* Refresh token: 256-bit opaque token, stored hashed (SHA-256), sent as an `HttpOnly; SameSite=Lax`
  cookie scoped to `/api/v1/auth`, rotated on every use. Reuse of a rotated token (outside a 10 s
  grace window for parallel tabs) revokes the whole token family.
* Cookie endpoints (`/refresh`, `/logout`) require the `X-Pulse-Client` header, which cross-site
  forms can't send without a CORS preflight; CORS is restricted to configured origins.
* The browser reaches the API through the same origin (Next.js proxy route or ALB path routing),
  so the cookie is first-party.
* API keys: `pulse_<prefix>_<secret>`, SHA-256 hashed (high-entropy secrets don't need a slow
  KDF), scoped, expirable, rotatable, one organization per key.

## Consequences
* ✅ XSS can't steal a long-lived credential; stolen refresh tokens are detectable.
* ⚠️ A page reload costs one refresh round trip.
