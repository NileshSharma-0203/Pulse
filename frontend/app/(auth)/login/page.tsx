"use client";

import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { Suspense, useEffect, useState } from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQuery } from "@tanstack/react-query";
import { Button } from "@/components/ui/button";
import { Field, Input } from "@/components/ui/input";
import { useAuth } from "@/lib/auth";
import { api, ApiError, errorMessage } from "@/lib/api";
import { CodeInput } from "@/features/two-factor";

const schema = z.object({ email: z.string().email("Enter a valid email"), password: z.string().min(1, "Required") });
type Form = z.infer<typeof schema>;

const OAUTH_ERRORS: Record<string, string> = {
  oauth: "Sign-in with that provider failed. Please try again.",
  oauth_email_unverified: "Your provider account has no verified email address.",
  suspended: "This account has been suspended. Contact support if you think this is a mistake.",
};

/** Second step for accounts with two-factor authentication: a TOTP code or a single-use recovery code. */
function MfaStep({ mfaToken, onCancel }: { mfaToken: string; onCancel: () => void }) {
  const { verifyMfa } = useAuth();
  const [useRecovery, setUseRecovery] = useState(false);
  const [code, setCode] = useState("");
  const [recovery, setRecovery] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await verifyMfa(mfaToken, useRecovery ? { recoveryCode: recovery.trim() } : { code });
    } catch (err) {
      if (err instanceof ApiError && err.body.code === "mfa_expired") {
        onCancel();
        return;
      }
      setError(errorMessage(err));
      setCode("");
    } finally {
      setBusy(false);
    }
  };
  return (
    <>
      <h1 className="text-xl font-semibold">Two-factor authentication</h1>
      <p className="mt-1 text-sm text-muted-foreground">
        {useRecovery ? "Enter one of your recovery codes." : "Enter the 6-digit code from your authenticator app."}
      </p>
      <form onSubmit={submit} className="mt-5 space-y-4" noValidate>
        {useRecovery ? (
          <Field label="Recovery code" htmlFor="mfa-recovery">
            <Input id="mfa-recovery" autoComplete="off" autoFocus value={recovery} onChange={(e) => setRecovery(e.target.value)} placeholder="xxxxx-xxxxx" />
          </Field>
        ) : (
          <Field label="Authentication code" htmlFor="mfa-code">
            <CodeInput id="mfa-code" value={code} onChange={setCode} autoFocus />
          </Field>
        )}
        {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
        <Button type="submit" className="w-full" loading={busy} disabled={useRecovery ? recovery.trim().length < 8 : code.length !== 6}>Verify</Button>
      </form>
      <div className="mt-4 flex justify-between text-sm">
        <button type="button" className="text-muted-foreground hover:text-foreground" onClick={() => { setUseRecovery(!useRecovery); setError(null); }}>
          {useRecovery ? "Use authenticator code" : "Use a recovery code"}
        </button>
        <button type="button" className="text-muted-foreground hover:text-foreground" onClick={onCancel}>Start over</button>
      </div>
    </>
  );
}

function LoginForm() {
  const { login, user } = useAuth();
  const router = useRouter();
  const params = useSearchParams();
  const [error, setError] = useState<string | null>(OAUTH_ERRORS[params.get("error") ?? ""] ?? null);
  const [unverified, setUnverified] = useState<string | null>(null);
  const [mfaToken, setMfaToken] = useState<string | null>(null);
  const { data: providers = [] } = useQuery({ queryKey: ["providers"], queryFn: () => api<string[]>("/auth/providers") });
  const { register, handleSubmit, formState } = useForm<Form>({ resolver: zodResolver(schema) });

  useEffect(() => {
    // Only same-site relative paths: an absolute "next" would be an open redirect.
    const next = params.get("next");
    if (user) router.replace(next && next.startsWith("/") && !next.startsWith("//") ? next : "/app");
  }, [user, router, params]);

  // OAuth sign-ins for 2FA accounts come back as /login#mfa=<token>. A fragment is never sent to
  // servers or logged in access logs; it is cleared from the address bar straight away.
  useEffect(() => {
    const m = /^#mfa=([A-Za-z0-9_-]+)$/.exec(window.location.hash);
    if (m) {
      setMfaToken(m[1]);
      history.replaceState(null, "", window.location.pathname + window.location.search);
    }
  }, []);

  const onSubmit = async (v: Form) => {
    setError(null);
    setUnverified(null);
    try {
      const r = await login(v.email, v.password);
      if (r?.mfaToken) setMfaToken(r.mfaToken);
    } catch (e) {
      if (e instanceof ApiError && e.body.code === "email_not_verified") setUnverified(v.email);
      setError(errorMessage(e));
    }
  };

  const resend = async () => {
    if (!unverified) return;
    await api("/auth/resend-verification", { method: "POST", body: { email: unverified } }).catch(() => {});
    setError("Verification email sent — check your inbox.");
    setUnverified(null);
  };

  if (mfaToken) {
    return <MfaStep mfaToken={mfaToken} onCancel={() => { setMfaToken(null); setError("Your sign-in expired. Please sign in again."); }} />;
  }

  return (
    <>
      <h1 className="text-xl font-semibold">Sign in</h1>
      <p className="mt-1 text-sm text-muted-foreground">Welcome back to Pulse.</p>
      {providers.length > 0 && (
        <div className="mt-5 grid gap-2">
          {providers.map((p) => (
            <a key={p} href={`/api/v1/auth/oauth/${p}`} className="flex h-9 items-center justify-center rounded-md border border-border text-sm font-medium hover:bg-muted">
              Continue with {p === "github" ? "GitHub" : "Google"}
            </a>
          ))}
          <div className="my-2 flex items-center gap-3 text-xs text-muted-foreground"><span className="h-px flex-1 bg-border" />or<span className="h-px flex-1 bg-border" /></div>
        </div>
      )}
      <form onSubmit={handleSubmit(onSubmit)} className="mt-5 space-y-4" noValidate>
        <Field label="Email" htmlFor="email" error={formState.errors.email?.message}>
          <Input id="email" type="email" autoComplete="email" {...register("email")} />
        </Field>
        <Field label="Password" htmlFor="password" error={formState.errors.password?.message}>
          <Input id="password" type="password" autoComplete="current-password" {...register("password")} />
        </Field>
        {error && (
          <p role="alert" className="text-sm text-destructive">
            {error} {unverified && <button type="button" onClick={resend} className="font-medium underline">Resend link</button>}
          </p>
        )}
        <Button type="submit" className="w-full" loading={formState.isSubmitting}>Sign in</Button>
      </form>
      <div className="mt-4 flex justify-between text-sm">
        <Link href="/forgot-password" className="text-muted-foreground hover:text-foreground">Forgot password?</Link>
        <Link href="/register" className="font-medium text-primary">Create account</Link>
      </div>
    </>
  );
}

export default function LoginPage() {
  return <Suspense><LoginForm /></Suspense>;
}
