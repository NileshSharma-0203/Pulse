#!/usr/bin/env python3
"""Summarise backend/target/site/jacoco/jacoco.csv: overall, per package, and the critical modules."""
import csv, sys, os
path = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "..", "backend", "target", "site", "jacoco", "jacoco.csv")
rows = list(csv.DictReader(open(path)))
CRITICAL = ["SsrfGuard", "SafeHttpClient", "HttpChecker", "OrgAccess", "ApiKeyService", "TokenAuthenticationFilter", "SessionGuard", "Totp",
            "MfaService", "JwtService", "Crypto", "RequestGuardFilter", "MonitorStateMachine", "ResultProcessor", "HealthCheckWorker",
            "MonitorScheduler", "OutboxRelay", "NotificationWorker", "NotificationSenders", "RateLimiter", "OAuthLoginHandler", "AuthService"]
def agg(f):
    lm = lc = bm = bc = 0
    for r in rows:
        if f(r):
            lm += int(r["LINE_MISSED"]); lc += int(r["LINE_COVERED"]); bm += int(r["BRANCH_MISSED"]); bc += int(r["BRANCH_COVERED"])
    return lc, lm, bc, bm
def pct(c, m): return f"{100*c/(c+m):5.1f}%" if c + m else "  n/a"
lc, lm, bc, bm = agg(lambda r: True)
print(f"OVERALL  lines {pct(lc,lm)} ({lc}/{lc+lm})  branches {pct(bc,bm)} ({bc}/{bc+bm})")
print("\nPer package:")
for p in sorted({r["PACKAGE"] for r in rows}):
    lc, lm, bc, bm = agg(lambda r, p=p: r["PACKAGE"] == p)
    print(f"  {p:28} lines {pct(lc,lm)}  branches {pct(bc,bm)}")
print("\nCritical security/reliability classes (incl. nested classes):")
tc = tm = 0
for c in CRITICAL:
    lc, lm, bc, bm = agg(lambda r, c=c: r["CLASS"] == c or r["CLASS"].startswith(c + "."))
    tc += bc; tm += bm
    print(f"  {c:28} lines {pct(lc,lm)}  branches {pct(bc,bm)} ({bc}/{bc+bm})")
print(f"\nCRITICAL AGGREGATE branches {pct(tc,tm)} ({tc}/{tc+tm})")
