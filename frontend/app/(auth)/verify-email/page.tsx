"use client";

import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { Suspense, useEffect, useRef, useState } from "react";
import { api, errorMessage } from "@/lib/api";

function Verify() {
  const token = useSearchParams().get("token");
  const [state, setState] = useState<{ ok: boolean; msg: string } | null>(null);
  const ran = useRef(false);
  useEffect(() => {
    if (!token || ran.current) return;
    ran.current = true;
    api<{ message: string }>("/auth/verify-email", { method: "POST", body: { token } })
      .then((r) => setState({ ok: true, msg: r.message }))
      .catch((e) => setState({ ok: false, msg: errorMessage(e) }));
  }, [token]);
  return (
    <div className="text-center">
      <h1 className="text-xl font-semibold">Email verification</h1>
      <p className="mt-2 text-sm text-muted-foreground" role="status">{!token ? "Missing token." : state ? state.msg : "Verifying…"}</p>
      {state?.ok && <Link href="/login" className="mt-5 inline-block text-sm font-medium text-primary">Sign in</Link>}
    </div>
  );
}

export default function VerifyEmailPage() {
  return <Suspense><Verify /></Suspense>;
}
