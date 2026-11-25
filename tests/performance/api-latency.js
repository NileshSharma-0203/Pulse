// API latency while the check pipeline is busy. Paced below the per-user API rate limit
// (API_RATE_LIMIT, default 600/min) so the numbers measure latency, not throttling.
import http from "k6/http";
import { check } from "k6";

const BASE = __ENV.BASE_URL || "http://localhost:8080/api/v1";
const TOKEN = __ENV.TOKEN;
const ORG = __ENV.ORG;
const MONITOR = __ENV.MONITOR;

export const options = {
  scenarios: {
    reads: { executor: "constant-arrival-rate", rate: Number(__ENV.RPS || 8), timeUnit: "1s",
             duration: __ENV.DURATION || "60s", preAllocatedVUs: 10, maxVUs: 40 },
  },
  thresholds: { http_req_failed: ["rate<0.01"], http_req_duration: ["p(95)<500"] },
  summaryTrendStats: ["avg", "med", "p(90)", "p(95)", "p(99)", "max"],
};

const headers = { Authorization: `Bearer ${TOKEN}`, "X-Pulse-Client": "k6" };

export default function () {
  const r = Math.random();
  let res;
  if (r < 0.5) res = http.get(`${BASE}/organizations/${ORG}/monitors?size=50`, { headers, tags: { ep: "list_monitors" } });
  else if (r < 0.8) res = http.get(`${BASE}/organizations/${ORG}/monitors/${MONITOR}/checks?limit=50`, { headers, tags: { ep: "monitor_checks" } });
  else res = http.get(`${BASE}/organizations/${ORG}/incidents`, { headers, tags: { ep: "incidents" } });
  check(res, { "status 200": (x) => x.status === 200 });
}
