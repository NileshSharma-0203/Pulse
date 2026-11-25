"use client";

import { useState } from "react";

/** Email subscription for a public status page. The server always answers the same way (no address enumeration). */
export function SubscribeForm({ slug }: { slug: string }) {
  const [email, setEmail] = useState("");
  const [state, setState] = useState<"idle" | "busy" | "sent" | "error">("idle");
  const [message, setMessage] = useState("");
  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setState("busy");
    try {
      const res = await fetch(`/api/v1/public/status/${encodeURIComponent(slug)}/subscribe`, {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-Pulse-Client": "web" },
        body: JSON.stringify({ email }),
      });
      const body = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(body.message || (res.status === 429 ? "Too many requests, try again later." : "Could not subscribe."));
      setMessage(body.message ?? "Check your inbox to confirm the subscription.");
      setState("sent");
    } catch (err) {
      setMessage(err instanceof Error ? err.message : "Could not subscribe.");
      setState("error");
    }
  };
  if (state === "sent") {
    return <p role="status" className="rounded-lg border border-border p-4 text-sm">{message}</p>;
  }
  return (
    <form onSubmit={submit} className="flex flex-col gap-2 rounded-lg border border-border p-4 sm:flex-row sm:items-end" aria-label="Subscribe to updates">
      <label className="flex-1 text-sm">
        <span className="mb-1.5 block font-medium">Get incident and maintenance updates by email</span>
        <input
          type="email"
          required
          autoComplete="email"
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          placeholder="you@example.com"
          className="h-9 w-full rounded-md border border-input bg-background px-3 text-sm"
        />
      </label>
      <button type="submit" disabled={state === "busy"} className="h-9 rounded-md bg-primary px-4 text-sm font-medium text-primary-foreground disabled:opacity-60">
        {state === "busy" ? "Subscribing…" : "Subscribe"}
      </button>
      {state === "error" && <p role="alert" className="text-sm text-destructive sm:basis-full">{message}</p>}
    </form>
  );
}
