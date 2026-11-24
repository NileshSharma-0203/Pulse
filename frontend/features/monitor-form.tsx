"use client";

import { useFieldArray, useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery } from "@tanstack/react-query";
import { Plus, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Field, Input, Label, Select, Switch, Textarea } from "@/components/ui/input";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { INTERVALS, monitorSchema, type MonitorFormValues } from "@/lib/schemas";
import { api } from "@/lib/api";
import { formatInterval } from "@/lib/format";
import type { Channel, Monitor, MonitorType } from "@/lib/types";

const TYPES: { value: MonitorType; label: string; hint: string }[] = [
  { value: "HTTP", label: "HTTP(S)", hint: "Request a URL and check the status code" },
  { value: "KEYWORD", label: "Keyword", hint: "Check the response body contains (or not) a keyword" },
  { value: "JSON", label: "JSON API", hint: "Assert on values in a JSON response" },
  { value: "TCP", label: "TCP port", hint: "Check a host:port accepts connections" },
  { value: "DNS", label: "DNS", hint: "Check a hostname resolves" },
  { value: "SSL", label: "SSL certificate", hint: "Alert before a TLS certificate expires" },
  { value: "HEARTBEAT", label: "Heartbeat", hint: "Your cron job pings Pulse; alert when pings stop" },
];

export function toFormValues(m?: Monitor): MonitorFormValues {
  return {
    name: m?.name ?? "",
    monitorType: m?.monitorType ?? "HTTP",
    targetUrl: m?.monitorType === "HEARTBEAT" ? "" : m?.targetUrl ?? "",
    httpMethod: (m?.httpMethod as MonitorFormValues["httpMethod"]) ?? "GET",
    intervalSeconds: m?.intervalSeconds ?? 300,
    timeoutMs: m?.timeoutMs ?? 10000,
    failureThreshold: m?.failureThreshold ?? 2,
    recoveryThreshold: m?.recoveryThreshold ?? 2,
    latencyThresholdMs: m?.latencyThresholdMs ?? "",
    expectedStatusCodes: (m?.expectedStatusCodes ?? [200, 201, 202, 203, 204]).join(", "),
    requestBody: m?.requestBody ?? "",
    headers: Object.entries(m?.requestHeaders ?? {}).map(([name, value]) => ({ name, value })),
    assertions: (m?.responseAssertions ?? []).map((a) => ({ type: a.type, path: a.path ?? "", value: a.value ?? "" })),
    followRedirects: m?.followRedirects ?? true,
    targetAuthorized: m?.targetAuthorized ?? false,
    sslExpiryDays: m?.sslExpiryDays ?? 14,
    tags: (m?.tags ?? []).join(", "),
  };
}

/** Converts form values to the API payload. */
export function toPayload(v: MonitorFormValues, channelIds: string[]) {
  const parsed = monitorSchema.parse(v);
  return {
    name: parsed.name,
    monitorType: parsed.monitorType,
    targetUrl: parsed.monitorType === "HEARTBEAT" ? undefined : parsed.targetUrl,
    httpMethod: parsed.httpMethod,
    intervalSeconds: parsed.intervalSeconds,
    timeoutMs: parsed.timeoutMs,
    failureThreshold: parsed.failureThreshold,
    recoveryThreshold: parsed.recoveryThreshold,
    latencyThresholdMs: parsed.latencyThresholdMs ?? 0,
    expectedStatusCodes: parsed.expectedStatusCodes ? parsed.expectedStatusCodes.split(",").map((s) => parseInt(s.trim(), 10)) : undefined,
    requestBody: parsed.requestBody ?? "",
    requestHeaders: Object.fromEntries(parsed.headers.filter((h) => h.name.trim()).map((h) => [h.name.trim(), h.value])),
    responseAssertions: parsed.assertions
      .filter((a) => (a.type.startsWith("JSON_") || a.type === "HEADER_CONTAINS" ? a.path : a.value))
      .map((a) => ({ type: a.type, path: a.path || null, value: a.value || null })),
    followRedirects: parsed.followRedirects,
    targetAuthorized: parsed.targetAuthorized,
    sslExpiryDays: parsed.sslExpiryDays,
    tags: parsed.tags.split(",").map((t) => t.trim()).filter(Boolean),
    notificationChannelIds: channelIds,
  };
}

export function MonitorForm({
  initial,
  orgId,
  minInterval,
  submitLabel,
  onSubmit,
  error,
}: {
  initial?: Monitor;
  orgId: string;
  minInterval: number;
  submitLabel: string;
  onSubmit: (payload: ReturnType<typeof toPayload>) => Promise<void>;
  error?: string | null;
}) {
  const form = useForm<MonitorFormValues>({ resolver: zodResolver(monitorSchema), defaultValues: toFormValues(initial) });
  const { register, handleSubmit, watch, setValue, formState, control } = form;
  const headers = useFieldArray({ control, name: "headers" });
  const assertions = useFieldArray({ control, name: "assertions" });
  const type = watch("monitorType");
  const method = watch("httpMethod");
  const httpLike = type === "HTTP" || type === "KEYWORD" || type === "JSON";
  const { data: channels = [] } = useQuery({ queryKey: ["channels", orgId], queryFn: () => api<Channel[]>(`/organizations/${orgId}/notification-channels`) });
  const selectedChannels = new Set(initial?.notificationChannelIds ?? []);
  const errors = formState.errors;

  const submit = handleSubmit(async (v) => {
    const ids = channels.filter((c) => (document.getElementById(`ch-${c.id}`) as HTMLInputElement | null)?.checked).map((c) => c.id);
    await onSubmit(toPayload(v, ids));
  });

  const placeholder = type === "TCP" ? "db.example.com:5432" : type === "DNS" ? "api.example.com" : type === "SSL" ? "https://example.com" : "https://api.example.com/health";

  return (
    <form onSubmit={submit} className="space-y-6" noValidate>
      <Card>
        <CardHeader><CardTitle>What to monitor</CardTitle></CardHeader>
        <CardContent className="space-y-4">
          {!initial && (
            <fieldset>
              <legend className="mb-2 text-sm font-medium">Monitor type</legend>
              <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-4">
                {TYPES.map((t) => (
                  <label key={t.value} className={`cursor-pointer rounded-md border p-3 text-sm ${type === t.value ? "border-primary bg-primary/5" : "border-border hover:bg-muted/50"}`}>
                    <input type="radio" value={t.value} {...register("monitorType")} className="sr-only" />
                    <span className="font-medium">{t.label}</span>
                    <span className="mt-0.5 block text-xs text-muted-foreground">{t.hint}</span>
                  </label>
                ))}
              </div>
            </fieldset>
          )}
          <Field label="Name" htmlFor="name" error={errors.name?.message}>
            <Input id="name" placeholder="Production API" {...register("name")} />
          </Field>
          {type !== "HEARTBEAT" && (
            <div className="grid gap-4 sm:grid-cols-[1fr_auto]">
              <Field label={type === "TCP" ? "Host and port" : type === "DNS" ? "Hostname" : "URL"} htmlFor="targetUrl" error={errors.targetUrl?.message}>
                <Input id="targetUrl" placeholder={placeholder} {...register("targetUrl")} />
              </Field>
              {httpLike && (
                <Field label="Method" htmlFor="httpMethod">
                  <Select id="httpMethod" {...register("httpMethod")}>
                    {["GET", "HEAD", "POST", "PUT", "PATCH", "DELETE"].map((m) => <option key={m}>{m}</option>)}
                  </Select>
                </Field>
              )}
            </div>
          )}
          {type === "HEARTBEAT" && (
            <p className="rounded-md bg-muted p-3 text-sm text-muted-foreground">
              After saving you&apos;ll get a unique URL. Call it from your job (e.g. <code>curl -fsS -X POST &lt;url&gt;</code>) at least once per interval.
            </p>
          )}
          {httpLike && !["GET", "HEAD"].includes(method) && (
            <div className="rounded-md border border-warning/40 bg-warning/10 p-3">
              <label className="flex items-start gap-2 text-sm">
                <input type="checkbox" className="mt-0.5" {...register("targetAuthorized")} />
                <span>I own this endpoint or am authorized to send {method} requests to it every interval. These requests may change data.</span>
              </label>
              {errors.targetAuthorized && <p className="mt-1 text-xs text-destructive">{errors.targetAuthorized.message}</p>}
            </div>
          )}
          <Field label="Tags" htmlFor="tags" hint="Comma separated, e.g. production, payments">
            <Input id="tags" {...register("tags")} />
          </Field>
        </CardContent>
      </Card>

      <Card>
        <CardHeader><CardTitle>Schedule & alerting</CardTitle><CardDescription>Incidents open after consecutive failures and close after consecutive successes.</CardDescription></CardHeader>
        <CardContent className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          <Field label="Check every" htmlFor="intervalSeconds" error={errors.intervalSeconds?.message}>
            <Select id="intervalSeconds" {...register("intervalSeconds")}>
              {INTERVALS.map((i) => <option key={i} value={i} disabled={i < minInterval}>{formatInterval(i)}{i < minInterval ? " (upgrade)" : ""}</option>)}
            </Select>
          </Field>
          {type !== "HEARTBEAT" && (
            <Field label="Timeout (ms)" htmlFor="timeoutMs" error={errors.timeoutMs?.message}>
              <Input id="timeoutMs" type="number" {...register("timeoutMs")} />
            </Field>
          )}
          <Field label="Failures before incident" htmlFor="failureThreshold" error={errors.failureThreshold?.message}>
            <Input id="failureThreshold" type="number" min={1} max={10} {...register("failureThreshold")} />
          </Field>
          <Field label="Successes to recover" htmlFor="recoveryThreshold" error={errors.recoveryThreshold?.message}>
            <Input id="recoveryThreshold" type="number" min={1} max={10} {...register("recoveryThreshold")} />
          </Field>
          {type !== "HEARTBEAT" && type !== "DNS" && (
            <Field label="Latency alert above (ms)" htmlFor="latencyThresholdMs" hint="Optional; opens a warning incident" error={errors.latencyThresholdMs?.message as string | undefined}>
              <Input id="latencyThresholdMs" type="number" placeholder="e.g. 1500" {...register("latencyThresholdMs")} />
            </Field>
          )}
          {type === "SSL" && (
            <Field label="Alert when expiring within (days)" htmlFor="sslExpiryDays" error={errors.sslExpiryDays?.message}>
              <Input id="sslExpiryDays" type="number" {...register("sslExpiryDays")} />
            </Field>
          )}
        </CardContent>
      </Card>

      {httpLike && (
        <Card>
          <CardHeader><CardTitle>Request & response</CardTitle></CardHeader>
          <CardContent className="space-y-5">
            <Field label="Expected status codes" htmlFor="expectedStatusCodes" error={errors.expectedStatusCodes?.message}>
              <Input id="expectedStatusCodes" {...register("expectedStatusCodes")} />
            </Field>
            <div>
              <div className="mb-2 flex items-center justify-between">
                <Label>Request headers</Label>
                <Button type="button" variant="outline" size="sm" onClick={() => headers.append({ name: "", value: "" })}><Plus className="h-3.5 w-3.5" />Add header</Button>
              </div>
              <p className="mb-2 text-xs text-muted-foreground">Header values are encrypted at rest and never shown again.</p>
              {headers.fields.map((f, i) => (
                <div key={f.id} className="mb-2 flex gap-2">
                  <Input aria-label="Header name" placeholder="Authorization" {...register(`headers.${i}.name`)} />
                  <Input aria-label="Header value" placeholder="Bearer …" type="password" autoComplete="off" {...register(`headers.${i}.value`)} />
                  <Button type="button" variant="ghost" size="icon" aria-label="Remove header" onClick={() => headers.remove(i)}><Trash2 className="h-4 w-4" /></Button>
                </div>
              ))}
            </div>
            {!["GET", "HEAD"].includes(method) && (
              <Field label="Request body" htmlFor="requestBody"><Textarea id="requestBody" className="font-mono" {...register("requestBody")} /></Field>
            )}
            <div>
              <div className="mb-2 flex items-center justify-between">
                <Label>Response assertions</Label>
                <Button type="button" variant="outline" size="sm"
                  onClick={() => assertions.append({ type: type === "JSON" ? "JSON_PATH_EQUALS" : "BODY_CONTAINS", path: "", value: "" })}>
                  <Plus className="h-3.5 w-3.5" />Add assertion
                </Button>
              </div>
              {errors.assertions?.message && <p className="mb-2 text-xs text-destructive">{errors.assertions.message}</p>}
              {assertions.fields.map((f, i) => {
                const at = watch(`assertions.${i}.type`);
                const needsPath = at.startsWith("JSON_") || at === "HEADER_CONTAINS";
                return (
                  <div key={f.id} className="mb-2 grid gap-2 sm:grid-cols-[180px_1fr_1fr_auto]">
                    <Select aria-label="Assertion type" {...register(`assertions.${i}.type`)}>
                      <option value="BODY_CONTAINS">Body contains</option>
                      <option value="BODY_NOT_CONTAINS">Body doesn&apos;t contain</option>
                      <option value="JSON_PATH_EQUALS">JSON path equals</option>
                      <option value="JSON_PATH_NOT_EQUALS">JSON path not equals</option>
                      <option value="JSON_PATH_EXISTS">JSON path exists</option>
                      <option value="HEADER_CONTAINS">Header contains</option>
                    </Select>
                    {needsPath ? <Input aria-label="Path" placeholder={at === "HEADER_CONTAINS" ? "Content-Type" : "$.status"} {...register(`assertions.${i}.path`)} /> : <span className="hidden sm:block" />}
                    {at !== "JSON_PATH_EXISTS" ? <Input aria-label="Value" placeholder="ok" {...register(`assertions.${i}.value`)} /> : <span className="hidden sm:block" />}
                    <Button type="button" variant="ghost" size="icon" aria-label="Remove assertion" onClick={() => assertions.remove(i)}><Trash2 className="h-4 w-4" /></Button>
                  </div>
                );
              })}
            </div>
            <div className="flex items-center gap-3">
              <Switch id="followRedirects" checked={watch("followRedirects")} onChange={(v) => setValue("followRedirects", v)} label="Follow redirects" />
              <Label htmlFor="followRedirects">Follow redirects (up to 5, each hop validated)</Label>
            </div>
          </CardContent>
        </Card>
      )}

      <Card>
        <CardHeader><CardTitle>Notifications</CardTitle><CardDescription>Leave all unchecked to notify every channel in this organization.</CardDescription></CardHeader>
        <CardContent>
          {channels.length === 0 ? (
            <p className="text-sm text-muted-foreground">No channels yet — add one under Integrations. You&apos;ll still get in-app notifications.</p>
          ) : (
            <div className="grid gap-2 sm:grid-cols-2">
              {channels.map((c) => (
                <label key={c.id} className="flex items-center gap-2 rounded-md border border-border p-2.5 text-sm">
                  <input type="checkbox" id={`ch-${c.id}`} defaultChecked={selectedChannels.has(c.id)} />
                  <span className="font-medium">{c.channelName}</span>
                  <span className="text-xs text-muted-foreground">{c.channelType.toLowerCase()}</span>
                </label>
              ))}
            </div>
          )}
        </CardContent>
      </Card>

      {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
      <div className="flex justify-end">
        <Button type="submit" size="lg" loading={formState.isSubmitting}>{submitLabel}</Button>
      </div>
    </form>
  );
}
