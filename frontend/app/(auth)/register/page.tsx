"use client";

import Link from "next/link";
import { useState } from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { registerSchema } from "@/lib/schemas";
import { Button } from "@/components/ui/button";
import { Field, Input } from "@/components/ui/input";
import { api, errorMessage } from "@/lib/api";

type Form = z.infer<typeof registerSchema>;

export default function RegisterPage() {
  const [done, setDone] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const { register, handleSubmit, formState } = useForm<Form>({ resolver: zodResolver(registerSchema) });

  const onSubmit = async (v: Form) => {
    setError(null);
    try {
      await api("/auth/register", { method: "POST", body: v });
      setDone(true);
    } catch (e) {
      setError(errorMessage(e));
    }
  };

  if (done) {
    return (
      <div className="text-center">
        <h1 className="text-xl font-semibold">Check your inbox</h1>
        <p className="mt-2 text-sm text-muted-foreground">We sent you a link to verify your email address. Once verified, you can sign in.</p>
        <Link href="/login" className="mt-5 inline-block text-sm font-medium text-primary">Go to sign in</Link>
      </div>
    );
  }
  return (
    <>
      <h1 className="text-xl font-semibold">Create your account</h1>
      <p className="mt-1 text-sm text-muted-foreground">Free forever for 5 monitors.</p>
      <form onSubmit={handleSubmit(onSubmit)} className="mt-5 space-y-4" noValidate>
        <Field label="Full name" htmlFor="fullName" error={formState.errors.fullName?.message}>
          <Input id="fullName" autoComplete="name" {...register("fullName")} />
        </Field>
        <Field label="Email" htmlFor="email" error={formState.errors.email?.message}>
          <Input id="email" type="email" autoComplete="email" {...register("email")} />
        </Field>
        <Field label="Password" htmlFor="password" error={formState.errors.password?.message} hint="At least 10 characters.">
          <Input id="password" type="password" autoComplete="new-password" {...register("password")} />
        </Field>
        {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
        <Button type="submit" className="w-full" loading={formState.isSubmitting}>Create account</Button>
      </form>
      <p className="mt-4 text-center text-xs text-muted-foreground">
        By signing up you agree to the <Link href="/terms" className="underline">terms</Link> and <Link href="/privacy" className="underline">privacy policy</Link>.
      </p>
      <p className="mt-3 text-center text-sm">Already have an account? <Link href="/login" className="font-medium text-primary">Sign in</Link></p>
    </>
  );
}
