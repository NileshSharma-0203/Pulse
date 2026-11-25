"use client";

import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Copy, Download, Pause, Pencil, Play, RefreshCw, Trash2 } from "lucide-react";
import { api, errorMessage, getAccessToken } from "@/lib/api";
import { useOrg } from "@/lib/org";
import type { DailyUptime, HealthCheck, Incident, LatencyReport, Monitor, Page, UptimeSummary } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Dialog } from "@/components/ui/dialog";
import { ErrorState, Skeleton, Stat, Table, Td, Th, Badge } from "@/components/ui/misc";
import { DistributionChart, LatencyChart, UptimeBars } from "@/components/charts";
import { IncidentStatusBadge, SeverityBadge, StatusBadge } from "@/components/status";
import { formatDateTime, formatDuration, formatInterval, formatMs, formatPercent, humanize, timeAgo } from "@/lib/format";
import { useToast } from "@/components/ui/toast";
import { TimingBreakdown } from "@/components/timing-breakdown";
import { FaultLensCard } from "@/features/faultlens";
import { cn } from "@/lib/utils";

const RANGES = ["1h", "24h", "7d", "30d", "90d"] as const;

export default function MonitorDetail() {
  const { id } = useParams<{ id: string }>();
  const { orgId, can } = useOrg();
  const router = useRouter();
  const qc = useQueryClient();
  const toast = useToast();
  const [range, setRange] = useState<(typeof RANGES)[number]>("24h");
  const [confirmDelete, setConfirmDelete] = useState(false);
  const base = `/organizations/${orgId}`;

  const monitor = useQuery({ queryKey: ["monitor", orgId, id], queryFn: () => api<Monitor>(`${base}/monitors/${id}`) });
  const latency = useQuery({ queryKey: ["latency", orgId, id, range], queryFn: () => api<LatencyReport>(`${base}/analytics/latency?monitorId=${id}&range=${range}`) });
  const uptime = useQuery({ queryKey: ["uptime", orgId, id, range], queryFn: () => api<UptimeSummary[]>(`${base}/analytics/uptime?monitorId=${id}&range=${range}`) });
  const daily = useQuery({ queryKey: ["daily", orgId, id], queryFn: () => api<DailyUptime[]>(`${base}/monitors/${id}/uptime/daily?days=90`) });
  const checks = useQuery({ queryKey: ["checks", orgId, id], queryFn: () => api<HealthCheck[]>(`${base}/monitors/${id}/checks?limit=25`), refetchInterval: 30_000 });
  const incidents = useQuery({ queryKey: ["incidents", orgId, "monitor", id], queryFn: () => api<Page<Incident>>(`${base}/incidents?monitorId=${id}&size=5`) });
  const errors = useQuery({ queryKey: ["errors", orgId, id, range], queryFn: () => api<{ errorType: string; count: number }[]>(`${base}/analytics/errors?monitorId=${id}&range=${range}`) });

  const op = useMutation({
    mutationFn: (o: "pause" | "resume" | "check" | "duplicate") => api<Monitor | { executionId: string }>(`${base}/monitors/${id}/${o}`, { method: "POST" }),
    onSuccess: (res, o) => {
      qc.invalidateQueries({ queryKey: ["monitor", orgId, id] });
      qc.invalidateQueries({ queryKey: ["monitors", orgId] });
      if (o === "duplicate") router.push(`/app/monitors/${(res as Monitor).id}`);
      else toast({ title: o === "check" ? "Check queued — results arrive in a few seconds" : `Monitor ${o}d`, tone: "success" });
    },
    onError: (e) => toast({ title: "Action failed", description: errorMessage(e), tone: "error" }),
  });
  const del = useMutation({
    mutationFn: () => api(`${base}/monitors/${id}`, { method: "DELETE" }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["monitors", orgId] });
      router.push("/app/monitors");
    },
  });

  const exportCsv = async () => {
    const res = await fetch(`/api/v1${base}/analytics/export?monitorId=${id}&range=${range === "90d" ? "30d" : range}`, {
      headers: { Authorization: `Bearer ${getAccessToken()}` },
    });
    if (!res.ok) return toast({ title: "Export failed", tone: "error" });
    const url = URL.createObjectURL(await res.blob());
    const a = Object.assign(document.createElement("a"), { href: url, download: `pulse-${id}.csv` });
    a.click();
    URL.revokeObjectURL(url);
  };

  if (monitor.error) return <ErrorState message={errorMessage(monitor.error)} onRetry={() => monitor.refetch()} />;
  const m = monitor.data;
  if (!m) return <Skeleton className="h-96" />;
  const up = uptime.data?.[0];
  const s = latency.data?.stats;
  const canWrite = can("DEVELOPER");

  return (
    <>
      <div className="mb-6 flex flex-col gap-4 lg:flex-row lg:items-start lg:justify-between">
        <div className="min-w-0">
          <Link href="/app/monitors" className="text-sm text-muted-foreground hover:text-foreground">← Monitors</Link>
          <h1 className="mt-1 truncate text-2xl font-semibold tracking-tight">{m.name}</h1>
          <div className="mt-2 flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-muted-foreground">
            <StatusBadge status={m.currentStatus} />
            <span>{m.monitorType === "HEARTBEAT" ? "Heartbeat" : `${m.monitorType === "HTTP" || m.monitorType === "KEYWORD" || m.monitorType === "JSON" ? m.httpMethod + " " : ""}${m.targetUrl}`}</span>
            <span>every {formatInterval(m.intervalSeconds)}</span>
            <span>checked {timeAgo(m.lastCheckedAt)}</span>
            {m.tags.map((t) => <Badge key={t}>{t}</Badge>)}
          </div>
        </div>
        {canWrite && (
          <div className="flex flex-wrap gap-2">
            {m.monitorType !== "HEARTBEAT" && <Button variant="outline" size="sm" onClick={() => op.mutate("check")} loading={op.isPending && op.variables === "check"}><RefreshCw className="h-4 w-4" />Check now</Button>}
            <Button variant="outline" size="sm" onClick={() => op.mutate(m.active ? "pause" : "resume")}>{m.active ? <><Pause className="h-4 w-4" />Pause</> : <><Play className="h-4 w-4" />Resume</>}</Button>
            <Link href={`/app/monitors/${id}/edit`}><Button variant="outline" size="sm"><Pencil className="h-4 w-4" />Edit</Button></Link>
            <Button variant="outline" size="sm" onClick={() => op.mutate("duplicate")}><Copy className="h-4 w-4" />Duplicate</Button>
            <Button variant="outline" size="sm" onClick={() => setConfirmDelete(true)} aria-label="Delete monitor"><Trash2 className="h-4 w-4 text-destructive" /></Button>
          </div>
        )}
      </div>

      {m.active && m.lastCheckedAt && Date.now() - new Date(m.lastCheckedAt).getTime() > (m.intervalSeconds * 3 + 120) * 1000 && (
        <div role="alert" className="mb-6 rounded-lg border border-warning/40 bg-warning/10 p-3 text-sm">
          No results for {timeAgo(m.lastCheckedAt).replace(" ago", "")} (expected every {formatInterval(m.intervalSeconds)}). The status shown may be stale — the monitoring workers may be delayed.
        </div>
      )}
      {m.heartbeatUrl && (
        <Card className="mb-6"><CardContent className="pt-5">
          <p className="text-sm font-medium">Heartbeat URL</p>
          <div className="mt-2 flex gap-2">
            <code className="flex-1 overflow-x-auto rounded-md bg-muted px-3 py-2 text-xs">curl -fsS -X POST {m.heartbeatUrl}</code>
            <Button variant="outline" size="sm" onClick={() => navigator.clipboard.writeText(m.heartbeatUrl!).then(() => toast({ title: "Copied" }))}>Copy</Button>
          </div>
        </CardContent></Card>
      )}

      <div className="mb-4 flex items-center justify-between gap-2">
        <div role="tablist" aria-label="Time range" className="inline-flex rounded-md border border-border p-0.5">
          {RANGES.map((r) => (
            <button key={r} role="tab" aria-selected={range === r} onClick={() => setRange(r)}
              className={cn("rounded px-3 py-1 text-sm", range === r ? "bg-primary text-primary-foreground" : "text-muted-foreground hover:text-foreground")}>{r}</button>
          ))}
        </div>
        <Button variant="ghost" size="sm" onClick={exportCsv}><Download className="h-4 w-4" />CSV</Button>
      </div>

      <div className="grid grid-cols-2 gap-3 md:grid-cols-3 lg:grid-cols-6">
        <Stat label="Uptime" value={formatPercent(up?.uptimePercentage, 3)} sub={up ? `${formatDuration(up.downtimeSeconds)} down` : undefined} />
        <Stat label="Avg" value={formatMs(s?.avg)} />
        <Stat label="p50" value={formatMs(s?.p50)} />
        <Stat label="p95" value={formatMs(s?.p95)} />
        <Stat label="p99" value={formatMs(s?.p99)} />
        <Stat label="Checks" value={s?.totalChecks.toLocaleString() ?? "—"} sub={s?.successRate != null ? `${s.successRate}% success` : undefined} />
      </div>
      {up && up.coveragePercentage != null && up.coveragePercentage < 90 && up.totalChecks > 0 && (
        <p className="mt-2 text-xs text-warning">Monitoring coverage {up.coveragePercentage}% — some scheduled checks are missing from this period and are not counted as uptime.</p>
      )}

      <div className="mt-6 grid gap-6 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <CardHeader><CardTitle>Response time</CardTitle></CardHeader>
          <CardContent>{latency.data ? <LatencyChart data={latency.data.series} bucketSeconds={latency.data.bucketSeconds} threshold={m.latencyThresholdMs} /> : <Skeleton className="h-60" />}</CardContent>
        </Card>
        <Card>
          <CardHeader><CardTitle>Latency distribution</CardTitle></CardHeader>
          <CardContent>{latency.data ? <DistributionChart data={latency.data.distribution} /> : <Skeleton className="h-48" />}</CardContent>
        </Card>
      </div>

      <Card className="mt-6">
        <CardHeader><CardTitle>90-day uptime</CardTitle></CardHeader>
        <CardContent>{daily.data ? <UptimeBars days={daily.data} /> : <Skeleton className="h-8" />}</CardContent>
      </Card>

      <div className="mt-6 grid gap-6 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <CardHeader><CardTitle>Recent checks</CardTitle></CardHeader>
          <CardContent>
            <Table>
              <thead><tr><Th>Time</Th><Th>Result</Th><Th>Status</Th><Th>Response</Th><Th className="hidden md:table-cell">Details</Th></tr></thead>
              <tbody>
                {checks.data?.length === 0 && <tr><Td colSpan={5} className="py-6 text-center text-muted-foreground">No checks yet — the first one runs within seconds.</Td></tr>}
                {checks.data?.map((c) => (
                  <tr key={c.id}>
                    <Td className="whitespace-nowrap text-muted-foreground">{formatDateTime(c.checkedAt)}</Td>
                    <Td>{c.inMaintenance ? <Badge tone="info">maintenance</Badge> : c.successful ? <Badge tone="success">up</Badge> : <Badge tone="danger">down</Badge>}</Td>
                    <Td>{c.httpStatusCode ?? "—"}</Td>
                    <Td className="tabular-nums">{formatMs(c.responseTimeMs)}</Td>
                    <Td className="hidden max-w-xs truncate text-xs text-muted-foreground md:table-cell" >{c.errorType ? `${humanize(c.errorType)}${c.errorMessage ? ": " + c.errorMessage : ""}` : [c.connectionTimeMs != null && `connect ${formatMs(c.connectionTimeMs)}`, c.tlsTimeMs != null && `TLS ${formatMs(c.tlsTimeMs)}`, c.ttfbMs != null && `TTFB ${formatMs(c.ttfbMs)}`].filter(Boolean).join(" · ")}</Td>
                  </tr>
                ))}
              </tbody>
            </Table>
          </CardContent>
        </Card>
        <div className="space-y-6">
          {checks.data?.[0] && (
            <Card>
              <CardHeader><CardTitle>Latest check timing</CardTitle></CardHeader>
              <CardContent><TimingBreakdown check={checks.data[0]} /></CardContent>
            </Card>
          )}
          {orgId && <FaultLensCard orgId={orgId} monitorId={id} />}
          <Card>
            <CardHeader><CardTitle>Recent incidents</CardTitle></CardHeader>
            <CardContent className="space-y-2">
              {incidents.data?.items.length === 0 && <p className="text-sm text-muted-foreground">No incidents.</p>}
              {incidents.data?.items.map((i) => (
                <Link key={i.id} href={`/app/incidents/${i.id}`} className="block rounded-md border border-border p-2.5 hover:bg-muted/50">
                  <div className="flex items-center gap-2"><SeverityBadge severity={i.severity} /><IncidentStatusBadge status={i.status} /></div>
                  <p className="mt-1 text-xs text-muted-foreground">{formatDateTime(i.startedAt)} · {formatDuration(i.durationSeconds)}</p>
                </Link>
              ))}
            </CardContent>
          </Card>
          <Card>
            <CardHeader><CardTitle>Errors ({range})</CardTitle></CardHeader>
            <CardContent>
              {errors.data?.length === 0 && <p className="text-sm text-muted-foreground">No errors in this period.</p>}
              <ul className="space-y-1.5 text-sm">
                {errors.data?.map((e) => <li key={e.errorType} className="flex justify-between"><span>{humanize(e.errorType)}</span><span className="tabular-nums text-muted-foreground">{e.count}</span></li>)}
              </ul>
            </CardContent>
          </Card>
          <Card>
            <CardHeader><CardTitle>Configuration</CardTitle></CardHeader>
            <CardContent>
              <dl className="grid grid-cols-2 gap-y-1.5 text-sm">
                <dt className="text-muted-foreground">Timeout</dt><dd>{formatMs(m.timeoutMs)}</dd>
                <dt className="text-muted-foreground">Fail / recover</dt><dd>{m.failureThreshold} / {m.recoveryThreshold}</dd>
                <dt className="text-muted-foreground">Latency alert</dt><dd>{m.latencyThresholdMs ? formatMs(m.latencyThresholdMs) : "off"}</dd>
                <dt className="text-muted-foreground">Region</dt><dd>{m.monitoringRegion}</dd>
                <dt className="text-muted-foreground">Expected</dt><dd>{m.expectedStatusCodes.join(", ")}</dd>
              </dl>
            </CardContent>
          </Card>
        </div>
      </div>

      <Dialog open={confirmDelete} onClose={() => setConfirmDelete(false)} title="Delete monitor?" description={`This permanently deletes "${m.name}" and its history.`}
        footer={<><Button variant="outline" onClick={() => setConfirmDelete(false)}>Cancel</Button><Button variant="destructive" loading={del.isPending} onClick={() => del.mutate()}>Delete</Button></>} />
    </>
  );
}
