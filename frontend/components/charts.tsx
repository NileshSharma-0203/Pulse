"use client";

import {
  Area,
  ComposedChart,
  Bar,
  BarChart,
  CartesianGrid,
  Line,
  ReferenceLine,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import type { DailyUptime, LatencyPoint } from "@/lib/types";
import { cn } from "@/lib/utils";

const axis = { fontSize: 11, fill: "hsl(var(--muted-foreground))" };

function tickTime(bucketSeconds: number) {
  return (t: string) => {
    const d = new Date(t);
    return bucketSeconds >= 86400
      ? d.toLocaleDateString(undefined, { month: "short", day: "numeric" })
      : d.toLocaleTimeString(undefined, { hour: "2-digit", minute: "2-digit" });
  };
}

export function LatencyChart({ data, bucketSeconds = 900, threshold, height = 240 }: {
  data: LatencyPoint[];
  bucketSeconds?: number;
  threshold?: number | null;
  height?: number;
}) {
  if (!data.length) {
    return <div className="flex items-center justify-center text-sm text-muted-foreground" style={{ height }}>No data for this period yet</div>;
  }
  return (
    <div style={{ height }} role="img" aria-label="Response time chart: average and p95 latency over time">
      <ResponsiveContainer width="100%" height="100%">
        <ComposedChart data={data} margin={{ top: 8, right: 8, left: -12, bottom: 0 }}>
          <defs>
            <linearGradient id="lat" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" stopColor="hsl(var(--primary))" stopOpacity={0.15} />
              <stop offset="100%" stopColor="hsl(var(--primary))" stopOpacity={0} />
            </linearGradient>
          </defs>
          <CartesianGrid strokeDasharray="3 3" stroke="hsl(var(--border))" vertical={false} />
          <XAxis dataKey="t" tickFormatter={tickTime(bucketSeconds)} tick={axis} minTickGap={40} stroke="hsl(var(--border))" />
          <YAxis tick={axis} unit=" ms" width={64} stroke="hsl(var(--border))" />
          <Tooltip
            contentStyle={{ background: "hsl(var(--card))", border: "1px solid hsl(var(--border))", borderRadius: 8, fontSize: 12 }}
            labelFormatter={(t) => new Date(t as string).toLocaleString()}
            formatter={(v: number, name) => [v == null ? "—" : `${Math.round(v)} ms`, name === "avg" ? "Average" : "p95"]}
          />
          {threshold ? <ReferenceLine y={threshold} stroke="hsl(var(--warning))" strokeDasharray="4 4" label={{ value: "threshold", fontSize: 10, fill: "hsl(var(--warning))" }} /> : null}
          <Area type="monotone" dataKey="avg" stroke="hsl(var(--primary))" fill="url(#lat)" strokeWidth={2} isAnimationActive={false} />
          <Line type="monotone" dataKey="p95" stroke="hsl(var(--muted-foreground))" strokeDasharray="4 3" dot={false} strokeWidth={1.5} isAnimationActive={false} />
        </ComposedChart>
      </ResponsiveContainer>
    </div>
  );
}

export function DistributionChart({ data }: { data: { label: string; count: number }[] }) {
  const trimmed = data.slice(0, data.reduce((last, d, i) => (d.count > 0 ? i + 1 : last), 0));
  if (!trimmed.length) return <p className="py-8 text-center text-sm text-muted-foreground">No successful checks yet</p>;
  return (
    <div style={{ height: 200 }} role="img" aria-label="Latency distribution histogram">
      <ResponsiveContainer width="100%" height="100%">
        <BarChart data={trimmed} margin={{ top: 8, right: 8, left: -16, bottom: 0 }}>
          <CartesianGrid strokeDasharray="3 3" stroke="hsl(var(--border))" vertical={false} />
          <XAxis dataKey="label" tick={axis} interval={0} angle={-30} textAnchor="end" height={50} stroke="hsl(var(--border))" />
          <YAxis tick={axis} allowDecimals={false} stroke="hsl(var(--border))" />
          <Tooltip contentStyle={{ background: "hsl(var(--card))", border: "1px solid hsl(var(--border))", borderRadius: 8, fontSize: 12 }} />
          <Bar dataKey="count" fill="hsl(var(--primary))" radius={[3, 3, 0, 0]} />
        </BarChart>
      </ResponsiveContainer>
    </div>
  );
}

export function uptimeColor(p: number | null) {
  if (p == null) return "bg-muted";
  if (p >= 99.9) return "bg-success";
  if (p >= 99) return "bg-success/70";
  if (p >= 95) return "bg-warning";
  return "bg-destructive";
}

/** 90-day style uptime bars (one bar per day). */
export function UptimeBars({ days, className }: { days: DailyUptime[]; className?: string }) {
  return (
    <div className={cn("flex h-8 items-stretch gap-[2px]", className)} role="list" aria-label="Daily uptime">
      {days.map((d) => (
        <div
          key={d.date}
          role="listitem"
          title={`${d.date}: ${d.uptimePercentage == null ? "no data" : d.uptimePercentage.toFixed(2) + "% uptime"}${d.incidents ? `, ${d.incidents} incident(s)` : ""}`}
          aria-label={`${d.date} ${d.uptimePercentage == null ? "no data" : d.uptimePercentage.toFixed(2) + " percent"}`}
          className={cn("flex-1 rounded-[2px] transition-opacity hover:opacity-70", uptimeColor(d.uptimePercentage))}
        />
      ))}
    </div>
  );
}

/** Compact per-check sparkline for monitor lists. */
export function CheckStrip({ results }: { results: { successful: boolean; checkedAt: string }[] }) {
  return (
    <div className="flex h-5 items-end gap-[2px]" aria-hidden>
      {results.map((r) => (
        <span key={r.checkedAt} className={cn("w-1 rounded-sm", r.successful ? "h-full bg-success/80" : "h-full bg-destructive")} />
      ))}
    </div>
  );
}
