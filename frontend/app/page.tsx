import { API_DOCS_URL } from "@/lib/links";
import Link from "next/link";
import { Activity, BellRing, Globe, Lock, ServerCog, Siren } from "lucide-react";
import { Logo } from "@/components/logo";
import { ThemeToggle } from "@/components/theme-toggle";

const features = [
  { icon: Activity, title: "HTTP, keyword, JSON, TCP, DNS, SSL & heartbeat checks", body: "From every 30 seconds. Assert on status codes, body content and JSON paths." },
  { icon: Siren, title: "Automatic incidents", body: "Configurable failure and recovery thresholds, latency alerts, deduplication and timelines." },
  { icon: BellRing, title: "Alerts where you work", body: "Email, Slack, Discord and signed webhooks — with retries and delivery history." },
  { icon: Globe, title: "Public status pages", body: "90-day uptime history, live incident updates and maintenance announcements." },
  { icon: ServerCog, title: "Built to scale out", body: "Queue-based workers you can scale horizontally; at-least-once, idempotent processing." },
  { icon: Lock, title: "Secure by default", body: "SSRF-hardened checkers, encrypted secrets, RBAC, scoped API keys and audit logs." },
];

const plans = [
  { name: "Free", price: "$0", items: ["5 monitors", "5-minute checks", "Email alerts", "7-day history", "1 status page"] },
  { name: "Pro", price: "$19", items: ["50 monitors", "1-minute checks", "Slack, Discord & webhooks", "90-day history", "5 status pages", "API access"], featured: true },
  { name: "Team", price: "$79", items: ["500 monitors", "30-second checks", "Up to 50 teammates", "1-year history", "Roles & audit logs"] },
];

export default function Landing() {
  return (
    <div>
      <header className="mx-auto flex max-w-6xl items-center justify-between px-4 py-5">
        <Logo />
        <nav className="flex items-center gap-2 text-sm">
          <a href="#features" className="hidden px-3 py-2 text-muted-foreground hover:text-foreground sm:block">Features</a>
          <a href="#pricing" className="hidden px-3 py-2 text-muted-foreground hover:text-foreground sm:block">Pricing</a>
          <a href={API_DOCS_URL} className="hidden px-3 py-2 text-muted-foreground hover:text-foreground sm:block">API docs</a>
          <ThemeToggle />
          <Link href="/login" className="px-3 py-2 font-medium">Sign in</Link>
          <Link href="/register" className="rounded-md bg-primary px-3 py-2 font-medium text-primary-foreground hover:bg-primary/90">Start free</Link>
        </nav>
      </header>
      <main id="main">
        <section className="mx-auto max-w-4xl px-4 pb-16 pt-12 text-center sm:pt-20">
          <p className="mb-4 inline-flex items-center gap-2 rounded-full border border-border px-3 py-1 text-xs text-muted-foreground">
            <span className="h-2 w-2 rounded-full bg-success" /> Open-source API monitoring
          </p>
          <h1 className="text-4xl font-bold tracking-tight sm:text-6xl">Know your API is down <span className="text-primary">before your users do.</span></h1>
          <p className="mx-auto mt-5 max-w-2xl text-lg text-muted-foreground">
            Pulse checks your endpoints around the clock, opens incidents automatically, alerts your team and keeps customers informed with a public status page.
          </p>
          <div className="mt-8 flex flex-wrap justify-center gap-3">
            <Link href="/register" className="rounded-md bg-primary px-5 py-3 font-medium text-primary-foreground hover:bg-primary/90">Create a free account</Link>
            <a href="#features" className="rounded-md border border-border px-5 py-3 font-medium hover:bg-muted">See how it works</a>
          </div>
        </section>
        <section id="features" className="mx-auto max-w-6xl px-4 py-16">
          <h2 className="text-center text-3xl font-semibold tracking-tight">Everything you need to stay up</h2>
          <div className="mt-10 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            {features.map((f) => (
              <div key={f.title} className="rounded-lg border border-border bg-card p-5">
                <f.icon className="h-6 w-6 text-primary" aria-hidden />
                <h3 className="mt-3 font-semibold">{f.title}</h3>
                <p className="mt-1 text-sm text-muted-foreground">{f.body}</p>
              </div>
            ))}
          </div>
        </section>
        <section id="pricing" className="mx-auto max-w-5xl px-4 py-16">
          <h2 className="text-center text-3xl font-semibold tracking-tight">Simple pricing</h2>
          <div className="mt-10 grid gap-4 md:grid-cols-3">
            {plans.map((p) => (
              <div key={p.name} className={`rounded-lg border bg-card p-6 ${p.featured ? "border-primary ring-1 ring-primary" : "border-border"}`}>
                <h3 className="font-semibold">{p.name}</h3>
                <p className="mt-2 text-3xl font-bold">{p.price}<span className="text-sm font-normal text-muted-foreground">/mo</span></p>
                <ul className="mt-4 space-y-2 text-sm">
                  {p.items.map((i) => (
                    <li key={i} className="flex gap-2"><span className="text-success">✓</span>{i}</li>
                  ))}
                </ul>
                <Link href="/register" className="mt-6 block rounded-md border border-border py-2 text-center text-sm font-medium hover:bg-muted">Get started</Link>
              </div>
            ))}
          </div>
        </section>
      </main>
      <footer className="border-t border-border">
        <div className="mx-auto flex max-w-6xl flex-col gap-2 px-4 py-6 text-sm text-muted-foreground sm:flex-row sm:justify-between">
          <span>© {new Date().getFullYear()} Pulse</span>
          <span className="flex gap-4"><Link href="/privacy">Privacy</Link><Link href="/terms">Terms</Link><a href={API_DOCS_URL}>API</a></span>
        </div>
      </footer>
    </div>
  );
}
