"use client";

import Link from "next/link";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Plus, Siren } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useOrg } from "@/lib/org";
import type { Incident, Page } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Field, Input, Select, Textarea } from "@/components/ui/input";
import { Dialog } from "@/components/ui/dialog";
import { EmptyState, ErrorState, PageHeader, Skeleton, Table, Td, Th } from "@/components/ui/misc";
import { IncidentStatusBadge, SeverityBadge } from "@/components/status";
import { formatDateTime, formatDuration } from "@/lib/format";

export default function IncidentsPage() {
  const { orgId, can } = useOrg();
  const qc = useQueryClient();
  const [status, setStatus] = useState("");
  const [severity, setSeverity] = useState("");
  const [page, setPage] = useState(0);
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState({ title: "", description: "", severity: "MAJOR" });
  const params = new URLSearchParams({ page: String(page), size: "20" });
  if (status === "ACTIVE") params.set("active", "true");
  else if (status) params.set("status", status);
  if (severity) params.set("severity", severity);
  const { data, isLoading, error, refetch } = useQuery({
    queryKey: ["incidents", orgId, status, severity, page],
    queryFn: () => api<Page<Incident>>(`/organizations/${orgId}/incidents?${params}`),
  });
  const create = useMutation({
    mutationFn: () => api<Incident>(`/organizations/${orgId}/incidents`, { method: "POST", body: form }),
    onSuccess: () => {
      setOpen(false);
      setForm({ title: "", description: "", severity: "MAJOR" });
      qc.invalidateQueries({ queryKey: ["incidents", orgId] });
    },
  });

  return (
    <>
      <PageHeader title="Incidents" description="Opened automatically when monitors fail, or declared manually."
        actions={can("DEVELOPER") && <Button onClick={() => setOpen(true)}><Plus className="h-4 w-4" />Declare incident</Button>} />
      <div className="mb-4 flex flex-wrap gap-2">
        <Select aria-label="Filter by status" className="w-44" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0); }}>
          <option value="">All incidents</option><option value="ACTIVE">Active</option><option value="OPEN">Open</option>
          <option value="ACKNOWLEDGED">Acknowledged</option><option value="RESOLVED">Resolved</option>
        </Select>
        <Select aria-label="Filter by severity" className="w-44" value={severity} onChange={(e) => { setSeverity(e.target.value); setPage(0); }}>
          <option value="">All severities</option>{["CRITICAL", "MAJOR", "WARNING", "INFORMATIONAL"].map((s) => <option key={s} value={s}>{s.toLowerCase()}</option>)}
        </Select>
      </div>
      {error && <ErrorState message={errorMessage(error)} onRetry={() => refetch()} />}
      {isLoading && <Skeleton className="h-64" />}
      {data && data.totalItems === 0 && <EmptyState icon={<Siren className="h-8 w-8" />} title="No incidents" description="When a monitor crosses its failure threshold, an incident appears here." />}
      {data && data.totalItems > 0 && (
        <>
          <Table>
            <thead><tr><Th>Incident</Th><Th>Severity</Th><Th>Status</Th><Th className="hidden md:table-cell">Started</Th><Th>Duration</Th><Th className="hidden lg:table-cell">Assignee</Th></tr></thead>
            <tbody>
              {data.items.map((i) => (
                <tr key={i.id} className="hover:bg-muted/30">
                  <Td><Link href={`/app/incidents/${i.id}`} className="font-medium hover:underline">{i.title}</Link>{i.monitorName && <p className="text-xs text-muted-foreground">{i.monitorName}</p>}</Td>
                  <Td><SeverityBadge severity={i.severity} /></Td>
                  <Td><IncidentStatusBadge status={i.status} /></Td>
                  <Td className="hidden whitespace-nowrap text-muted-foreground md:table-cell">{formatDateTime(i.startedAt)}</Td>
                  <Td className="tabular-nums">{formatDuration(i.durationSeconds)}</Td>
                  <Td className="hidden lg:table-cell">{i.assignedToName ?? "—"}</Td>
                </tr>
              ))}
            </tbody>
          </Table>
          <div className="mt-4 flex items-center justify-between text-sm text-muted-foreground">
            <span>{data.totalItems} incidents</span>
            <div className="flex gap-2">
              <Button variant="outline" size="sm" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</Button>
              <Button variant="outline" size="sm" disabled={page + 1 >= data.totalPages} onClick={() => setPage(page + 1)}>Next</Button>
            </div>
          </div>
        </>
      )}
      <Dialog open={open} onClose={() => setOpen(false)} title="Declare an incident"
        footer={<><Button variant="outline" onClick={() => setOpen(false)}>Cancel</Button><Button loading={create.isPending} disabled={!form.title.trim()} onClick={() => create.mutate()}>Declare</Button></>}>
        <div className="space-y-3">
          <Field label="Title" htmlFor="it"><Input id="it" value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} /></Field>
          <Field label="Severity" htmlFor="is">
            <Select id="is" value={form.severity} onChange={(e) => setForm({ ...form, severity: e.target.value })}>
              {["CRITICAL", "MAJOR", "WARNING", "INFORMATIONAL"].map((s) => <option key={s} value={s}>{s.toLowerCase()}</option>)}
            </Select>
          </Field>
          <Field label="Description" htmlFor="id"><Textarea id="id" value={form.description} onChange={(e) => setForm({ ...form, description: e.target.value })} /></Field>
          {create.error && <p className="text-sm text-destructive">{errorMessage(create.error)}</p>}
        </div>
      </Dialog>
    </>
  );
}
