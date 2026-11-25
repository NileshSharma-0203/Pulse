"use client";

import { useQuery } from "@tanstack/react-query";
import { FlaskConical } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import type { FaultLensFinding, FaultLensReport } from "@/lib/types";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Badge, Skeleton } from "@/components/ui/misc";

const TONE = { HIGH: "danger", MEDIUM: "warning", LOW: "neutral" } as const;

function formatEvidence(e: Record<string, unknown>): string[] {
  return Object.entries(e).map(([k, v]) => {
    const label = k.replace(/([A-Z])/g, " $1").toLowerCase();
    const value = v !== null && typeof v === "object" ? Object.entries(v as Record<string, unknown>).map(([a, b]) => `${a.toLowerCase()} ${b}`).join(", ") : String(v);
    return `${label}: ${value}`;
  });
}

export function FindingItem({ f }: { f: FaultLensFinding }) {
  return (
    <li className="rounded-md border border-border p-3">
      <div className="flex flex-wrap items-center gap-2">
        <p className="font-medium">{f.title}</p>
        <Badge tone={TONE[f.confidence]}>{f.confidence.toLowerCase()} confidence</Badge>
      </div>
      <p className="mt-1 text-sm text-muted-foreground">{f.detail}</p>
      <ul className="mt-2 space-y-0.5 text-xs text-muted-foreground">
        {formatEvidence(f.evidence).map((line) => <li key={line} className="font-mono">{line}</li>)}
      </ul>
    </li>
  );
}

/** Experimental, rule-based diagnosis of the last 24 hours. Every finding shows the numbers behind it. */
export function FaultLensCard({ orgId, monitorId }: { orgId: string; monitorId: string }) {
  const q = useQuery({
    queryKey: ["faultlens", orgId, monitorId],
    queryFn: () => api<FaultLensReport>(`/organizations/${orgId}/monitors/${monitorId}/faultlens`),
    refetchInterval: 60_000,
  });
  return (
    <Card>
      <CardHeader>
        <div className="flex items-center justify-between gap-2">
          <CardTitle className="flex items-center gap-2"><FlaskConical className="h-4 w-4" />FaultLens</CardTitle>
          <Badge tone="info">Experimental</Badge>
        </div>
        <CardDescription>Rule-based hints from the last 24 hours of checks. No machine learning; verify before acting.</CardDescription>
      </CardHeader>
      <CardContent>
        {q.isLoading && <Skeleton className="h-16" />}
        {q.error && <p className="text-sm text-destructive">{errorMessage(q.error)}</p>}
        {q.data && (
          <>
            <p className="mb-3 text-xs text-muted-foreground">{q.data.checks} checks analysed, {q.data.failures} failed.</p>
            {q.data.findings.length === 0 ? (
              <p className="text-sm text-muted-foreground">{q.data.checks === 0 ? "No checks in the window yet." : "Nothing unusual found."}</p>
            ) : (
              <ul className="space-y-2">{q.data.findings.map((f, i) => <FindingItem key={i} f={f} />)}</ul>
            )}
            <details className="mt-3 text-xs text-muted-foreground"><summary className="cursor-pointer">How this works</summary><p className="mt-1">{q.data.method}</p></details>
          </>
        )}
      </CardContent>
    </Card>
  );
}
