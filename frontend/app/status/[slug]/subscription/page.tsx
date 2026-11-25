"use client";

import Link from "next/link";
import { useParams, useSearchParams } from "next/navigation";
import { Suspense, useCallback, useEffect, useState } from "react";
import type { SubscriptionPreferences } from "@/lib/types";

async function call<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(`/api/v1/public/status/subscriptions${path}`, {
    ...init,
    headers: { "Content-Type": "application/json", "X-Pulse-Client": "web" },
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(body.message || "This link is invalid or has expired.");
  return body as T;
}

/** Landing page for the links in subscription emails: ?confirm=<token> (double opt-in) or ?manage=<token>. */
function Subscription() {
  const { slug } = useParams<{ slug: string }>();
  const params = useSearchParams();
  const confirmToken = params.get("confirm");
  const [manageToken] = useState(params.get("manage"));
  const [prefs, setPrefs] = useState<SubscriptionPreferences | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saved, setSaved] = useState(false);

  useEffect(() => {
    // Tokens are credentials: drop them from the address bar (and so from history and Referer).
    if (confirmToken || params.get("manage")) history.replaceState(null, "", window.location.pathname);
    const run = async () => {
      try {
        if (confirmToken) {
          // Confirmation is a POST triggered by the page, so link scanners that only GET cannot confirm.
          setPrefs(await call<SubscriptionPreferences>("/confirm", { method: "POST", body: JSON.stringify({ token: confirmToken }) }));
        } else if (manageToken) {
          setPrefs(await call<SubscriptionPreferences>(`/${encodeURIComponent(manageToken)}`));
        } else {
          setError("This link is incomplete.");
        }
      } catch (e) {
        setError((e as Error).message);
      }
    };
    run();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const update = useCallback(async (patch: Partial<SubscriptionPreferences>) => {
    if (!manageToken) return;
    setSaved(false);
    try {
      setPrefs(await call<SubscriptionPreferences>(`/${encodeURIComponent(manageToken)}`, { method: "PATCH", body: JSON.stringify(patch) }));
      setSaved(true);
    } catch (e) {
      setError((e as Error).message);
    }
  }, [manageToken]);

  const unsubscribe = async () => {
    if (!manageToken) return;
    try {
      setPrefs(await call<SubscriptionPreferences>(`/${encodeURIComponent(manageToken)}/unsubscribe`, { method: "POST" }));
    } catch (e) {
      setError((e as Error).message);
    }
  };

  return (
    <main id="main" className="mx-auto max-w-lg px-4 py-16">
      <h1 className="text-2xl font-semibold">Status updates</h1>
      {error && <p role="alert" className="mt-4 rounded-lg border border-destructive/40 p-4 text-sm">{error}</p>}
      {!error && !prefs && <p className="mt-4 text-sm text-muted-foreground" role="status">Loading…</p>}
      {prefs && (
        <div className="mt-4 space-y-4 rounded-lg border border-border p-5 text-sm">
          <p>
            <span className="font-medium">{prefs.email}</span> {prefs.unsubscribed ? "is unsubscribed from" : confirmToken ? "is now subscribed to" : "receives updates from"}{" "}
            <Link className="font-medium text-primary underline" href={`/status/${prefs.statusPageSlug ?? slug}`}>{prefs.statusPageName}</Link>.
          </p>
          {confirmToken && !prefs.unsubscribed && <p className="text-muted-foreground">Each email includes a link to change preferences or unsubscribe.</p>}
          {manageToken && !prefs.unsubscribed && (
            <>
              <fieldset className="space-y-2">
                <legend className="mb-1 font-medium">Notify me about</legend>
                <label className="flex items-center gap-2"><input type="checkbox" checked={prefs.notifyIncidents} onChange={(e) => update({ notifyIncidents: e.target.checked })} />Incidents</label>
                <label className="flex items-center gap-2"><input type="checkbox" checked={prefs.notifyMaintenance} onChange={(e) => update({ notifyMaintenance: e.target.checked })} />Scheduled maintenance</label>
              </fieldset>
              {saved && <p role="status" className="text-success">Preferences saved.</p>}
              <button onClick={unsubscribe} className="text-destructive underline">Unsubscribe from all updates</button>
            </>
          )}
        </div>
      )}
    </main>
  );
}

export default function SubscriptionPage() {
  return <Suspense><Subscription /></Suspense>;
}
