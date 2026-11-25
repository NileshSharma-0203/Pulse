import type { HealthCheck } from "@/lib/types";
import { formatMs } from "@/lib/format";

export interface TimingSegment {
  key: "dns" | "connect" | "tls" | "ttfb" | "transfer";
  label: string;
  ms: number;
}

/**
 * Splits a check's response time into phases. Phases the checker did not measure (e.g. TLS on
 * plain HTTP, or a reused connection) are omitted rather than shown as zero; "transfer" is the
 * remainder after the first byte and is only shown when positive.
 */
export function timingSegments(c: Pick<HealthCheck, "dnsTimeMs" | "connectionTimeMs" | "tlsTimeMs" | "ttfbMs" | "responseTimeMs">): TimingSegment[] {
  const out: TimingSegment[] = [];
  const add = (key: TimingSegment["key"], label: string, ms: number | null | undefined) => {
    if (ms != null && ms >= 0) out.push({ key, label, ms });
  };
  add("dns", "DNS", c.dnsTimeMs);
  add("connect", "Connect", c.connectionTimeMs);
  add("tls", "TLS", c.tlsTimeMs);
  add("ttfb", "Server", c.ttfbMs);
  if (c.responseTimeMs != null) {
    const measured = out.reduce((a, s) => a + s.ms, 0);
    if (out.length > 0 && c.responseTimeMs > measured) add("transfer", "Transfer", c.responseTimeMs - measured);
  }
  return out;
}

const COLORS: Record<TimingSegment["key"], string> = {
  dns: "bg-[hsl(var(--muted-foreground))]",
  connect: "bg-warning",
  tls: "bg-success",
  ttfb: "bg-primary",
  transfer: "bg-[hsl(var(--input))]",
};

export function TimingBreakdown({ check }: { check: HealthCheck }) {
  const segs = timingSegments(check);
  const total = segs.reduce((a, s) => a + s.ms, 0);
  if (segs.length === 0 || total === 0) return <p className="text-sm text-muted-foreground">No phase timings for this check type.</p>;
  return (
    <div>
      <div className="flex h-2.5 overflow-hidden rounded-full bg-muted" role="img" aria-label={segs.map((s) => `${s.label} ${s.ms} ms`).join(", ")}>
        {segs.map((s) => <span key={s.key} className={COLORS[s.key]} style={{ width: `${(s.ms / total) * 100}%` }} />)}
      </div>
      <dl className="mt-3 grid grid-cols-2 gap-x-4 gap-y-1 text-sm sm:grid-cols-3">
        {segs.map((s) => (
          <div key={s.key} className="flex items-center justify-between gap-2">
            <dt className="flex items-center gap-1.5 text-muted-foreground"><span className={`h-2 w-2 rounded-full ${COLORS[s.key]}`} />{s.label}</dt>
            <dd className="tabular-nums">{formatMs(s.ms)}</dd>
          </div>
        ))}
      </dl>
    </div>
  );
}
