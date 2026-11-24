"use client";

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ExternalLink, Globe, Plus, Trash2 } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useOrg } from "@/lib/org";
import type { Monitor, StatusPageConfig } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, Input, Select, Switch, Textarea, Label } from "@/components/ui/input";
import { Dialog } from "@/components/ui/dialog";
import { EmptyState, PageHeader, Skeleton } from "@/components/ui/misc";
import { useToast } from "@/components/ui/toast";

type Draft = {
  id?: string; name: string; slug: string; customDomain: string; description: string; announcement: string;
  accentColor: string; logoUrl: string; websiteUrl: string; isPublic: boolean;
  components: { monitorId: string; name: string; description: string }[];
};

const empty: Draft = { name: "", slug: "", customDomain: "", description: "", announcement: "", accentColor: "", logoUrl: "", websiteUrl: "", isPublic: true, components: [] };

export default function StatusPagesPage() {
  const { orgId, can, org } = useOrg();
  const qc = useQueryClient();
  const toast = useToast();
  const [draft, setDraft] = useState<Draft | null>(null);
  const { data, isLoading } = useQuery({ queryKey: ["status-pages", orgId], queryFn: () => api<StatusPageConfig[]>(`/organizations/${orgId}/status-pages`) });
  const { data: monitors = [] } = useQuery({ queryKey: ["monitors", orgId], queryFn: () => api<Monitor[]>(`/organizations/${orgId}/monitors`) });

  const save = useMutation({
    mutationFn: (d: Draft) => {
      const body = {
        name: d.name, slug: d.slug || undefined, customDomain: d.customDomain, description: d.description, announcement: d.announcement,
        isPublic: d.isPublic, branding: { accentColor: d.accentColor, logoUrl: d.logoUrl, websiteUrl: d.websiteUrl },
        components: d.components.filter((c) => c.monitorId && c.name),
      };
      return d.id ? api(`/organizations/${orgId}/status-pages/${d.id}`, { method: "PATCH", body }) : api(`/organizations/${orgId}/status-pages`, { method: "POST", body });
    },
    onSuccess: () => { setDraft(null); qc.invalidateQueries({ queryKey: ["status-pages", orgId] }); toast({ title: "Status page saved", tone: "success" }); },
  });
  const remove = useMutation({
    mutationFn: (id: string) => api(`/organizations/${orgId}/status-pages/${id}`, { method: "DELETE" }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["status-pages", orgId] }),
  });

  const edit = (p: StatusPageConfig) => setDraft({
    id: p.id, name: p.name, slug: p.slug, customDomain: p.customDomain ?? "", description: p.description ?? "", announcement: p.announcement ?? "",
    accentColor: p.branding.accentColor ?? "", logoUrl: p.branding.logoUrl ?? "", websiteUrl: p.branding.websiteUrl ?? "", isPublic: p.isPublic,
    components: p.components.map((c) => ({ monitorId: c.monitorId, name: c.name, description: c.description ?? "" })),
  });
  const canManage = can("ADMIN");

  return (
    <>
      <PageHeader title="Status pages" description={`Share live availability with your users. ${org?.limits.maxStatusPages} allowed on your plan.`}
        actions={canManage && <Button onClick={() => setDraft({ ...empty })}><Plus className="h-4 w-4" />New status page</Button>} />
      {isLoading && <Skeleton className="h-40" />}
      {data?.length === 0 && <EmptyState icon={<Globe className="h-8 w-8" />} title="No status pages" description="Create a public page that shows component status, uptime history and incidents." />}
      <div className="grid gap-4 md:grid-cols-2">
        {data?.map((p) => (
          <Card key={p.id}>
            <CardHeader className="flex-row items-start justify-between">
              <div><CardTitle>{p.name}</CardTitle><p className="text-sm text-muted-foreground">/status/{p.slug}{p.customDomain ? ` · ${p.customDomain}` : ""}</p></div>
              <a href={`/status/${p.slug}`} target="_blank" rel="noreferrer" className="text-primary" aria-label={`Open ${p.name}`}><ExternalLink className="h-4 w-4" /></a>
            </CardHeader>
            <CardContent>
              <p className="text-sm text-muted-foreground">{p.components.length} component{p.components.length === 1 ? "" : "s"} · {p.isPublic ? "public" : "private"}</p>
              {canManage && (
                <div className="mt-3 flex gap-2">
                  <Button size="sm" variant="outline" onClick={() => edit(p)}>Edit</Button>
                  <Button size="sm" variant="ghost" aria-label="Delete" onClick={() => confirm(`Delete ${p.name}?`) && remove.mutate(p.id)}><Trash2 className="h-4 w-4 text-destructive" /></Button>
                </div>
              )}
            </CardContent>
          </Card>
        ))}
      </div>

      <Dialog open={!!draft} onClose={() => setDraft(null)} title={draft?.id ? "Edit status page" : "New status page"}
        footer={<><Button variant="outline" onClick={() => setDraft(null)}>Cancel</Button><Button loading={save.isPending} disabled={!draft?.name} onClick={() => draft && save.mutate(draft)}>Save</Button></>}>
        {draft && (
          <div className="max-h-[60vh] space-y-3 overflow-y-auto pr-1">
            <Field label="Name" htmlFor="sp-name"><Input id="sp-name" value={draft.name} onChange={(e) => setDraft({ ...draft, name: e.target.value })} /></Field>
            <Field label="Slug" htmlFor="sp-slug" hint="Lowercase letters, digits and dashes. Leave blank to generate."><Input id="sp-slug" value={draft.slug} onChange={(e) => setDraft({ ...draft, slug: e.target.value.toLowerCase() })} /></Field>
            <Field label="Custom domain" htmlFor="sp-domain" hint="Point a CNAME at your Pulse host, e.g. status.example.com"><Input id="sp-domain" value={draft.customDomain} onChange={(e) => setDraft({ ...draft, customDomain: e.target.value })} /></Field>
            <Field label="Description" htmlFor="sp-desc"><Textarea id="sp-desc" value={draft.description} onChange={(e) => setDraft({ ...draft, description: e.target.value })} /></Field>
            <Field label="Announcement banner" htmlFor="sp-ann"><Input id="sp-ann" value={draft.announcement} onChange={(e) => setDraft({ ...draft, announcement: e.target.value })} /></Field>
            <div className="grid grid-cols-2 gap-3">
              <Field label="Accent color" htmlFor="sp-color"><Input id="sp-color" placeholder="#4f46e5" value={draft.accentColor} onChange={(e) => setDraft({ ...draft, accentColor: e.target.value })} /></Field>
              <Field label="Logo URL (https)" htmlFor="sp-logo"><Input id="sp-logo" value={draft.logoUrl} onChange={(e) => setDraft({ ...draft, logoUrl: e.target.value })} /></Field>
            </div>
            <Field label="Website URL" htmlFor="sp-web"><Input id="sp-web" value={draft.websiteUrl} onChange={(e) => setDraft({ ...draft, websiteUrl: e.target.value })} /></Field>
            <div className="flex items-center gap-3"><Switch id="sp-public" checked={draft.isPublic} onChange={(v) => setDraft({ ...draft, isPublic: v })} label="Public" /><Label htmlFor="sp-public">Publicly visible</Label></div>
            <div>
              <div className="mb-2 flex items-center justify-between"><Label>Components</Label>
                <Button type="button" size="sm" variant="outline" onClick={() => setDraft({ ...draft, components: [...draft.components, { monitorId: monitors[0]?.id ?? "", name: "", description: "" }] })}><Plus className="h-3.5 w-3.5" />Add</Button>
              </div>
              {draft.components.map((c, i) => (
                <div key={i} className="mb-2 grid grid-cols-[1fr_1fr_auto] gap-2">
                  <Input aria-label="Component name" placeholder="Public API" value={c.name} onChange={(e) => { const cs = [...draft.components]; cs[i] = { ...c, name: e.target.value }; setDraft({ ...draft, components: cs }); }} />
                  <Select aria-label="Monitor" value={c.monitorId} onChange={(e) => { const cs = [...draft.components]; cs[i] = { ...c, monitorId: e.target.value }; setDraft({ ...draft, components: cs }); }}>
                    {monitors.map((m) => <option key={m.id} value={m.id}>{m.name}</option>)}
                  </Select>
                  <Button type="button" variant="ghost" size="icon" aria-label="Remove component" onClick={() => setDraft({ ...draft, components: draft.components.filter((_, j) => j !== i) })}><Trash2 className="h-4 w-4" /></Button>
                </div>
              ))}
            </div>
            {save.error && <p className="text-sm text-destructive">{errorMessage(save.error)}</p>}
          </div>
        )}
      </Dialog>
    </>
  );
}
