"use client";

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ShieldAlert } from "lucide-react";
import { api, ApiError, errorMessage } from "@/lib/api";
import type { AdminUsage } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Dialog } from "@/components/ui/dialog";
import { Field, Input } from "@/components/ui/input";
import { Badge, EmptyState, ErrorState, PageHeader, Skeleton, Stat, Table, Td, Th } from "@/components/ui/misc";
import { formatDateTime } from "@/lib/format";
import { useToast } from "@/components/ui/toast";

type Pending =
  | { kind: "control"; key: "scheduling_paused" | "checks_paused"; value: boolean }
  | { kind: "org"; id: string; name: string; suspend: boolean };

const CONTROL_TEXT = {
  scheduling_paused: { label: "Scheduling", help: "When paused, no new check executions are created for any organization." },
  checks_paused: { label: "Check execution", help: "When paused, workers drop queued checks instead of sending requests to targets." },
} as const;

/** Platform operator console. The API answers 404 to non-operators, so this page reveals nothing to them. */
export default function AdminPage() {
  const qc = useQueryClient();
  const toast = useToast();
  const [pending, setPending] = useState<Pending | null>(null);
  const [reason, setReason] = useState("");
  const usage = useQuery({ queryKey: ["admin-usage"], queryFn: () => api<AdminUsage>("/admin/usage"), retry: false, refetchInterval: 30_000 });

  const act = useMutation({
    mutationFn: async (p: Pending) => {
      if (p.kind === "control") return api("/admin/controls", { method: "POST", body: { key: p.key, value: p.value, reason } });
      return api(`/admin/organizations/${p.id}/${p.suspend ? "suspend" : "unsuspend"}`, { method: "POST", body: { reason } });
    },
    onSuccess: () => {
      setPending(null);
      setReason("");
      toast({ title: "Change applied and recorded in the platform audit log", tone: "success" });
      qc.invalidateQueries({ queryKey: ["admin-usage"] });
    },
  });

  if (usage.error instanceof ApiError && (usage.error.status === 404 || usage.error.status === 403)) {
    return <EmptyState title="Not available" description="This page is only for platform operators." />;
  }
  if (usage.error) return <ErrorState message={errorMessage(usage.error)} onRetry={() => usage.refetch()} />;
  const d = usage.data;

  return (
    <div>
      <PageHeader title="Platform" description="Operator controls. Every action requires a reason and is written to the platform audit log." />
      {!d ? <Skeleton className="h-40" /> : (
        <div className="space-y-6">
          <div className="grid gap-4 sm:grid-cols-3">
            <Stat label="Active monitors" value={d.activeMonitors.toLocaleString()} />
            <Stat label="Checks, last hour" value={d.checksLastHour.toLocaleString()} />
            <Stat label="Kill switches" value={d.controls.scheduling_paused || d.controls.checks_paused ? "Engaged" : "Off"} tone={d.controls.scheduling_paused || d.controls.checks_paused ? "danger" : "success"} />
          </div>

          <Card>
            <CardHeader>
              <CardTitle className="flex items-center gap-2"><ShieldAlert className="h-4 w-4" />Emergency controls</CardTitle>
              <CardDescription>Use during abuse or an incident. Takes effect on all roles within a few seconds.</CardDescription>
            </CardHeader>
            <CardContent className="space-y-3">
              {(Object.keys(CONTROL_TEXT) as (keyof typeof CONTROL_TEXT)[]).map((k) => (
                <div key={k} className="flex flex-col gap-2 rounded-md border border-border p-3 sm:flex-row sm:items-center sm:justify-between">
                  <div>
                    <p className="font-medium">{CONTROL_TEXT[k].label} <Badge tone={d.controls[k] ? "danger" : "success"}>{d.controls[k] ? "paused" : "running"}</Badge></p>
                    <p className="text-sm text-muted-foreground">{CONTROL_TEXT[k].help}</p>
                  </div>
                  <Button variant={d.controls[k] ? "default" : "destructive"} onClick={() => setPending({ kind: "control", key: k, value: !d.controls[k] })}>
                    {d.controls[k] ? "Resume" : "Pause"}
                  </Button>
                </div>
              ))}
            </CardContent>
          </Card>

          <Card>
            <CardHeader><CardTitle>Busiest organizations</CardTitle><CardDescription>By checks in the last hour.</CardDescription></CardHeader>
            <CardContent>
              <Table>
                <thead><tr><Th>Organization</Th><Th>Plan</Th><Th>Monitors</Th><Th>Checks/h</Th><Th /></tr></thead>
                <tbody>
                  {d.topOrganizations.map((o) => (
                    <tr key={o.id}>
                      <Td>{o.name} {o.suspended_at && <Badge tone="danger">suspended</Badge>}</Td>
                      <Td>{o.plan}</Td>
                      <Td className="tabular-nums">{o.active_monitors}</Td>
                      <Td className="tabular-nums">{o.checks_last_hour}</Td>
                      <Td className="text-right">
                        <Button size="sm" variant="outline" onClick={() => setPending({ kind: "org", id: o.id, name: o.name, suspend: !o.suspended_at })}>
                          {o.suspended_at ? "Unsuspend" : "Suspend"}
                        </Button>
                      </Td>
                    </tr>
                  ))}
                </tbody>
              </Table>
            </CardContent>
          </Card>

          <div className="grid gap-6 lg:grid-cols-2">
            <Card>
              <CardHeader><CardTitle>Most-checked destinations</CardTitle><CardDescription>Watch for one host being targeted by many accounts.</CardDescription></CardHeader>
              <CardContent>
                <Table>
                  <thead><tr><Th>Host</Th><Th>Monitors</Th><Th>Orgs</Th><Th>Req/h</Th></tr></thead>
                  <tbody>
                    {d.topDestinations.map((t) => (
                      <tr key={t.target_host}><Td className="font-mono text-xs">{t.target_host}</Td><Td>{t.monitors}</Td><Td>{t.organizations}</Td><Td className="tabular-nums">{t.requests_per_hour}</Td></tr>
                    ))}
                  </tbody>
                </Table>
              </CardContent>
            </Card>
            <Card>
              <CardHeader><CardTitle>Recent operator actions</CardTitle></CardHeader>
              <CardContent className="space-y-2 text-sm">
                {d.recentActions.length === 0 && <p className="text-muted-foreground">None yet.</p>}
                {d.recentActions.map((a, i) => (
                  <div key={i} className="border-b border-border pb-2 last:border-0">
                    <p><span className="font-medium">{a.action}</span> <span className="text-muted-foreground">by {a.admin_email}</span></p>
                    <p className="text-xs text-muted-foreground">{formatDateTime(a.created_at)}{a.reason ? ` — ${a.reason}` : ""}</p>
                  </div>
                ))}
              </CardContent>
            </Card>
          </div>
        </div>
      )}

      <Dialog
        open={pending !== null}
        onClose={() => setPending(null)}
        title={pending?.kind === "control" ? `${pending.value ? "Pause" : "Resume"} ${CONTROL_TEXT[pending.key].label.toLowerCase()}?` : pending ? `${pending.suspend ? "Suspend" : "Unsuspend"} ${pending.name}?` : ""}
        footer={
          <>
            <Button variant="ghost" onClick={() => setPending(null)}>Cancel</Button>
            <Button variant="destructive" loading={act.isPending} disabled={reason.trim().length < 3} onClick={() => pending && act.mutate(pending)}>Confirm</Button>
          </>
        }
      >
        <Field label="Reason (recorded in the audit log)" htmlFor="admin-reason">
          <Input id="admin-reason" value={reason} onChange={(e) => setReason(e.target.value)} autoFocus />
        </Field>
        {act.error && <p role="alert" className="mt-2 text-sm text-destructive">{errorMessage(act.error)}</p>}
      </Dialog>
    </div>
  );
}
