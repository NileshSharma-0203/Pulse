import { cn } from "@/lib/utils";
import { humanize } from "@/lib/format";
import type { MonitorStatus, Severity } from "@/lib/types";

const STATUS: Record<string, { label: string; dot: string; text: string }> = {
  OPERATIONAL: { label: "Operational", dot: "bg-success", text: "text-success" },
  DEGRADED: { label: "Degraded", dot: "bg-warning", text: "text-warning" },
  DOWN: { label: "Down", dot: "bg-destructive", text: "text-destructive" },
  PAUSED: { label: "Paused", dot: "bg-muted-foreground", text: "text-muted-foreground" },
  MAINTENANCE: { label: "Maintenance", dot: "bg-primary", text: "text-primary" },
  PENDING: { label: "Pending", dot: "bg-muted-foreground", text: "text-muted-foreground" },
  UNKNOWN: { label: "Unknown", dot: "bg-muted-foreground", text: "text-muted-foreground" },
  DEGRADED_PERFORMANCE: { label: "Degraded performance", dot: "bg-warning", text: "text-warning" },
  MAJOR_OUTAGE: { label: "Major outage", dot: "bg-destructive", text: "text-destructive" },
  UNDER_MAINTENANCE: { label: "Under maintenance", dot: "bg-primary", text: "text-primary" },
};

export function statusMeta(status: string) {
  return STATUS[status] ?? STATUS.UNKNOWN;
}

export function StatusDot({ status }: { status: MonitorStatus | string; pulse?: boolean }) {
  const m = statusMeta(status);
  return (
    <span className="relative inline-flex h-2.5 w-2.5" aria-hidden>
      <span className={cn("relative inline-flex h-2.5 w-2.5 rounded-full", m.dot)} />
    </span>
  );
}

export function StatusBadge({ status }: { status: MonitorStatus | string }) {
  const m = statusMeta(status);
  return (
    <span className={cn("inline-flex items-center gap-1.5 text-sm font-medium", m.text)}>
      <StatusDot status={status} pulse />
      {m.label}
    </span>
  );
}

const SEV: Record<Severity, string> = {
  CRITICAL: "bg-destructive/15 text-destructive",
  MAJOR: "bg-orange-500/15 text-orange-600 dark:text-orange-400",
  WARNING: "bg-warning/15 text-warning",
  INFORMATIONAL: "bg-primary/15 text-primary",
};

export function SeverityBadge({ severity }: { severity: Severity }) {
  return <span className={cn("rounded-full px-2 py-0.5 text-xs font-semibold", SEV[severity])}>{humanize(severity)}</span>;
}

export function IncidentStatusBadge({ status }: { status: string }) {
  const tone =
    status === "RESOLVED" ? "bg-success/15 text-success" : status === "ACKNOWLEDGED" ? "bg-warning/15 text-warning" : "bg-destructive/15 text-destructive";
  return <span className={cn("rounded-full px-2 py-0.5 text-xs font-semibold", tone)}>{humanize(status)}</span>;
}
