"use client";

import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useMutation, useQuery } from "@tanstack/react-query";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { Logo } from "@/components/logo";
import { Button } from "@/components/ui/button";
import { humanize } from "@/lib/format";

export default function InvitationPage() {
  const { token } = useParams<{ token: string }>();
  const { user, loading } = useAuth();
  const router = useRouter();
  const preview = useQuery({ queryKey: ["invitation", token], queryFn: () => api<{ organizationName: string; email: string; role: string; status: string }>(`/invitations/${token}`) });
  const accept = useMutation({
    mutationFn: () => api<{ id: string }>(`/invitations/${token}/accept`, { method: "POST" }),
    onSuccess: (o) => { try { localStorage.setItem("pulse.org", o.id); } catch { /* ignore */ } router.push("/app"); },
  });
  const decline = useMutation({ mutationFn: () => api(`/invitations/${token}/decline`, { method: "POST" }), onSuccess: () => router.push("/app") });
  const p = preview.data;
  return (
    <main id="main" className="flex min-h-screen flex-col items-center justify-center px-4">
      <div className="mb-8"><Logo /></div>
      <div className="w-full max-w-md rounded-lg border border-border bg-card p-6 text-center">
        {preview.error && <p className="text-sm text-destructive">{errorMessage(preview.error)}</p>}
        {p && (
          <>
            <h1 className="text-xl font-semibold">Join {p.organizationName}</h1>
            <p className="mt-2 text-sm text-muted-foreground">Invitation for <strong>{p.email}</strong> as {humanize(p.role)}.</p>
            {p.status !== "PENDING" ? <p className="mt-4 text-sm text-destructive">This invitation is {p.status.toLowerCase()}.</p>
              : loading ? null : !user ? (
                <div className="mt-5 flex justify-center gap-2">
                  <Link href={`/login?next=/invitations/${token}`}><Button>Sign in to accept</Button></Link>
                  <Link href="/register"><Button variant="outline">Create account</Button></Link>
                </div>
              ) : (
                <div className="mt-5 flex justify-center gap-2">
                  <Button onClick={() => accept.mutate()} loading={accept.isPending}>Accept</Button>
                  <Button variant="outline" onClick={() => decline.mutate()}>Decline</Button>
                </div>
              )}
            {(accept.error || decline.error) && <p className="mt-3 text-sm text-destructive">{errorMessage(accept.error ?? decline.error)}</p>}
          </>
        )}
      </div>
    </main>
  );
}
