import type { Metadata } from "next";
import Link from "next/link";
import { notFound } from "next/navigation";
import type { PublicStatus } from "@/lib/types";
import { UptimeBars } from "@/components/charts";
import { StatusDot, statusMeta } from "@/components/status";
import { SubscribeForm } from "@/features/status-subscribe";

export const revalidate = 30;

async function load(slug: string): Promise<PublicStatus | null> {
  const backend = process.env.BACKEND_URL || "http://localhost:8080";
  const res = await fetch(`${backend}/api/v1/public/status/${encodeURIComponent(slug)}`, { next: { revalidate: 30 } });
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`Status page unavailable (${res.status})`);
  return res.json();
}

export async function generateMetadata({ params }: { params: Promise<{ slug: string }> }): Promise<Metadata> {
  const data = await load((await params).slug).catch(() => null);
  return { title: data ? `${data.name} status` : "Status" };
}

const BANNER: Record<string, string> = {
  OPERATIONAL: "All systems operational",
  DEGRADED_PERFORMANCE: "Some systems are experiencing degraded performance",
  MAJOR_OUTAGE: "Some systems are experiencing an outage",
  UNDER_MAINTENANCE: "Scheduled maintenance in progress",
  UNKNOWN: "System status is being determined",
};

function fmt(iso: string) {
  return new Date(iso).toUTCString().replace(" GMT", " UTC");
}

export default async function PublicStatusPage({ params }: { params: Promise<{ slug: string }> }) {
  const data = await load((await params).slug);
  if (!data) notFound();
  const accent = data.branding.accentColor ?? undefined;
  const bannerTone = data.overallStatus === "OPERATIONAL" ? "bg-success" : data.overallStatus === "MAJOR_OUTAGE" ? "bg-destructive" : data.overallStatus === "UNDER_MAINTENANCE" ? "bg-primary" : "bg-warning";

  return (
    <main id="main" className="mx-auto max-w-3xl px-4 py-10">
      <header className="mb-8 flex items-center justify-between gap-4">
        <div className="flex items-center gap-3">
          {/* eslint-disable-next-line @next/next/no-img-element */}
          {data.branding.logoUrl && <img src={data.branding.logoUrl} alt="" className="h-8 w-auto" />}
          <h1 className="text-2xl font-semibold" style={accent ? { color: accent } : undefined}>{data.name}</h1>
        </div>
        {data.branding.websiteUrl && <a href={data.branding.websiteUrl} className="text-sm text-muted-foreground hover:text-foreground" rel="noopener noreferrer">Visit website →</a>}
      </header>
      {data.description && <p className="mb-6 text-muted-foreground">{data.description}</p>}
      {data.announcement && <div className="mb-6 rounded-lg border border-primary/40 bg-primary/5 p-4 text-sm">{data.announcement}</div>}
      <div className={`mb-8 rounded-lg p-4 font-medium text-white ${bannerTone}`} role="status">{BANNER[data.overallStatus]}</div>

      {data.activeIncidents.length > 0 && (
        <section className="mb-8 space-y-3" aria-labelledby="active">
          <h2 id="active" className="text-lg font-semibold">Active incidents</h2>
          {data.activeIncidents.map((i) => (
            <article key={i.title + i.startedAt} className="rounded-lg border border-destructive/40 p-4">
              <h3 className="font-medium">{i.title}</h3>
              <ul className="mt-2 space-y-1 text-sm">
                {i.updates.slice().reverse().map((u) => <li key={u.at}><span className="font-medium">{u.type.toLowerCase()}</span> — {u.message} <span className="text-xs text-muted-foreground">{fmt(u.at)}</span></li>)}
              </ul>
            </article>
          ))}
        </section>
      )}

      {data.maintenance.filter((m) => m.status !== "COMPLETED").length > 0 && (
        <section className="mb-8 space-y-3" aria-labelledby="maint">
          <h2 id="maint" className="text-lg font-semibold">Scheduled maintenance</h2>
          {data.maintenance.filter((m) => m.status !== "COMPLETED").map((m) => (
            <article key={m.title + m.startsAt} className="rounded-lg border border-primary/40 p-4 text-sm">
              <h3 className="font-medium">{m.title} <span className="text-xs text-muted-foreground">({m.status.toLowerCase().replace("_", " ")})</span></h3>
              {m.description && <p className="mt-1 text-muted-foreground">{m.description}</p>}
              <p className="mt-1 text-xs text-muted-foreground">{fmt(m.startsAt)} → {fmt(m.endsAt)}</p>
            </article>
          ))}
        </section>
      )}

      <section className="rounded-lg border border-border" aria-label="Components">
        {data.components.map((c) => (
          <div key={c.name} className="border-b border-border p-4 last:border-0">
            <div className="flex items-center justify-between gap-3">
              <div>
                <h3 className="font-medium">{c.name}</h3>
                {c.description && <p className="text-xs text-muted-foreground">{c.description}</p>}
              </div>
              <span className="flex items-center gap-2 text-sm"><StatusDot status={c.status} />{statusMeta(c.status).label}</span>
            </div>
            <UptimeBars days={c.daily} className="mt-3" />
            <div className="mt-1 flex justify-between text-xs text-muted-foreground">
              <span>90 days ago</span><span>{c.uptime90d != null ? `${c.uptime90d.toFixed(2)}% uptime` : "No data"}</span><span>Today</span>
            </div>
          </div>
        ))}
        {data.components.length === 0 && <p className="p-6 text-center text-sm text-muted-foreground">No components configured yet.</p>}
      </section>

      <section className="mt-10" aria-labelledby="past">
        <h2 id="past" className="mb-3 text-lg font-semibold">Past incidents (14 days)</h2>
        {data.recentIncidents.length === 0 ? <p className="text-sm text-muted-foreground">No incidents reported.</p> : (
          <ul className="space-y-3">
            {data.recentIncidents.map((i) => (
              <li key={i.title + i.startedAt} className="rounded-lg border border-border p-4 text-sm">
                <p className="font-medium">{i.title}</p>
                <p className="text-xs text-muted-foreground">{fmt(i.startedAt)} — resolved {i.resolvedAt ? fmt(i.resolvedAt) : ""}</p>
              </li>
            ))}
          </ul>
        )}
      </section>
      <section className="mt-10" aria-label="Subscribe"><SubscribeForm slug={(await params).slug} /></section>
      <footer className="mt-12 text-center text-xs text-muted-foreground">Powered by <Link href="/" className="underline">Pulse</Link> · Updated {fmt(data.generatedAt)}</footer>
    </main>
  );
}
