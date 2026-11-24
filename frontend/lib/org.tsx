"use client";

import { createContext, useContext, useEffect, useMemo, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "./api";
import type { Organization, Role } from "./types";

interface OrgState {
  orgs: Organization[];
  org: Organization | null;
  orgId: string | null;
  setOrgId: (id: string) => void;
  loading: boolean;
  can: (min: Role) => boolean;
}

const OrgContext = createContext<OrgState | null>(null);
const RANK: Record<Role, number> = { VIEWER: 0, DEVELOPER: 1, ADMIN: 2, OWNER: 3 };

export function hasRole(role: Role | null | undefined, min: Role) {
  return role != null && RANK[role] >= RANK[min];
}

export function OrgProvider({ children }: { children: React.ReactNode }) {
  const { data: orgs = [], isLoading } = useQuery({
    queryKey: ["orgs"],
    queryFn: () => api<Organization[]>("/organizations"),
  });
  const [orgId, setOrgIdState] = useState<string | null>(null);

  useEffect(() => {
    if (!orgs.length) return;
    let saved: string | null = null;
    try {
      saved = localStorage.getItem("pulse.org");
    } catch {
      /* ignore */
    }
    const valid = orgs.find((o) => o.id === (orgId ?? saved));
    setOrgIdState(valid ? valid.id : orgs[0].id);
  }, [orgs, orgId]);

  const value = useMemo<OrgState>(() => {
    const org = orgs.find((o) => o.id === orgId) ?? null;
    return {
      orgs,
      org,
      orgId: org?.id ?? null,
      loading: isLoading,
      setOrgId: (id: string) => {
        setOrgIdState(id);
        try {
          localStorage.setItem("pulse.org", id);
        } catch {
          /* ignore */
        }
      },
      can: (min: Role) => hasRole(org?.role, min),
    };
  }, [orgs, orgId, isLoading]);

  return <OrgContext.Provider value={value}>{children}</OrgContext.Provider>;
}

export function useOrg() {
  const ctx = useContext(OrgContext);
  if (!ctx) throw new Error("useOrg must be used inside OrgProvider");
  return ctx;
}

/** Returns the current org id, asserting it is present (pages render only after it resolves). */
export function useOrgId(): string {
  const { orgId } = useOrg();
  return orgId ?? "";
}
