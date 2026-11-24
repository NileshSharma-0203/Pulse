"use client";

import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { api, errorMessage } from "@/lib/api";
import { useOrg } from "@/lib/org";
import type { Monitor } from "@/lib/types";
import { PageHeader, Skeleton } from "@/components/ui/misc";
import { MonitorForm } from "@/features/monitor-form";

export default function EditMonitorPage() {
  const { id } = useParams<{ id: string }>();
  const { org, orgId } = useOrg();
  const router = useRouter();
  const qc = useQueryClient();
  const [error, setError] = useState<string | null>(null);
  const { data } = useQuery({ queryKey: ["monitor", orgId, id], queryFn: () => api<Monitor>(`/organizations/${orgId}/monitors/${id}`) });
  if (!org || !orgId) return null;
  return (
    <div className="mx-auto max-w-4xl">
      <PageHeader title={data ? `Edit ${data.name}` : "Edit monitor"} />
      {!data ? <Skeleton className="h-96" /> : (
        <MonitorForm
          initial={data}
          orgId={orgId}
          minInterval={org.limits.minIntervalSeconds}
          submitLabel="Save changes"
          error={error}
          onSubmit={async (payload) => {
            setError(null);
            try {
              const { monitorType: _t, ...rest } = payload;
              void _t;
              await api<Monitor>(`/organizations/${orgId}/monitors/${id}`, { method: "PATCH", body: rest });
              qc.invalidateQueries({ queryKey: ["monitor", orgId, id] });
              qc.invalidateQueries({ queryKey: ["monitors", orgId] });
              router.push(`/app/monitors/${id}`);
            } catch (e) {
              setError(errorMessage(e));
            }
          }}
        />
      )}
    </div>
  );
}
