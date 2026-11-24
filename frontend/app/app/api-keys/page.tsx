"use client";

import { API_DOCS_URL } from "@/lib/links";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { KeyRound, Plus } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useOrg } from "@/lib/org";
import type { ApiKey } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Field, Input, Select } from "@/components/ui/input";
import { Dialog } from "@/components/ui/dialog";
import { Badge, EmptyState, ErrorState, PageHeader, Table, Td, Th } from "@/components/ui/misc";
import { formatDateTime, timeAgo } from "@/lib/format";

export default function ApiKeysPage() {
  const { orgId, can, org } = useOrg();
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const [secret, setSecret] = useState<string | null>(null);
  const [form, setForm] = useState({ name: "", scopes: ["monitors:read"] as string[], expiresInDays: "" });
  const enabled = can("ADMIN") && !!org?.limits.apiAccess;
  const keys = useQuery({ queryKey: ["api-keys", orgId], queryFn: () => api<ApiKey[]>(`/organizations/${orgId}/api-keys`), enabled });
  const scopes = useQuery({ queryKey: ["scopes", orgId], queryFn: () => api<string[]>(`/organizations/${orgId}/api-keys/scopes`), enabled });
  const create = useMutation({
    mutationFn: () => api<{ secret: string }>(`/organizations/${orgId}/api-keys`, { method: "POST", body: { name: form.name, scopes: form.scopes, expiresInDays: form.expiresInDays ? Number(form.expiresInDays) : null } }),
    onSuccess: (r) => { setOpen(false); setSecret(r.secret); qc.invalidateQueries({ queryKey: ["api-keys", orgId] }); },
  });
  const revoke = useMutation({ mutationFn: (id: string) => api(`/organizations/${orgId}/api-keys/${id}`, { method: "DELETE" }), onSuccess: () => qc.invalidateQueries({ queryKey: ["api-keys", orgId] }) });
  const rotate = useMutation({ mutationFn: (id: string) => api<{ secret: string }>(`/organizations/${orgId}/api-keys/${id}/rotate`, { method: "POST" }), onSuccess: (r) => { setSecret(r.secret); qc.invalidateQueries({ queryKey: ["api-keys", orgId] }); } });

  if (!can("ADMIN")) return <ErrorState message="Only administrators can manage API keys." />;
  if (!org?.limits.apiAccess) return <><PageHeader title="API keys" /><EmptyState icon={<KeyRound className="h-8 w-8" />} title="API access requires Pro or Team" description="Upgrade to automate Pulse from CI/CD and scripts." /></>;

  return (
    <>
      <PageHeader title="API keys" description={<>Use with <code className="rounded bg-muted px-1">Authorization: Bearer pulse_…</code>. See the <a className="text-primary" href={API_DOCS_URL}>API reference</a>.</>}
        actions={<Button onClick={() => setOpen(true)}><Plus className="h-4 w-4" />Create key</Button>} />
      {secret && (
        <div className="mb-6 rounded-lg border border-success/40 bg-success/5 p-4" role="alert">
          <p className="text-sm font-medium">Copy your key now — it won&apos;t be shown again.</p>
          <div className="mt-2 flex gap-2"><code className="flex-1 overflow-x-auto rounded bg-muted px-3 py-2 text-xs">{secret}</code>
            <Button size="sm" variant="outline" onClick={() => navigator.clipboard.writeText(secret)}>Copy</Button><Button size="sm" variant="ghost" onClick={() => setSecret(null)}>Done</Button></div>
        </div>
      )}
      {keys.data?.length === 0 ? <EmptyState icon={<KeyRound className="h-8 w-8" />} title="No API keys" /> : (
        <Table>
          <thead><tr><Th>Name</Th><Th>Key</Th><Th className="hidden md:table-cell">Scopes</Th><Th className="hidden md:table-cell">Last used</Th><Th className="hidden lg:table-cell">Expires</Th><Th /></tr></thead>
          <tbody>
            {keys.data?.map((k) => (
              <tr key={k.id} className={k.revokedAt ? "opacity-50" : ""}>
                <Td className="font-medium">{k.name}{k.revokedAt && <Badge className="ml-2" tone="danger">revoked</Badge>}</Td>
                <Td><code className="text-xs">pulse_{k.keyPrefix}_…</code></Td>
                <Td className="hidden md:table-cell"><div className="flex flex-wrap gap-1">{k.scopes.map((s) => <Badge key={s}>{s}</Badge>)}</div></Td>
                <Td className="hidden text-muted-foreground md:table-cell">{timeAgo(k.lastUsedAt)} ({k.usageCount})</Td>
                <Td className="hidden text-muted-foreground lg:table-cell">{k.expiresAt ? formatDateTime(k.expiresAt) : "never"}</Td>
                <Td className="text-right">{!k.revokedAt && <div className="flex justify-end gap-1">
                  <Button size="sm" variant="ghost" onClick={() => rotate.mutate(k.id)}>Rotate</Button>
                  <Button size="sm" variant="ghost" className="text-destructive" onClick={() => confirm(`Revoke ${k.name}?`) && revoke.mutate(k.id)}>Revoke</Button></div>}</Td>
              </tr>
            ))}
          </tbody>
        </Table>
      )}
      <Dialog open={open} onClose={() => setOpen(false)} title="Create API key"
        footer={<><Button variant="outline" onClick={() => setOpen(false)}>Cancel</Button><Button loading={create.isPending} disabled={!form.name || !form.scopes.length} onClick={() => create.mutate()}>Create</Button></>}>
        <div className="space-y-3">
          <Field label="Name" htmlFor="k-name"><Input id="k-name" placeholder="GitHub Actions" value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} /></Field>
          <fieldset><legend className="mb-1.5 text-sm font-medium">Scopes</legend>
            <div className="grid grid-cols-2 gap-1">
              {scopes.data?.map((s) => (
                <label key={s} className="flex items-center gap-2 text-sm"><input type="checkbox" checked={form.scopes.includes(s)}
                  onChange={(e) => setForm({ ...form, scopes: e.target.checked ? [...form.scopes, s] : form.scopes.filter((x) => x !== s) })} />{s}</label>
              ))}
            </div>
          </fieldset>
          <Field label="Expires" htmlFor="k-exp"><Select id="k-exp" value={form.expiresInDays} onChange={(e) => setForm({ ...form, expiresInDays: e.target.value })}>
            <option value="">Never</option><option value="30">30 days</option><option value="90">90 days</option><option value="365">1 year</option></Select></Field>
          {create.error && <p className="text-sm text-destructive">{errorMessage(create.error)}</p>}
        </div>
      </Dialog>
    </>
  );
}
