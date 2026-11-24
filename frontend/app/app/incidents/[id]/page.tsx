"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, errorMessage } from "@/lib/api";
import { useOrg } from "@/lib/org";
import type { Incident, Member } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Label, Select, Textarea } from "@/components/ui/input";
import { ErrorState, Skeleton } from "@/components/ui/misc";
import { IncidentStatusBadge, SeverityBadge } from "@/components/status";
import { formatDateTime, formatDuration, humanize } from "@/lib/format";
import { useToast } from "@/components/ui/toast";

export default function IncidentDetail() {
  const { id } = useParams<{ id: string }>();
  const { orgId, can } = useOrg();
  const qc = useQueryClient();
  const toast = useToast();
  const [note, setNote] = useState("");
  const base = `/organizations/${orgId}/incidents/${id}`;
  const { data: i, error, refetch } = useQuery({ queryKey: ["incident", orgId, id], queryFn: () => api<Incident>(base) });
  const { data: members = [] } = useQuery({ queryKey: ["members", orgId], queryFn: () => api<Member[]>(`/organizations/${orgId}/members`) });
  const mutate = useMutation({
    mutationFn: ({ path, body, method = "POST" }: { path: string; body?: unknown; method?: string }) => api<Incident>(`${base}${path}`, { method, body }),
    onSuccess: (data) => {
      qc.setQueryData(["incident", orgId, id], data);
      qc.invalidateQueries({ queryKey: ["incidents", orgId] });
    },
    onError: (e) => toast({ title: "Update failed", description: errorMessage(e), tone: "error" }),
  });

  if (error) return <ErrorState message={errorMessage(error)} onRetry={() => refetch()} />;
  if (!i) return <Skeleton className="h-96" />;
  const canWrite = can("DEVELOPER");

  return (
    <div className="mx-auto max-w-5xl">
      <Link href="/app/incidents" className="text-sm text-muted-foreground hover:text-foreground">← Incidents</Link>
      <div className="mt-1 flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">{i.title}</h1>
          <div className="mt-2 flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
            <SeverityBadge severity={i.severity} /><IncidentStatusBadge status={i.status} />
            <span>Started {formatDateTime(i.startedAt)}</span><span>· {formatDuration(i.durationSeconds)}</span>
            {i.monitorId && <Link href={`/app/monitors/${i.monitorId}`} className="text-primary">{i.monitorName}</Link>}
          </div>
        </div>
        {canWrite && i.status !== "RESOLVED" && (
          <div className="flex gap-2">
            {i.status === "OPEN" && <Button variant="outline" onClick={() => mutate.mutate({ path: "/acknowledge" })}>Acknowledge</Button>}
            <Button onClick={() => mutate.mutate({ path: "/resolve", body: {} })}>Resolve</Button>
          </div>
        )}
      </div>
      <div className="mt-6 grid gap-6 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <CardHeader><CardTitle>Timeline</CardTitle></CardHeader>
          <CardContent>
            {i.description && <p className="mb-4 whitespace-pre-wrap rounded-md bg-muted p-3 text-sm">{i.description}</p>}
            <ol className="relative space-y-4 border-l border-border pl-5">
              {i.timeline?.map((e) => (
                <li key={e.id} className="relative">
                  <span className="absolute -left-[25px] top-1.5 h-2.5 w-2.5 rounded-full bg-primary" aria-hidden />
                  <p className="text-sm font-medium">{humanize(e.eventType)}{e.userName && <span className="font-normal text-muted-foreground"> by {e.userName}</span>}</p>
                  {e.description && <p className="mt-0.5 whitespace-pre-wrap text-sm text-muted-foreground">{e.description}</p>}
                  <p className="mt-0.5 text-xs text-muted-foreground">{formatDateTime(e.createdAt)}</p>
                </li>
              ))}
            </ol>
            {canWrite && (
              <form className="mt-6 space-y-2" onSubmit={(e) => { e.preventDefault(); mutate.mutate({ path: "/notes", body: { note } }, { onSuccess: () => setNote("") }); }}>
                <Label htmlFor="note">Add a note</Label>
                <Textarea id="note" value={note} onChange={(e) => setNote(e.target.value)} placeholder="What did you find?" />
                <Button type="submit" size="sm" disabled={!note.trim()} loading={mutate.isPending}>Post note</Button>
              </form>
            )}
          </CardContent>
        </Card>
        <Card>
          <CardHeader><CardTitle>Details</CardTitle></CardHeader>
          <CardContent className="space-y-4 text-sm">
            <div>
              <Label htmlFor="assignee">Assignee</Label>
              <Select id="assignee" className="mt-1.5" disabled={!canWrite} value={i.assignedTo ?? ""}
                onChange={(e) => mutate.mutate({ path: "", method: "PATCH", body: e.target.value ? { assignedTo: e.target.value } : { unassign: true } })}>
                <option value="">Unassigned</option>
                {members.map((m) => <option key={m.userId} value={m.userId}>{m.fullName}</option>)}
              </Select>
            </div>
            <div>
              <Label htmlFor="sev">Severity</Label>
              <Select id="sev" className="mt-1.5" disabled={!canWrite} value={i.severity} onChange={(e) => mutate.mutate({ path: "", method: "PATCH", body: { severity: e.target.value } })}>
                {["CRITICAL", "MAJOR", "WARNING", "INFORMATIONAL"].map((s) => <option key={s} value={s}>{s.toLowerCase()}</option>)}
              </Select>
            </div>
            <dl className="grid grid-cols-2 gap-y-1.5">
              <dt className="text-muted-foreground">Acknowledged</dt><dd>{formatDateTime(i.acknowledgedAt)}</dd>
              <dt className="text-muted-foreground">Resolved</dt><dd>{formatDateTime(i.resolvedAt)}</dd>
              <dt className="text-muted-foreground">Type</dt><dd>{humanize(i.incidentType)}</dd>
            </dl>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
