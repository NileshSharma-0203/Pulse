"use client";

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Plus, Trash2, Wrench } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useOrg } from "@/lib/org";
import type { MaintenanceWindow, Monitor } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Field, Input, Select, Textarea } from "@/components/ui/input";
import { Dialog } from "@/components/ui/dialog";
import { Badge, EmptyState, PageHeader, Table, Td, Th } from "@/components/ui/misc";
import { formatDateTime } from "@/lib/format";

function localInput(d: Date) {
  const off = d.getTimezoneOffset() * 60000;
  return new Date(d.getTime() - off).toISOString().slice(0, 16);
}

export default function MaintenancePage() {
  const { orgId, can } = useOrg();
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const now = new Date();
  const [form, setForm] = useState({ title: "", description: "", startsAt: localInput(new Date(now.getTime() + 3600e3)), endsAt: localInput(new Date(now.getTime() + 7200e3)), frequency: "", monitorIds: [] as string[] });
  const { data = [] } = useQuery({ queryKey: ["maintenance", orgId], queryFn: () => api<MaintenanceWindow[]>(`/organizations/${orgId}/maintenance-windows`) });
  const { data: monitors = [] } = useQuery({ queryKey: ["monitors", orgId], queryFn: () => api<Monitor[]>(`/organizations/${orgId}/monitors`) });
  const create = useMutation({
    mutationFn: () => api(`/organizations/${orgId}/maintenance-windows`, { method: "POST", body: {
      title: form.title, description: form.description, startsAt: new Date(form.startsAt).toISOString(), endsAt: new Date(form.endsAt).toISOString(),
      frequency: form.frequency || null, monitorIds: form.monitorIds, excludeFromUptime: true } }),
    onSuccess: () => { setOpen(false); qc.invalidateQueries({ queryKey: ["maintenance", orgId] }); },
  });
  const remove = useMutation({ mutationFn: (id: string) => api(`/organizations/${orgId}/maintenance-windows/${id}`, { method: "DELETE" }), onSuccess: () => qc.invalidateQueries({ queryKey: ["maintenance", orgId] }) });
  const names = Object.fromEntries(monitors.map((m) => [m.id, m.name]));

  return (
    <>
      <PageHeader title="Maintenance windows" description="Checks keep running but incidents and alerts are suppressed, and the time is excluded from uptime."
        actions={can("DEVELOPER") && <Button onClick={() => setOpen(true)}><Plus className="h-4 w-4" />Schedule maintenance</Button>} />
      {data.length === 0 ? <EmptyState icon={<Wrench className="h-8 w-8" />} title="No maintenance scheduled" /> : (
        <Table>
          <thead><tr><Th>Title</Th><Th>Status</Th><Th>Window</Th><Th className="hidden md:table-cell">Monitors</Th><Th /></tr></thead>
          <tbody>
            {data.map((w) => (
              <tr key={w.id}>
                <Td className="font-medium">{w.title}{w.frequency && <Badge className="ml-2">{w.frequency.toLowerCase()}</Badge>}</Td>
                <Td><Badge tone={w.status === "IN_PROGRESS" ? "info" : w.status === "SCHEDULED" ? "warning" : "neutral"}>{w.status.toLowerCase().replace("_", " ")}</Badge></Td>
                <Td className="whitespace-nowrap text-muted-foreground">{formatDateTime(w.startsAt)} → {formatDateTime(w.endsAt)}</Td>
                <Td className="hidden text-muted-foreground md:table-cell">{w.monitorIds.map((id) => names[id] ?? "?").join(", ")}</Td>
                <Td className="text-right">{can("DEVELOPER") && <Button variant="ghost" size="icon" aria-label="Delete" onClick={() => remove.mutate(w.id)}><Trash2 className="h-4 w-4" /></Button>}</Td>
              </tr>
            ))}
          </tbody>
        </Table>
      )}
      <Dialog open={open} onClose={() => setOpen(false)} title="Schedule maintenance"
        footer={<><Button variant="outline" onClick={() => setOpen(false)}>Cancel</Button><Button loading={create.isPending} disabled={!form.title || !form.monitorIds.length} onClick={() => create.mutate()}>Schedule</Button></>}>
        <div className="space-y-3">
          <Field label="Title" htmlFor="mw-t"><Input id="mw-t" value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} /></Field>
          <Field label="Description" htmlFor="mw-d"><Textarea id="mw-d" value={form.description} onChange={(e) => setForm({ ...form, description: e.target.value })} /></Field>
          <div className="grid grid-cols-2 gap-3">
            <Field label="Starts" htmlFor="mw-s"><Input id="mw-s" type="datetime-local" value={form.startsAt} onChange={(e) => setForm({ ...form, startsAt: e.target.value })} /></Field>
            <Field label="Ends" htmlFor="mw-e"><Input id="mw-e" type="datetime-local" value={form.endsAt} onChange={(e) => setForm({ ...form, endsAt: e.target.value })} /></Field>
          </div>
          <Field label="Repeat" htmlFor="mw-r"><Select id="mw-r" value={form.frequency} onChange={(e) => setForm({ ...form, frequency: e.target.value })}><option value="">Does not repeat</option><option value="DAILY">Daily</option><option value="WEEKLY">Weekly</option></Select></Field>
          <fieldset><legend className="mb-1.5 text-sm font-medium">Monitors</legend>
            <div className="max-h-40 space-y-1 overflow-y-auto">
              {monitors.map((m) => (
                <label key={m.id} className="flex items-center gap-2 text-sm">
                  <input type="checkbox" checked={form.monitorIds.includes(m.id)} onChange={(e) => setForm({ ...form, monitorIds: e.target.checked ? [...form.monitorIds, m.id] : form.monitorIds.filter((x) => x !== m.id) })} />{m.name}
                </label>
              ))}
            </div>
          </fieldset>
          {create.error && <p className="text-sm text-destructive">{errorMessage(create.error)}</p>}
        </div>
      </Dialog>
    </>
  );
}
