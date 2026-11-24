"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { api, errorMessage } from "@/lib/api";
import { useOrg } from "@/lib/org";
import type { Monitor } from "@/lib/types";
import { PageHeader } from "@/components/ui/misc";
import { MonitorForm } from "@/features/monitor-form";

export default function NewMonitorPage() {
  const { org, orgId } = useOrg();
  const router = useRouter();
  const qc = useQueryClient();
  const [error, setError] = useState<string | null>(null);
  if (!org || !orgId) return null;
  return (
    <div className="mx-auto max-w-4xl">
      <PageHeader title="New monitor" description="Pulse will start checking immediately after you save." />
      <MonitorForm
        orgId={orgId}
        minInterval={org.limits.minIntervalSeconds}
        submitLabel="Create monitor"
        error={error}
        onSubmit={async (payload) => {
          setError(null);
          try {
            const m = await api<Monitor>(`/organizations/${orgId}/monitors`, { method: "POST", body: payload });
            qc.invalidateQueries({ queryKey: ["monitors", orgId] });
            router.push(`/app/monitors/${m.id}`);
          } catch (e) {
            setError(errorMessage(e));
          }
        }}
      />
    </div>
  );
}
