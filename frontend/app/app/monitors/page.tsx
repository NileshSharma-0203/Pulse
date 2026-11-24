"use client";

import Link from "next/link";
import { useMemo, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Activity, Pause, Play, Plus, RefreshCw, Search } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useOrg, useOrgId } from "@/lib/org";
import type { Monitor, MonitorStatus } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Input, Select } from "@/components/ui/input";
import { EmptyState, ErrorState, PageHeader, Skeleton, Table, Td, Th, Badge } from "@/components/ui/misc";
import { StatusBadge } from "@/components/status";
import { formatInterval, formatMs, timeAgo } from "@/lib/format";
import { useToast } from "@/components/ui/toast";

export default function MonitorsPage() {
  const orgId = useOrgId();
  const { can, org } = useOrg();
  const qc = useQueryClient();
  const toast = useToast();
  const [q, setQ] = useState("");
  const [status, setStatus] = useState<"" | MonitorStatus>("");
  const [tag, setTag] = useState("");
  const { data, isLoading, error, refetch } = useQuery({ queryKey: ["monitors", orgId], queryFn: () => api<Monitor[]>(`/organizations/${orgId}/monitors`) });

  const tags = useMemo(() => Array.from(new Set((data ?? []).flatMap((m) => m.tags))).sort(), [data]);
  const filtered = useMemo(
    () => (data ?? []).filter((m) =>
      (!q || m.name.toLowerCase().includes(q.toLowerCase()) || m.targetUrl.toLowerCase().includes(q.toLowerCase())) &&
      (!status || m.currentStatus === status) && (!tag || m.tags.includes(tag))),
    [data, q, status, tag],
  );

  const action = useMutation({
    mutationFn: ({ id, op }: { id: string; op: "pause" | "resume" | "check" }) => api(`/organizations/${orgId}/monitors/${id}/${op}`, { method: "POST" }),
    onSuccess: (_, v) => {
      qc.invalidateQueries({ queryKey: ["monitors", orgId] });
      toast({ title: v.op === "check" ? "Check queued" : v.op === "pause" ? "Monitor paused" : "Monitor resumed", tone: "success" });
    },
    onError: (e) => toast({ title: "Action failed", description: errorMessage(e), tone: "error" }),
  });

  const canWrite = can("DEVELOPER");
  return (
    <>
      <PageHeader
        title="Monitors"
        description={data ? `${data.length} of ${org?.limits.maxMonitors} monitors on your plan` : undefined}
        actions={canWrite && <Link href="/app/monitors/new"><Button><Plus className="h-4 w-4" />New monitor</Button></Link>}
      />
      <div className="mb-4 flex flex-col gap-2 sm:flex-row">
        <div className="relative flex-1">
          <Search className="pointer-events-none absolute left-2.5 top-2.5 h-4 w-4 text-muted-foreground" aria-hidden />
          <Input aria-label="Search monitors" placeholder="Search by name or URL" className="pl-8" value={q} onChange={(e) => setQ(e.target.value)} />
        </div>
        <Select aria-label="Filter by status" className="sm:w-44" value={status} onChange={(e) => setStatus(e.target.value as MonitorStatus | "")}>
          <option value="">All statuses</option>
          {["OPERATIONAL", "DEGRADED", "DOWN", "PAUSED", "MAINTENANCE", "PENDING"].map((s) => <option key={s} value={s}>{s.toLowerCase()}</option>)}
        </Select>
        {tags.length > 0 && (
          <Select aria-label="Filter by tag" className="sm:w-40" value={tag} onChange={(e) => setTag(e.target.value)}>
            <option value="">All tags</option>
            {tags.map((t) => <option key={t} value={t}>{t}</option>)}
          </Select>
        )}
      </div>
      {error && <ErrorState message={errorMessage(error)} onRetry={() => refetch()} />}
      {isLoading && <div className="space-y-2">{Array.from({ length: 4 }).map((_, i) => <Skeleton key={i} className="h-14" />)}</div>}
      {data?.length === 0 && (
        <EmptyState icon={<Activity className="h-8 w-8" />} title="No monitors yet" description="Monitor an API, website, TCP port, certificate or cron job."
          action={canWrite && <Link href="/app/monitors/new"><Button>Create your first monitor</Button></Link>} />
      )}
      {!!data?.length && (
        <Table>
          <thead><tr><Th>Status</Th><Th>Name</Th><Th className="hidden md:table-cell">Type</Th><Th className="hidden md:table-cell">Interval</Th><Th>Response</Th><Th className="hidden lg:table-cell">Last check</Th><Th className="text-right">Actions</Th></tr></thead>
          <tbody>
            {filtered.length === 0 && <tr><Td colSpan={7} className="py-8 text-center text-muted-foreground">No monitors match your filters.</Td></tr>}
            {filtered.map((m) => (
              <tr key={m.id} className="hover:bg-muted/30">
                <Td><StatusBadge status={m.currentStatus} /></Td>
                <Td>
                  <Link href={`/app/monitors/${m.id}`} className="font-medium hover:underline">{m.name}</Link>
                  <p className="max-w-xs truncate text-xs text-muted-foreground">{m.targetUrl}</p>
                  {m.tags.length > 0 && <div className="mt-1 flex gap-1">{m.tags.map((t) => <Badge key={t}>{t}</Badge>)}</div>}
                </Td>
                <Td className="hidden md:table-cell">{m.monitorType}</Td>
                <Td className="hidden md:table-cell">{formatInterval(m.intervalSeconds)}</Td>
                <Td className="tabular-nums">{formatMs(m.lastResponseTimeMs)}</Td>
                <Td className="hidden text-muted-foreground lg:table-cell">{timeAgo(m.lastCheckedAt)}</Td>
                <Td className="text-right">
                  {canWrite && (
                    <div className="flex justify-end gap-1">
                      {m.monitorType !== "HEARTBEAT" && m.active && (
                        <Button variant="ghost" size="icon" aria-label={`Check ${m.name} now`} onClick={() => action.mutate({ id: m.id, op: "check" })}><RefreshCw className="h-4 w-4" /></Button>
                      )}
                      <Button variant="ghost" size="icon" aria-label={m.active ? `Pause ${m.name}` : `Resume ${m.name}`} onClick={() => action.mutate({ id: m.id, op: m.active ? "pause" : "resume" })}>
                        {m.active ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4" />}
                      </Button>
                    </div>
                  )}
                </Td>
              </tr>
            ))}
          </tbody>
        </Table>
      )}
    </>
  );
}
