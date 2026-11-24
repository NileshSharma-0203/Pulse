import http from "k6/http";
import { check, sleep } from "k6";

// Creates MONITORS monitors on a 30 s interval against TARGET_URL (a service YOU own), lets them
// run for DURATION, and reports via Pulse's own metrics. 1,000 monitors at 30 s ≈ 2.9 M checks/day.
export const options = { vus: 1, iterations: 1, thresholds: { checks: ["rate>0.99"] } };

export default function () {
  const BASE = __ENV.BASE_URL, ORG = __ENV.ORG_ID, N = Number(__ENV.MONITORS || 100);
  const login = http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ email: __ENV.EMAIL, password: __ENV.PASSWORD }), { headers: { "Content-Type": "application/json" } });
  const h = { headers: { Authorization: `Bearer ${login.json("accessToken")}`, "Content-Type": "application/json" } };
  for (let i = 0; i < N; i++) {
    const r = http.post(`${BASE}/api/v1/organizations/${ORG}/monitors`, JSON.stringify({
      name: `load-${i}`, targetUrl: `${__ENV.TARGET_URL}?i=${i}`, intervalSeconds: 30, timeoutMs: 5000, tags: ["load-test"],
    }), h);
    check(r, { created: (x) => x.status === 201 });
  }
  sleep(Number(__ENV.DURATION_SECONDS || 600));
  const ov = http.get(`${BASE}/api/v1/organizations/${ORG}/analytics/overview`, h);
  console.log(`checks in last 24h: ${ov.json("checksLast24h")}`);
}
