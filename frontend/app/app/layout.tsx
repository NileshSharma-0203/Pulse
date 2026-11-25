"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Activity, BarChart3, Bell, Search, Globe, KeyRound, LayoutDashboard, LogOut, Menu, Plug, Settings, ShieldAlert, Siren, Wrench, X } from "lucide-react";
import { useAuth } from "@/lib/auth";
import { OrgProvider, useOrg } from "@/lib/org";
import { api, errorMessage } from "@/lib/api";
import { useLiveEvents } from "@/lib/sse";
import { Logo } from "@/components/logo";
import { ThemeToggle } from "@/components/theme-toggle";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { Field, Input, Select } from "@/components/ui/input";
import { useToast } from "@/components/ui/toast";
import { cn } from "@/lib/utils";
import { timeAgo } from "@/lib/format";
import type { Organization, Monitor, Incident, Page } from "@/lib/types";

const nav = [
  { href: "/app", label: "Overview", icon: LayoutDashboard },
  { href: "/app/monitors", label: "Monitors", icon: Activity },
  { href: "/app/incidents", label: "Incidents", icon: Siren },
  { href: "/app/analytics", label: "Analytics", icon: BarChart3 },
  { href: "/app/status-pages", label: "Status pages", icon: Globe },
  { href: "/app/maintenance", label: "Maintenance", icon: Wrench },
  { href: "/app/integrations", label: "Integrations", icon: Plug },
  { href: "/app/api-keys", label: "API keys", icon: KeyRound },
  { href: "/app/settings", label: "Settings", icon: Settings },
];

export default function AppLayout({ children }: { children: React.ReactNode }) {
  const { user, loading } = useAuth();
  const router = useRouter();
  const pathname = usePathname();
  useEffect(() => {
    if (!loading && !user) router.replace(`/login?next=${encodeURIComponent(pathname)}`);
  }, [loading, user, router, pathname]);
  if (loading || !user) {
    return <div className="flex min-h-screen items-center justify-center text-sm text-muted-foreground" role="status">Loading…</div>;
  }
  return (
    <OrgProvider>
      <Shell>{children}</Shell>
    </OrgProvider>
  );
}

function Shell({ children }: { children: React.ReactNode }) {
  const { orgs, org, orgId, setOrgId, loading } = useOrg();
  const { user, logout } = useAuth();
  const pathname = usePathname();
  const router = useRouter();
  const toast = useToast();
  const [open, setOpen] = useState(false);
  useLiveEvents(orgId, (type, data) => {
    if (type === "INCIDENT_CREATED") toast({ title: "New incident", description: "A monitor needs attention.", tone: "error" });
    if (type === "INCIDENT_RESOLVED") toast({ title: "Incident resolved", tone: "success" });
    void data;
  });
  useEffect(() => setOpen(false), [pathname]);
  // Operators only: the endpoint answers 404 to everyone else, which simply hides the entry.
  const operator = useQuery({ queryKey: ["admin-usage"], queryFn: () => api("/admin/usage"), retry: false, staleTime: 300_000 });
  const links = operator.isSuccess ? [...nav, { href: "/app/admin", label: "Platform", icon: ShieldAlert }] : nav;

  if (loading) return <div className="flex min-h-screen items-center justify-center text-sm text-muted-foreground">Loading workspace…</div>;
  if (!orgs.length) return <Onboarding />;

  const sidebar = (
    <nav aria-label="Main" className="flex h-full flex-col gap-1 p-3">
      <div className="px-2 pb-4 pt-1"><Logo href="/app" /></div>
      <label htmlFor="org" className="sr-only">Organization</label>
      <Select id="org" value={orgId ?? ""} onChange={(e) => (e.target.value === "__new" ? router.push("/app/settings?new=1") : setOrgId(e.target.value))} className="mb-3">
        {orgs.map((o) => <option key={o.id} value={o.id}>{o.name}</option>)}
        <option value="__new">+ New organization</option>
      </Select>
      {links.map((n) => {
        const active = n.href === "/app" ? pathname === "/app" : pathname.startsWith(n.href);
        return (
          <Link key={n.href} href={n.href} aria-current={active ? "page" : undefined}
            className={cn("flex items-center gap-2.5 rounded-md px-2.5 py-2 text-sm", active ? "bg-primary/10 font-medium text-primary" : "text-muted-foreground hover:bg-muted hover:text-foreground")}>
            <n.icon className="h-4 w-4" aria-hidden />{n.label}
          </Link>
        );
      })}
      <div className="mt-auto rounded-md border border-border p-3 text-xs">
        <p className="font-medium">{org?.plan} plan</p>
        <p className="text-muted-foreground">Role: {org?.role?.toLowerCase()}</p>
      </div>
    </nav>
  );

  return (
    <div className="flex min-h-screen">
      <aside className="sticky top-0 hidden h-screen w-60 shrink-0 border-r border-border bg-card lg:block">{sidebar}</aside>
      {open && (
        <div className="fixed inset-0 z-40 lg:hidden">
          <div className="absolute inset-0 bg-black/40" onClick={() => setOpen(false)} />
          <aside className="absolute inset-y-0 left-0 w-64 border-r border-border bg-card">{sidebar}</aside>
        </div>
      )}
      <div className="flex min-w-0 flex-1 flex-col">
        <header className="sticky top-0 z-30 flex h-14 items-center gap-2 border-b border-border bg-background/80 px-4 backdrop-blur">
          <button className="rounded p-2 lg:hidden" onClick={() => setOpen(!open)} aria-label="Toggle navigation">
            {open ? <X className="h-5 w-5" /> : <Menu className="h-5 w-5" />}
          </button>
          <QuickSearch orgId={orgId} />
          <div className="flex-1" />
          {user && !user.emailVerified && <span className="hidden text-xs text-warning sm:inline">Email not verified</span>}
          <NotificationsBell />
          <ThemeToggle />
          <span className="hidden text-sm text-muted-foreground sm:inline">{user?.fullName}</span>
          <Button variant="ghost" size="icon" aria-label="Sign out" onClick={() => logout().then(() => router.replace("/login"))}>
            <LogOut className="h-4 w-4" />
          </Button>
        </header>
        <main id="main" className="mx-auto w-full max-w-7xl flex-1 px-4 py-6 sm:px-6">
          {orgId ? children : null}
        </main>
      </div>
    </div>
  );
}

function QuickSearch({ orgId }: { orgId: string | null | undefined }) {
  const [open, setOpen] = useState(false);
  const [term, setTerm] = useState("");
  useEffect(() => {
    const key = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        setOpen(true);
      }
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, []);
  const monitors = useQuery({ queryKey: ["monitors", orgId], enabled: open && !!orgId,
    queryFn: () => api<Monitor[]>(`/organizations/${orgId}/monitors`) });
  const incidents = useQuery({ queryKey: ["incidents", orgId, "quick-search"], enabled: open && !!orgId,
    queryFn: () => api<Page<Incident>>(`/organizations/${orgId}/incidents?active=true&size=50`) });
  const q = term.trim().toLowerCase();
  const entries = [
    ...nav.map(n => ({ href: n.href, label: n.label, kind: "Page" })),
    ...(monitors.data ?? []).map(m => ({ href: `/app/monitors/${m.id}`, label: m.name, kind: "Monitor" })),
    ...(incidents.data?.items ?? []).map(i => ({ href: `/app/incidents/${i.id}`, label: i.title, kind: "Active incident" })),
  ].filter(e => (e.label + " " + e.kind).toLowerCase().includes(q)).slice(0, 15);
  const close = () => { setOpen(false); setTerm(""); };
  return <>
    <Button variant="outline" size="sm" onClick={() => setOpen(true)} aria-label="Quick search">
      <Search className="h-4 w-4" /> <span className="hidden sm:inline">Search</span><kbd className="hidden text-xs text-muted-foreground md:inline">⌘ K</kbd>
    </Button>
    <Dialog open={open} onClose={close} title="Quick search" description="Find a page, monitor or active incident.">
      <Input autoFocus aria-label="Search workspace" value={term} onChange={e => setTerm(e.target.value)} placeholder="Search this workspace…" />
      {(monitors.isError || incidents.isError) && <p role="status" className="my-2 text-xs text-warning">Some results could not be loaded.</p>}
      <div className="mt-3 max-h-80 space-y-1 overflow-y-auto">
        {entries.map(e => <Link key={e.href} href={e.href} onClick={close} className="flex justify-between gap-2 rounded-md px-3 py-2 text-sm hover:bg-muted"><span>{e.label}</span><span className="text-xs text-muted-foreground">{e.kind}</span></Link>)}
        {!entries.length && <p className="p-3 text-sm text-muted-foreground">No matching results.</p>}
      </div>
    </Dialog>
  </>;
}

function NotificationsBell() {
  const { orgId } = useOrg();
  const [open, setOpen] = useState(false);
  const { data = [] } = useQuery({
    queryKey: ["notifications", orgId],
    queryFn: () => api<{ id: string; title: string; body: string; incidentId: string | null; createdAt: string }[]>(`/organizations/${orgId}/notifications?limit=10`),
    enabled: !!orgId,
  });
  return (
    <div className="relative">
      <button onClick={() => setOpen(!open)} aria-label="Notifications" aria-expanded={open} className="rounded-md p-2 text-muted-foreground hover:bg-muted hover:text-foreground">
        <Bell className="h-4 w-4" />
      </button>
      {open && (
        <div className="absolute right-0 mt-2 w-80 rounded-lg border border-border bg-card p-2 shadow-lg">
          <p className="px-2 py-1 text-xs font-medium uppercase text-muted-foreground">Recent notifications</p>
          {data.length === 0 && <p className="px-2 py-4 text-sm text-muted-foreground">Nothing yet.</p>}
          {data.map((n) => (
            <Link key={n.id} href={n.incidentId ? `/app/incidents/${n.incidentId}` : "/app"} onClick={() => setOpen(false)} className="block rounded-md px-2 py-2 hover:bg-muted">
              <p className="text-sm font-medium">{n.title}</p>
              <p className="text-xs text-muted-foreground">{timeAgo(n.createdAt)}</p>
            </Link>
          ))}
        </div>
      )}
    </div>
  );
}

function Onboarding() {
  const qc = useQueryClient();
  const [name, setName] = useState("");
  const create = useMutation({
    mutationFn: () => api<Organization>("/organizations", { method: "POST", body: { name } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["orgs"] }),
  });
  return (
    <main id="main" className="flex min-h-screen items-center justify-center px-4">
      <form className="w-full max-w-sm space-y-4 rounded-lg border border-border bg-card p-6" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
        <Logo />
        <h1 className="text-xl font-semibold">Create your workspace</h1>
        <p className="text-sm text-muted-foreground">Organizations hold your monitors, incidents and team.</p>
        <Field label="Organization name" htmlFor="orgname" error={create.error ? errorMessage(create.error) : undefined}>
          <Input id="orgname" value={name} onChange={(e) => setName(e.target.value)} placeholder="Acme Inc" required />
        </Field>
        <Button type="submit" className="w-full" loading={create.isPending} disabled={!name.trim()}>Continue</Button>
      </form>
    </main>
  );
}
