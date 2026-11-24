"use client";

import Link from "next/link";
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Plus } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useOrgId } from "@/lib/org";
import type { Incident, Monitor, Overview, Page } from "@/lib/types";
import { ErrorState, PageHeader, Skeleton, Stat, EmptyState } from "@/components/ui/misc";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { LatencyChart } from "@/components/charts";
import { SeverityBadge, StatusBadge } from "@/components/status";
import { formatMs, formatPercent, timeAgo, formatDuration } from "@/lib/format";
import { Button } from "@/components/ui/button";

export default function Dashboard() {
  const orgId = useOrgId();
  const [focus, setFocus] = useState(false);
  const overview = useQuery({ queryKey: ["overview", orgId], queryFn: () => api<Overview>(`/organizations/${orgId}/analytics/overview`), refetchInterval: 60_000 });
  const monitors = useQuery({ queryKey: ["monitors", orgId], queryFn: () => api<Monitor[]>(`/organizations/${orgId}/monitors`) });
  const incidents = useQuery({ queryKey: ["incidents", orgId, "active"], queryFn: () => api<Page<Incident>>(`/organizations/${orgId}/incidents?active=true&size=5`) });

  if (overview.error) return <ErrorState message={errorMessage(overview.error)} onRetry={() => overview.refetch()} />;
  const o = overview.data;
  const down = o?.statusCounts.DOWN ?? 0;
  const healthy = o?.statusCounts.OPERATIONAL ?? 0;
  const stale = monitors.data?.filter(m => m.active && (!m.lastCheckedAt || Date.now() - new Date(m.lastCheckedAt).getTime() > (m.intervalSeconds * 3 + 120) * 1000)) ?? [];
  const overall = !o ? null : down > 0 ? "DOWN" : (o.statusCounts.DEGRADED ?? 0) > 0 || o.activeIncidents > 0 ? "DEGRADED" : monitors.isSuccess && !stale.length && o.activeMonitors > 0 && healthy === o.activeMonitors ? "OPERATIONAL" : "UNKNOWN";

  return (
    <>
      <PageHeader
        title="Reliability overview"
        description={overall ? undefined : "Loading…"}
        actions={<div className="flex flex-wrap gap-2"><Button variant="outline" onClick={() => setFocus(!focus)} aria-pressed={focus}>{focus ? "Full dashboard" : "Focus mode"}</Button><Link href="/app/monitors/new"><Button><Plus className="h-4 w-4" />New monitor</Button></Link></div>}
      />
      {overall && (
        <div className="mb-6 flex items-center gap-3 rounded-lg border border-border bg-card p-4">
          <StatusBadge status={overall} />
          <span className="text-sm text-muted-foreground">
            {overall === "OPERATIONAL" ? "All systems operational" : overall === "DOWN" ? `${down} monitor${down > 1 ? "s" : ""} down` : overall === "DEGRADED" ? "Issues need attention" : stale.length ? `${stale.length} monitor${stale.length === 1 ? "" : "s"} awaiting fresh results` : "Monitoring status not yet confirmed"}
          </span>
          {o && o.activeIncidents > 0 && <Link href="/app/incidents" className="ml-auto text-sm font-medium text-primary">Investigate incidents</Link>}
        </div>
      )}
      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        {!o ? Array.from({ length: 4 }).map((_, i) => <Skeleton key={i} className="h-24" />) : (
          <>
            <Stat label="Healthy monitors" value={`${healthy} / ${o.activeMonitors}`} />
            <Stat label="Active incidents" value={o.activeIncidents} tone={o.activeIncidents ? "danger" : undefined} />
            <Stat label="Avg response (24h)" value={formatMs(o.averageResponseTimeMs)} sub={`${o.checksLast24h.toLocaleString()} checks`} />
            <Stat label="Uptime (24h)" value={formatPercent(o.uptimePercentage, 2)} sub={`${o.activeIncidents} active incident${o.activeIncidents === 1 ? "" : "s"}`} />
          </>
        )}
      </div>
      <div className="mt-6 grid gap-6 lg:grid-cols-3">
        {!focus && <Card className="lg:col-span-2">
          <CardHeader><CardTitle>Response time · last 24 hours</CardTitle></CardHeader>
          <CardContent>{o ? <LatencyChart data={o.latency24h} bucketSeconds={1800} /> : <Skeleton className="h-60" />}</CardContent>
        </Card>}
        <Card className={focus ? "lg:col-span-3" : undefined}>
          <CardHeader className="flex-row items-center justify-between">
            <CardTitle>Active incidents</CardTitle>
            <Link href="/app/incidents" className="text-sm text-primary">View all</Link>
          </CardHeader>
          <CardContent className="space-y-2">
            {incidents.error && <ErrorState message={errorMessage(incidents.error)} onRetry={() => incidents.refetch()} />}
            {incidents.isPending && <Skeleton className="h-16" />}
            {incidents.data?.items.length === 0 && <p className="py-6 text-center text-sm text-muted-foreground">No active incidents</p>}
            {incidents.data?.items.map((i) => (
              <Link key={i.id} href={`/app/incidents/${i.id}`} className="block rounded-md border border-border p-3 hover:bg-muted/50">
                <div className="flex items-center justify-between gap-2"><span className="truncate text-sm font-medium">{i.title}</span><SeverityBadge severity={i.severity} /></div>
                <p className="mt-1 text-xs text-muted-foreground">Started {timeAgo(i.startedAt)} · {formatDuration(i.durationSeconds)}</p>
              </Link>
            ))}
          </CardContent>
        </Card>
      </div>
      {!focus && <Card className="mt-6">
        <CardHeader><CardTitle>Monitors</CardTitle></CardHeader>
        <CardContent>
          {monitors.error && <ErrorState message={errorMessage(monitors.error)} onRetry={() => monitors.refetch()} />}
          {monitors.isPending && <Skeleton className="h-20" />}
          {monitors.data?.length === 0 && (
            <EmptyState title="No monitors yet" description="Add your first endpoint to start collecting uptime and latency data."
              action={<Link href="/app/monitors/new"><Button>Create monitor</Button></Link>} />
          )}
          <ul className="divide-y divide-border">
            {monitors.data?.slice().sort((a, b) => Number(["DOWN", "DEGRADED"].includes(b.currentStatus)) - Number(["DOWN", "DEGRADED"].includes(a.currentStatus))).map((m) => {
              const up = o?.monitors.find((x) => x.monitorId === m.id);
              return (
                <li key={m.id}>
                  <Link href={`/app/monitors/${m.id}`} className="flex flex-wrap items-center gap-3 py-3 hover:bg-muted/40">
                    <div className="min-w-0 flex-1">
                      <p className="truncate text-sm font-medium">{m.name}</p>
                      <p className="truncate text-xs text-muted-foreground">{m.targetUrl}</p>
                    </div>
                    <StatusBadge status={m.currentStatus} />
                    <span className="hidden w-24 text-right text-sm tabular-nums sm:block">{formatMs(m.lastResponseTimeMs)}</span>
                    <span className="w-20 text-right text-sm tabular-nums">{formatPercent(up?.uptimePercentage)}</span>
                  </Link>
                </li>
              );
            })}
          </ul>
        </CardContent>
      </Card>}
    </>
  );
}
