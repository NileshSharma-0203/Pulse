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

const schema = z.object({ email: z.string().email("Enter a valid email"), password: z.string().min(1, "Required") });
type Form = z.infer<typeof schema>;

const OAUTH_ERRORS: Record<string, string> = {
  oauth: "Sign-in with that provider failed. Please try again.",
  oauth_email_unverified: "Your provider account has no verified email address.",
};

function LoginForm() {
  const { login, user } = useAuth();
  const router = useRouter();
  const params = useSearchParams();
  const [error, setError] = useState<string | null>(OAUTH_ERRORS[params.get("error") ?? ""] ?? null);
  const [unverified, setUnverified] = useState<string | null>(null);
  const { data: providers = [] } = useQuery({ queryKey: ["providers"], queryFn: () => api<string[]>("/auth/providers") });
  const { register, handleSubmit, formState } = useForm<Form>({ resolver: zodResolver(schema) });

  useEffect(() => {
    if (user) router.replace(params.get("next") ?? "/app");
  }, [user, router, params]);

  const onSubmit = async (v: Form) => {
    setError(null);
    setUnverified(null);
    try {
      await login(v.email, v.password);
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
