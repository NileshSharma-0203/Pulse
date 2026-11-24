import { monitorSchema, registerSchema } from "@/lib/schemas";
import { toFormValues, toPayload } from "@/features/monitor-form";

const base = { ...toFormValues(), name: "API", targetUrl: "https://api.example.com/health" };

describe("monitor form validation", () => {
  it("accepts a valid HTTP monitor", () => {
    expect(monitorSchema.safeParse(base).success).toBe(true);
  });
  it("requires a full URL for HTTP monitors", () => {
    const r = monitorSchema.safeParse({ ...base, targetUrl: "example.com" });
    expect(r.success).toBe(false);
  });
  it("requires host:port for TCP monitors", () => {
    expect(monitorSchema.safeParse({ ...base, monitorType: "TCP", targetUrl: "db.example.com" }).success).toBe(false);
    expect(monitorSchema.safeParse({ ...base, monitorType: "TCP", targetUrl: "db.example.com:5432" }).success).toBe(true);
  });
  it("does not require a target for heartbeat monitors", () => {
    expect(monitorSchema.safeParse({ ...base, monitorType: "HEARTBEAT", targetUrl: "" }).success).toBe(true);
  });
  it("requires authorization confirmation for mutating methods", () => {
    const r = monitorSchema.safeParse({ ...base, httpMethod: "DELETE" });
    expect(r.success).toBe(false);
    expect(monitorSchema.safeParse({ ...base, httpMethod: "DELETE", targetAuthorized: true }).success).toBe(true);
  });
  it("rejects timeouts longer than the interval", () => {
    expect(monitorSchema.safeParse({ ...base, intervalSeconds: 30, timeoutMs: 30000 }).success).toBe(false);
  });
  it("requires an assertion for JSON monitors", () => {
    expect(monitorSchema.safeParse({ ...base, monitorType: "JSON" }).success).toBe(false);
    expect(monitorSchema.safeParse({ ...base, monitorType: "JSON", assertions: [{ type: "JSON_PATH_EQUALS", path: "$.ok", value: "true" }] }).success).toBe(true);
  });
  it("builds the API payload", () => {
    const p = toPayload({ ...base, expectedStatusCodes: "200, 204", tags: "prod, api ,", headers: [{ name: "X-Key", value: "v" }, { name: " ", value: "" }], latencyThresholdMs: "" }, ["c1"]);
    expect(p.expectedStatusCodes).toEqual([200, 204]);
    expect(p.tags).toEqual(["prod", "api"]);
    expect(p.requestHeaders).toEqual({ "X-Key": "v" });
    expect(p.latencyThresholdMs).toBe(0);
    expect(p.notificationChannelIds).toEqual(["c1"]);
  });
  it("validates registration", () => {
    expect(registerSchema.safeParse({ fullName: "A", email: "a@b.co", password: "short" }).success).toBe(false);
    expect(registerSchema.safeParse({ fullName: "A", email: "a@b.co", password: "long-enough-pw" }).success).toBe(true);
  });
});
