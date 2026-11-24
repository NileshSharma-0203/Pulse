import http from "k6/http";
import { check, sleep } from "k6";

export const options = {
  scenarios: {
    dashboard: { executor: "ramping-vus", startVUs: 0, stages: [{ duration: "1m", target: 100 }, { duration: "3m", target: 100 }, { duration: "30s", target: 0 }] },
  },
  thresholds: {
    "http_req_failed": ["rate<0.01"],
    "http_req_duration{endpoint:monitors}": ["p(95)<200"],
    "http_req_duration{endpoint:overview}": ["p(95)<500"],
    "http_req_duration{endpoint:incidents}": ["p(95)<500"],
  },
};

const BASE = __ENV.BASE_URL;
const ORG = __ENV.ORG_ID;

export function setup() {
  const res = http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ email: __ENV.EMAIL, password: __ENV.PASSWORD }), { headers: { "Content-Type": "application/json" } });
  check(res, { "logged in": (r) => r.status === 200 });
  return { token: res.json("accessToken") };
}

export default function (data) {
  const params = (endpoint) => ({ headers: { Authorization: `Bearer ${data.token}` }, tags: { endpoint } });
  const r1 = http.get(`${BASE}/api/v1/organizations/${ORG}/monitors`, params("monitors"));
  const r2 = http.get(`${BASE}/api/v1/organizations/${ORG}/analytics/overview`, params("overview"));
  const r3 = http.get(`${BASE}/api/v1/organizations/${ORG}/incidents?active=true`, params("incidents"));
  check(r1, { "monitors 200": (r) => r.status === 200 });
  check(r2, { "overview 200": (r) => r.status === 200 });
  check(r3, { "incidents 200": (r) => r.status === 200 });
  sleep(1 + Math.random() * 2);
}
