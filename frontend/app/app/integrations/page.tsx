"use client";

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Plug, Plus, Send, Trash2 } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useOrg } from "@/lib/org";
import type { Channel, Delivery, Page } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, Input, Select, Switch } from "@/components/ui/input";
import { Dialog } from "@/components/ui/dialog";
import { Badge, EmptyState, PageHeader, Table, Td, Th } from "@/components/ui/misc";
import { formatDateTime, humanize } from "@/lib/format";
import { useToast } from "@/components/ui/toast";

type ChannelType = Channel["channelType"];

export default function IntegrationsPage() {
  const { orgId, can, org } = useOrg();
  const qc = useQueryClient();
  const toast = useToast();
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState<{ channelType: ChannelType; channelName: string; target: string; secret: string }>({ channelType: "EMAIL", channelName: "", target: "", secret: "" });
  const channels = useQuery({ queryKey: ["channels", orgId], queryFn: () => api<Channel[]>(`/organizations/${orgId}/notification-channels`) });
  const deliveries = useQuery({ queryKey: ["deliveries", orgId], queryFn: () => api<Page<Delivery>>(`/organizations/${orgId}/notification-deliveries?size=25`), refetchInterval: 15_000 });
  const allowed = org?.limits.channelTypes ?? [];
  const config = () => form.channelType === "EMAIL" ? { recipients: form.target } : form.channelType === "WEBHOOK" ? { url: form.target, secret: form.secret } : { webhookUrl: form.target };

  const create = useMutation({
    mutationFn: () => api(`/organizations/${orgId}/notification-channels`, { method: "POST", body: { channelType: form.channelType, channelName: form.channelName, config: config() } }),
    onSuccess: () => { setOpen(false); setForm({ channelType: "EMAIL", channelName: "", target: "", secret: "" }); qc.invalidateQueries({ queryKey: ["channels", orgId] }); },
  });
  const toggle = useMutation({
    mutationFn: (c: Channel) => api(`/organizations/${orgId}/notification-channels/${c.id}`, { method: "PATCH", body: { active: !c.active } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["channels", orgId] }),
  });
  const remove = useMutation({ mutationFn: (id: string) => api(`/organizations/${orgId}/notification-channels/${id}`, { method: "DELETE" }), onSuccess: () => qc.invalidateQueries({ queryKey: ["channels", orgId] }) });
  const test = useMutation({
    mutationFn: (id: string) => api(`/organizations/${orgId}/notification-channels/${id}/test`, { method: "POST" }),
    onSuccess: () => { toast({ title: "Test notification queued", description: "Check delivery history below.", tone: "success" }); setTimeout(() => qc.invalidateQueries({ queryKey: ["deliveries", orgId] }), 2000); },
  });
  const canManage = can("ADMIN");
  const placeholder = { EMAIL: "ops@example.com, oncall@example.com", SLACK: "https://hooks.slack.com/services/…", DISCORD: "https://discord.com/api/webhooks/…", WEBHOOK: "https://example.com/pulse-hook" }[form.channelType];

  return (
    <>
      <PageHeader title="Integrations" description="Where Pulse sends alerts. In-app notifications are always on."
        actions={canManage && <Button onClick={() => setOpen(true)}><Plus className="h-4 w-4" />Add channel</Button>} />
      {channels.data?.length === 0 && <EmptyState icon={<Plug className="h-8 w-8" />} title="No notification channels" description="Add email, Slack, Discord or a webhook to get alerted." />}
      <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
        {channels.data?.map((c) => (
          <Card key={c.id}>
            <CardHeader className="flex-row items-start justify-between">
              <div><CardTitle>{c.channelName}</CardTitle><p className="text-xs text-muted-foreground">{humanize(c.channelType)} · {c.configPreview}</p></div>
              {canManage && <Switch checked={c.active} onChange={() => toggle.mutate(c)} label={`${c.active ? "Disable" : "Enable"} ${c.channelName}`} />}
            </CardHeader>
            {canManage && (
              <CardContent className="flex gap-2">
                <Button size="sm" variant="outline" onClick={() => test.mutate(c.id)}><Send className="h-3.5 w-3.5" />Send test</Button>
                <Button size="sm" variant="ghost" aria-label="Delete channel" onClick={() => confirm(`Delete ${c.channelName}?`) && remove.mutate(c.id)}><Trash2 className="h-4 w-4 text-destructive" /></Button>
              </CardContent>
            )}
          </Card>
        ))}
      </div>
      <h2 className="mb-3 mt-10 text-lg font-semibold">Delivery history</h2>
      <Table>
        <thead><tr><Th>Time</Th><Th>Event</Th><Th>Channel</Th><Th>Status</Th><Th className="hidden md:table-cell">Attempts</Th><Th className="hidden lg:table-cell">Error</Th></tr></thead>
        <tbody>
          {deliveries.data?.items.length === 0 && <tr><Td colSpan={6} className="py-6 text-center text-muted-foreground">No notifications sent yet.</Td></tr>}
          {deliveries.data?.items.map((d) => (
            <tr key={d.id}>
              <Td className="whitespace-nowrap text-muted-foreground">{formatDateTime(d.createdAt)}</Td>
              <Td>{humanize(d.eventType)}</Td>
              <Td>{d.channelName}</Td>
              <Td><Badge tone={d.status === "DELIVERED" ? "success" : d.status === "FAILED" ? "danger" : d.status === "RETRYING" ? "warning" : "neutral"}>{d.status.toLowerCase()}</Badge></Td>
              <Td className="hidden md:table-cell">{d.attemptCount}</Td>
              <Td className="hidden max-w-xs truncate text-xs text-muted-foreground lg:table-cell">{d.error}</Td>
            </tr>
          ))}
        </tbody>
      </Table>
      <Dialog open={open} onClose={() => setOpen(false)} title="Add notification channel"
        footer={<><Button variant="outline" onClick={() => setOpen(false)}>Cancel</Button><Button loading={create.isPending} disabled={!form.channelName || !form.target} onClick={() => create.mutate()}>Add channel</Button></>}>
        <div className="space-y-3">
          <Field label="Type" htmlFor="ch-type">
            <Select id="ch-type" value={form.channelType} onChange={(e) => setForm({ ...form, channelType: e.target.value as ChannelType })}>
              {(["EMAIL", "SLACK", "DISCORD", "WEBHOOK"] as const).map((t) => <option key={t} value={t} disabled={!allowed.includes(t)}>{humanize(t)}{!allowed.includes(t) ? " (upgrade)" : ""}</option>)}
            </Select>
          </Field>
          <Field label="Name" htmlFor="ch-name"><Input id="ch-name" placeholder="On-call team" value={form.channelName} onChange={(e) => setForm({ ...form, channelName: e.target.value })} /></Field>
          <Field label={form.channelType === "EMAIL" ? "Recipients" : "Webhook URL"} htmlFor="ch-target" hint="Stored encrypted."><Input id="ch-target" placeholder={placeholder} value={form.target} onChange={(e) => setForm({ ...form, target: e.target.value })} /></Field>
          {form.channelType === "WEBHOOK" && (
            <Field label="Signing secret (optional)" htmlFor="ch-secret" hint="We send X-Pulse-Signature: sha256=HMAC(secret, timestamp + '.' + body)."><Input id="ch-secret" type="password" value={form.secret} onChange={(e) => setForm({ ...form, secret: e.target.value })} /></Field>
          )}
          {create.error && <p className="text-sm text-destructive">{errorMessage(create.error)}</p>}
        </div>
      </Dialog>
    </>
  );
}
