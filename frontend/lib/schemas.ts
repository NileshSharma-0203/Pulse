import { z } from "zod";

export const registerSchema = z.object({
  fullName: z.string().trim().min(1, "Required").max(200),
  email: z.string().email("Enter a valid email"),
  password: z.string().min(10, "Use at least 10 characters").max(128),
});

export const INTERVALS = [30, 60, 300, 600, 900, 1800, 3600] as const;

export const monitorSchema = z
  .object({
    name: z.string().trim().min(1, "Required").max(120),
    monitorType: z.enum(["HTTP", "KEYWORD", "JSON", "TCP", "DNS", "SSL", "HEARTBEAT"]),
    targetUrl: z.string().trim().max(2048),
    httpMethod: z.enum(["GET", "HEAD", "POST", "PUT", "PATCH", "DELETE"]),
    intervalSeconds: z.coerce.number().refine((v) => (INTERVALS as readonly number[]).includes(v), "Invalid interval"),
    timeoutMs: z.coerce.number().int().min(500, "Min 500 ms").max(30000, "Max 30 s"),
    failureThreshold: z.coerce.number().int().min(1).max(10),
    recoveryThreshold: z.coerce.number().int().min(1).max(10),
    latencyThresholdMs: z.union([z.coerce.number().int().min(1).max(60000), z.literal("").transform(() => null), z.null()]).optional(),
    expectedStatusCodes: z.string().trim(),
    requestBody: z.string().max(10000).optional(),
    headers: z.array(z.object({ name: z.string(), value: z.string() })),
    assertions: z.array(z.object({ type: z.string(), path: z.string().optional(), value: z.string().optional() })),
    followRedirects: z.boolean(),
    targetAuthorized: z.boolean(),
    sslExpiryDays: z.coerce.number().int().min(1).max(90),
    tags: z.string(),
  })
  .superRefine((v, ctx) => {
    if (v.monitorType === "HEARTBEAT") return;
    if (!v.targetUrl) ctx.addIssue({ code: "custom", path: ["targetUrl"], message: "Required" });
    if (["HTTP", "KEYWORD", "JSON"].includes(v.monitorType) && v.targetUrl && !/^https?:\/\/[^\s/$.?#].[^\s]*$/i.test(v.targetUrl)) {
      ctx.addIssue({ code: "custom", path: ["targetUrl"], message: "Enter a full http(s) URL" });
    }
    if (v.monitorType === "TCP" && v.targetUrl && !/^(tcp:\/\/)?[^\s:]+:\d{1,5}$/.test(v.targetUrl)) {
      ctx.addIssue({ code: "custom", path: ["targetUrl"], message: "Use host:port" });
    }
    if (v.timeoutMs >= v.intervalSeconds * 1000) {
      ctx.addIssue({ code: "custom", path: ["timeoutMs"], message: "Must be shorter than the interval" });
    }
    if (["HTTP", "KEYWORD", "JSON"].includes(v.monitorType) && !["GET", "HEAD"].includes(v.httpMethod) && !v.targetAuthorized) {
      ctx.addIssue({ code: "custom", path: ["targetAuthorized"], message: "Confirm you are authorized to send this request" });
    }
    if (v.expectedStatusCodes && !/^\s*\d{3}(\s*,\s*\d{3})*\s*$/.test(v.expectedStatusCodes)) {
      ctx.addIssue({ code: "custom", path: ["expectedStatusCodes"], message: "Comma-separated codes, e.g. 200, 204" });
    }
    if (v.monitorType === "KEYWORD" && !v.assertions.some((a) => a.type.startsWith("BODY_") && a.value)) {
      ctx.addIssue({ code: "custom", path: ["assertions"], message: "Add a keyword to look for" });
    }
    if (v.monitorType === "JSON" && !v.assertions.some((a) => a.type.startsWith("JSON_") && a.path)) {
      ctx.addIssue({ code: "custom", path: ["assertions"], message: "Add at least one JSON path assertion" });
    }
  });

export type MonitorFormValues = z.input<typeof monitorSchema>;
