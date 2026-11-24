"use client";

import Link from "next/link";
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { api, errorMessage } from "@/lib/api";
import { useOrg } from "@/lib/org";
import type { UptimeSummary } from "@/lib/types";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { ErrorState, PageHeader, Skeleton, Stat, Table, Td, Th } from "@/components/ui/misc";
import { formatDuration, formatPercent, humanize } from "@/lib/format";
import { cn } from "@/lib/utils";

const RANGES = ["24h", "7d", "30d", "90d"] as const;

export default function AnalyticsPage() {
  const { orgId, org } = useOrg();
  const [range, setRange] = useState<(typeof RANGES)[number]>("7d");
  const uptime = useQuery({ queryKey: ["uptime-all", orgId, range], queryFn: () => api<UptimeSummary[]>(`/organizations/${orgId}/analytics/uptime?range=${range}`) });
  const errors = useQuery({ queryKey: ["errors-all", orgId, range], queryFn: () => api<{ errorType: string; count: number }[]>(`/organizations/${orgId}/analytics/errors?range=${range}`) });

  const rows = uptime.data ?? [];
  const totalEligible = rows.reduce((a, r) => a + r.eligibleSeconds, 0);
  const weighted = totalEligible ? rows.reduce((a, r) => a + (r.uptimePercentage ?? 100) * r.eligibleSeconds, 0) / totalEligible : null;
  const downtime = rows.reduce((a, r) => a + r.downtimeSeconds, 0);
  const incidents = rows.reduce((a, r) => a + r.incidents, 0);
  const checks = rows.reduce((a, r) => a + r.totalChecks, 0);

  return (
    <>
      <PageHeader title="Analytics" description={`Organization-wide availability. History is kept for ${org?.limits.retentionDays} days on your plan.`}
        actions={
          <div role="tablist" aria-label="Time range" className="inline-flex rounded-md border border-border p-0.5">
            {RANGES.map((r) => (
              <button key={r} role="tab" aria-selected={range === r} onClick={() => setRange(r)}
                className={cn("rounded px-3 py-1 text-sm", range === r ? "bg-primary text-primary-foreground" : "text-muted-foreground hover:text-foreground")}>{r}</button>
            ))}
          </div>
        } />
      {uptime.error && <ErrorState message={errorMessage(uptime.error)} onRetry={() => uptime.refetch()} />}
      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        <Stat label="Availability" value={formatPercent(weighted, 3)} />
        <Stat label="Confirmed downtime" value={formatDuration(downtime)} />
        <Stat label="Incidents" value={incidents} />
        <Stat label="Checks" value={checks.toLocaleString()} />
      </div>
      <div className="mt-6 grid gap-6 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <CardHeader><CardTitle>Uptime by monitor</CardTitle></CardHeader>
          <CardContent>
            {!uptime.data ? <Skeleton className="h-48" /> : (
              <Table>
                <thead><tr><Th>Monitor</Th><Th>Uptime</Th><Th>Downtime</Th><Th className="hidden md:table-cell">Checks</Th><Th className="hidden md:table-cell">Coverage</Th><Th>Incidents</Th></tr></thead>
                <tbody>
                  {rows.map((r) => (
                    <tr key={r.monitorId}>
                      <Td><Link href={`/app/monitors/${r.monitorId}`} className="font-medium hover:underline">{r.monitorName}</Link></Td>
                      <Td className="tabular-nums">{formatPercent(r.uptimePercentage, 3)}</Td>
                      <Td className="tabular-nums">{formatDuration(r.downtimeSeconds)}</Td>
                      <Td className="hidden tabular-nums md:table-cell">{r.totalChecks.toLocaleString()}</Td>
                      <Td className="hidden tabular-nums md:table-cell">{formatPercent(r.coveragePercentage, 1)}</Td>
                      <Td className="tabular-nums">{r.incidents}</Td>
                    </tr>
                  ))}
                </tbody>
              </Table>
            )}
            <p className="mt-3 text-xs text-muted-foreground">Uptime = (eligible time − confirmed downtime) ÷ eligible time. Maintenance windows are excluded; gaps in monitoring are shown as coverage, not counted as uptime.</p>
          </CardContent>
        </Card>
        <Card>
          <CardHeader><CardTitle>Errors by type</CardTitle></CardHeader>
          <CardContent>
            {errors.data?.length === 0 && <p className="py-8 text-center text-sm text-muted-foreground">No failed checks 🎉</p>}
            {!!errors.data?.length && (
              <div style={{ height: 260 }} role="img" aria-label="Error counts by type">
                <ResponsiveContainer>
                  <BarChart data={errors.data.map((e) => ({ ...e, label: humanize(e.errorType) }))} layout="vertical" margin={{ left: 20 }}>
                    <CartesianGrid strokeDasharray="3 3" stroke="hsl(var(--border))" horizontal={false} />
                    <XAxis type="number" allowDecimals={false} tick={{ fontSize: 11, fill: "hsl(var(--muted-foreground))" }} />
                    <YAxis type="category" dataKey="label" width={120} tick={{ fontSize: 11, fill: "hsl(var(--muted-foreground))" }} />
                    <Tooltip contentStyle={{ background: "hsl(var(--card))", border: "1px solid hsl(var(--border))", fontSize: 12 }} />
                    <Bar dataKey="count" fill="hsl(var(--destructive))" radius={[0, 3, 3, 0]} />
                  </BarChart>
                </ResponsiveContainer>
              </div>
            )}
          </CardContent>
        </Card>
      </div>
    </>
  );
}
