"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { Suspense, useEffect, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { useOrg, hasRole } from "@/lib/org";
import type { AuditLog, Invitation, Member, Organization, Page, Role } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, Input, Select } from "@/components/ui/input";
import { Dialog } from "@/components/ui/dialog";
import { Badge, PageHeader, Table, Td, Th } from "@/components/ui/misc";
import { formatDateTime, humanize } from "@/lib/format";
import { useToast } from "@/components/ui/toast";
import { cn } from "@/lib/utils";
import { TwoFactorCard } from "@/features/two-factor";

const TABS = ["Organization", "Members", "Audit log", "Account"] as const;

function SettingsInner() {
  const params = useSearchParams();
  const [tab, setTab] = useState<(typeof TABS)[number]>("Organization");
  const [newOrg, setNewOrg] = useState(params.get("new") === "1");
  const { can } = useOrg();
  return (
    <>
      <PageHeader title="Settings" />
      <div role="tablist" className="mb-6 flex gap-1 overflow-x-auto border-b border-border">
        {TABS.filter((t) => t !== "Audit log" || can("ADMIN")).map((t) => (
          <button key={t} role="tab" aria-selected={tab === t} onClick={() => setTab(t)}
            className={cn("-mb-px border-b-2 px-3 py-2 text-sm", tab === t ? "border-primary font-medium text-foreground" : "border-transparent text-muted-foreground hover:text-foreground")}>{t}</button>
        ))}
      </div>
      {tab === "Organization" && <OrgTab onNew={() => setNewOrg(true)} />}
      {tab === "Members" && <MembersTab />}
      {tab === "Audit log" && <AuditTab />}
      {tab === "Account" && <AccountTab />}
      <NewOrgDialog open={newOrg} onClose={() => setNewOrg(false)} />
    </>
  );
}

export default function SettingsPage() {
  return <Suspense><SettingsInner /></Suspense>;
}

function NewOrgDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const qc = useQueryClient();
  const { setOrgId } = useOrg();
  const [name, setName] = useState("");
  const create = useMutation({
    mutationFn: () => api<Organization>("/organizations", { method: "POST", body: { name } }),
    onSuccess: async (o) => { await qc.invalidateQueries({ queryKey: ["orgs"] }); setOrgId(o.id); onClose(); setName(""); },
  });
  return (
    <Dialog open={open} onClose={onClose} title="New organization"
      footer={<><Button variant="outline" onClick={onClose}>Cancel</Button><Button disabled={!name.trim()} loading={create.isPending} onClick={() => create.mutate()}>Create</Button></>}>
      <Field label="Name" htmlFor="no-name" error={create.error ? errorMessage(create.error) : undefined}><Input id="no-name" value={name} onChange={(e) => setName(e.target.value)} /></Field>
    </Dialog>
  );
}

function OrgTab({ onNew }: { onNew: () => void }) {
  const { org, orgId, can } = useOrg();
  const qc = useQueryClient();
  const toast = useToast();
  const router = useRouter();
  const [name, setName] = useState(org?.name ?? "");
  useEffect(() => setName(org?.name ?? ""), [org?.name]);
  const save = useMutation({
    mutationFn: () => api(`/organizations/${orgId}`, { method: "PATCH", body: { name } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["orgs"] }); toast({ title: "Saved", tone: "success" }); },
  });
  const del = useMutation({
    mutationFn: () => api(`/organizations/${orgId}`, { method: "DELETE" }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["orgs"] }); router.push("/app"); },
  });
  if (!org) return null;
  const l = org.limits;
  return (
    <div className="grid max-w-3xl gap-6">
      <Card>
        <CardHeader><CardTitle>Workspace</CardTitle></CardHeader>
        <CardContent className="space-y-3">
          <Field label="Name" htmlFor="org-name"><Input id="org-name" value={name} disabled={!can("ADMIN")} onChange={(e) => setName(e.target.value)} /></Field>
          <p className="text-sm text-muted-foreground">Slug: <code>{org.slug}</code></p>
          <div className="flex gap-2">
            {can("ADMIN") && <Button onClick={() => save.mutate()} loading={save.isPending} disabled={name === org.name}>Save</Button>}
            <Button variant="outline" onClick={onNew}>Create another organization</Button>
          </div>
        </CardContent>
      </Card>
      <Card>
        <CardHeader><CardTitle>Plan: {org.plan}</CardTitle><CardDescription>Limits enforced by the server for this workspace.</CardDescription></CardHeader>
        <CardContent>
          <dl className="grid grid-cols-2 gap-y-1.5 text-sm sm:grid-cols-3">
            <dt className="text-muted-foreground">Monitors</dt><dd className="sm:col-span-2">{l.maxMonitors}</dd>
            <dt className="text-muted-foreground">Min interval</dt><dd className="sm:col-span-2">{l.minIntervalSeconds}s</dd>
            <dt className="text-muted-foreground">History</dt><dd className="sm:col-span-2">{l.retentionDays} days</dd>
            <dt className="text-muted-foreground">Status pages</dt><dd className="sm:col-span-2">{l.maxStatusPages}</dd>
            <dt className="text-muted-foreground">Members</dt><dd className="sm:col-span-2">{l.maxMembers}</dd>
            <dt className="text-muted-foreground">Channels</dt><dd className="sm:col-span-2">{l.channelTypes.map(humanize).join(", ")}</dd>
          </dl>
        </CardContent>
      </Card>
      {can("OWNER") && (
        <Card className="border-destructive/40">
          <CardHeader><CardTitle>Danger zone</CardTitle><CardDescription>Deleting the organization removes all monitors, history, incidents and status pages.</CardDescription></CardHeader>
          <CardContent><Button variant="destructive" loading={del.isPending} onClick={() => prompt(`Type "${org.name}" to confirm`) === org.name && del.mutate()}>Delete organization</Button></CardContent>
        </Card>
      )}
    </div>
  );
}

function MembersTab() {
  const { orgId, org, can } = useOrg();
  const { user } = useAuth();
  const qc = useQueryClient();
  const toast = useToast();
  const [invite, setInvite] = useState({ email: "", role: "DEVELOPER" as Role });
  const members = useQuery({ queryKey: ["members", orgId], queryFn: () => api<Member[]>(`/organizations/${orgId}/members`) });
  const invites = useQuery({ queryKey: ["invitations", orgId], queryFn: () => api<Invitation[]>(`/organizations/${orgId}/invitations`), enabled: can("ADMIN") });
  const send = useMutation({
    mutationFn: () => api(`/organizations/${orgId}/invitations`, { method: "POST", body: invite }),
    onSuccess: () => { setInvite({ email: "", role: "DEVELOPER" }); qc.invalidateQueries({ queryKey: ["invitations", orgId] }); toast({ title: "Invitation sent", tone: "success" }); },
  });
  const update = useMutation({
    mutationFn: ({ id, body }: { id: string; body: unknown }) => api(`/organizations/${orgId}/members/${id}`, { method: "PATCH", body }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["members", orgId] }),
    onError: (e) => toast({ title: "Update failed", description: errorMessage(e), tone: "error" }),
  });
  const remove = useMutation({
    mutationFn: (id: string) => api(`/organizations/${orgId}/members/${id}`, { method: "DELETE" }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["members", orgId] }),
  });
  const revoke = useMutation({ mutationFn: (id: string) => api(`/organizations/${orgId}/invitations/${id}`, { method: "DELETE" }), onSuccess: () => qc.invalidateQueries({ queryKey: ["invitations", orgId] }) });
  const myRole = org?.role;

  return (
    <div className="space-y-6">
      {can("ADMIN") && (
        <Card>
          <CardHeader><CardTitle>Invite a teammate</CardTitle></CardHeader>
          <CardContent>
            <form className="flex flex-col gap-2 sm:flex-row" onSubmit={(e) => { e.preventDefault(); send.mutate(); }}>
              <Input aria-label="Email" type="email" placeholder="teammate@example.com" value={invite.email} onChange={(e) => setInvite({ ...invite, email: e.target.value })} required />
              <Select aria-label="Role" className="sm:w-40" value={invite.role} onChange={(e) => setInvite({ ...invite, role: e.target.value as Role })}>
                {(["VIEWER", "DEVELOPER", "ADMIN"] as Role[]).filter((r) => hasRole(myRole, r)).map((r) => <option key={r} value={r}>{humanize(r)}</option>)}
              </Select>
              <Button type="submit" loading={send.isPending}>Send invite</Button>
            </form>
            {send.error && <p className="mt-2 text-sm text-destructive">{errorMessage(send.error)}</p>}
            <p className="mt-3 text-xs text-muted-foreground">Viewer: read-only · Developer: manage monitors &amp; incidents · Admin: also members, integrations, status pages, API keys · Owner: billing &amp; deletion.</p>
          </CardContent>
        </Card>
      )}
      <Table>
        <thead><tr><Th>Member</Th><Th>Role</Th><Th className="hidden md:table-cell">Status</Th><Th className="hidden md:table-cell">Joined</Th><Th /></tr></thead>
        <tbody>
          {members.data?.map((m) => {
            const self = m.userId === user?.id;
            const editable = can("ADMIN") && !self && m.role !== "OWNER" && hasRole(myRole, m.role);
            return (
              <tr key={m.id}>
                <Td><p className="font-medium">{m.fullName}{self && <span className="text-muted-foreground"> (you)</span>}</p><p className="text-xs text-muted-foreground">{m.email}</p></Td>
                <Td>{editable ? (
                  <Select aria-label={`Role for ${m.fullName}`} className="w-36" value={m.role} onChange={(e) => update.mutate({ id: m.id, body: { role: e.target.value } })}>
                    {(["VIEWER", "DEVELOPER", "ADMIN"] as Role[]).filter((r) => hasRole(myRole, r)).map((r) => <option key={r} value={r}>{humanize(r)}</option>)}
                  </Select>) : <Badge>{humanize(m.role)}</Badge>}</Td>
                <Td className="hidden md:table-cell"><Badge tone={m.status === "ACTIVE" ? "success" : "neutral"}>{m.status.toLowerCase()}</Badge></Td>
                <Td className="hidden text-muted-foreground md:table-cell">{formatDateTime(m.joinedAt)}</Td>
                <Td className="text-right">
                  {editable && <Button size="sm" variant="ghost" onClick={() => update.mutate({ id: m.id, body: { membershipStatus: m.status === "ACTIVE" ? "DEACTIVATED" : "ACTIVE" } })}>{m.status === "ACTIVE" ? "Deactivate" : "Activate"}</Button>}
                  {(editable || (self && m.role !== "OWNER")) && <Button size="sm" variant="ghost" className="text-destructive" onClick={() => confirm(self ? "Leave this organization?" : `Remove ${m.fullName}?`) && remove.mutate(m.id)}>{self ? "Leave" : "Remove"}</Button>}
                </Td>
              </tr>
            );
          })}
        </tbody>
      </Table>
      {!!invites.data?.length && (
        <Card>
          <CardHeader><CardTitle>Pending invitations</CardTitle></CardHeader>
          <CardContent className="space-y-2">
            {invites.data.map((i) => (
              <div key={i.id} className="flex items-center justify-between text-sm">
                <span>{i.email} · {humanize(i.role)} · expires {formatDateTime(i.expiresAt)}</span>
                <Button size="sm" variant="ghost" onClick={() => revoke.mutate(i.id)}>Revoke</Button>
              </div>
            ))}
          </CardContent>
        </Card>
      )}
    </div>
  );
}

function AuditTab() {
  const { orgId } = useOrg();
  const [page, setPage] = useState(0);
  const { data } = useQuery({ queryKey: ["audit", orgId, page], queryFn: () => api<Page<AuditLog>>(`/organizations/${orgId}/audit-logs?page=${page}&size=50`) });
  return (
    <>
      <Table>
        <thead><tr><Th>Time</Th><Th>Action</Th><Th className="hidden md:table-cell">Actor</Th><Th className="hidden lg:table-cell">Details</Th><Th className="hidden lg:table-cell">IP</Th></tr></thead>
        <tbody>
          {data?.items.map((a) => (
            <tr key={a.id}>
              <Td className="whitespace-nowrap text-muted-foreground">{formatDateTime(a.createdAt)}</Td>
              <Td><code className="text-xs">{a.action}</code></Td>
              <Td className="hidden text-xs text-muted-foreground md:table-cell">{a.apiKeyId ? "API key" : a.userId?.slice(0, 8) ?? "system"}</Td>
              <Td className="hidden max-w-sm truncate text-xs text-muted-foreground lg:table-cell">{JSON.stringify(a.metadata)}</Td>
              <Td className="hidden text-xs text-muted-foreground lg:table-cell">{a.ipAddress}</Td>
            </tr>
          ))}
        </tbody>
      </Table>
      <div className="mt-3 flex justify-end gap-2">
        <Button size="sm" variant="outline" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</Button>
        <Button size="sm" variant="outline" disabled={!data || page + 1 >= data.totalPages} onClick={() => setPage(page + 1)}>Next</Button>
      </div>
    </>
  );
}

function AccountTab() {
  const { user, setUser, logout } = useAuth();
  const router = useRouter();
  const toast = useToast();
  const [name, setName] = useState(user?.fullName ?? "");
  const [pw, setPw] = useState({ currentPassword: "", newPassword: "" });
  const saveName = useMutation({ mutationFn: () => api<typeof user>("/auth/me", { method: "PATCH", body: { fullName: name } }), onSuccess: (u) => { if (u) setUser(u); toast({ title: "Profile updated", tone: "success" }); } });
  const changePw = useMutation({
    mutationFn: () => api("/auth/change-password", { method: "POST", body: pw }),
    onSuccess: () => { toast({ title: "Password changed — please sign in again", tone: "success" }); logout().then(() => router.push("/login")); },
  });
  const signOutAll = useMutation({ mutationFn: () => api("/auth/logout-all", { method: "POST" }), onSuccess: () => logout().then(() => router.push("/login")) });
  const deleteAccount = useMutation({ mutationFn: () => api("/auth/me", { method: "DELETE" }), onSuccess: () => logout().then(() => router.push("/")) });
  return (
    <div className="grid max-w-3xl gap-6">
      <Card>
        <CardHeader><CardTitle>Profile</CardTitle><CardDescription>{user?.email}</CardDescription></CardHeader>
        <CardContent className="flex flex-col gap-2 sm:flex-row sm:items-end">
          <div className="flex-1"><Field label="Full name" htmlFor="acc-name"><Input id="acc-name" value={name} onChange={(e) => setName(e.target.value)} /></Field></div>
          <Button onClick={() => saveName.mutate()} loading={saveName.isPending}>Save</Button>
        </CardContent>
      </Card>
      <Card>
        <CardHeader><CardTitle>{user?.hasPassword ? "Change password" : "Set a password"}</CardTitle></CardHeader>
        <CardContent className="space-y-3">
          {user?.hasPassword && <Field label="Current password" htmlFor="pw-cur"><Input id="pw-cur" type="password" autoComplete="current-password" value={pw.currentPassword} onChange={(e) => setPw({ ...pw, currentPassword: e.target.value })} /></Field>}
          <Field label="New password" htmlFor="pw-new" hint="At least 10 characters"><Input id="pw-new" type="password" autoComplete="new-password" value={pw.newPassword} onChange={(e) => setPw({ ...pw, newPassword: e.target.value })} /></Field>
          {changePw.error && <p className="text-sm text-destructive">{errorMessage(changePw.error)}</p>}
          <Button onClick={() => changePw.mutate()} loading={changePw.isPending} disabled={pw.newPassword.length < 10}>Update password</Button>
        </CardContent>
      </Card>
      <TwoFactorCard />
      <Card>
        <CardHeader><CardTitle>Sessions</CardTitle><CardDescription>Revokes every session and refresh token, including this one.</CardDescription></CardHeader>
        <CardContent><Button variant="outline" loading={signOutAll.isPending} onClick={() => signOutAll.mutate()}>Sign out of all devices</Button></CardContent>
      </Card>
      <Card className="border-destructive/40">
        <CardHeader><CardTitle>Delete account</CardTitle><CardDescription>Removes your account and organizations you solely own.</CardDescription></CardHeader>
        <CardContent>
          {deleteAccount.error && <p className="mb-2 text-sm text-destructive">{errorMessage(deleteAccount.error)}</p>}
          <Button variant="destructive" onClick={() => confirm("Permanently delete your account?") && deleteAccount.mutate()}>Delete my account</Button>
        </CardContent>
      </Card>
    </div>
  );
}
