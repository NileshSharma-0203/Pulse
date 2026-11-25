"use client";

import { useEffect, useState } from "react";
import { useMutation } from "@tanstack/react-query";
import QRCode from "qrcode";
import { ShieldCheck } from "lucide-react";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import type { MfaSetup, User } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, Input } from "@/components/ui/input";
import { Badge } from "@/components/ui/misc";
import { useToast } from "@/components/ui/toast";

/** Six-digit TOTP input: numeric keyboard on phones, one-time-code autofill, spaces stripped. */
export function CodeInput(props: { id: string; value: string; onChange: (v: string) => void; autoFocus?: boolean }) {
  return (
    <Input
      id={props.id}
      inputMode="numeric"
      autoComplete="one-time-code"
      pattern="[0-9]*"
      maxLength={6}
      autoFocus={props.autoFocus}
      value={props.value}
      onChange={(e) => props.onChange(e.target.value.replace(/\D/g, "").slice(0, 6))}
      className="font-mono tracking-[0.3em]"
      placeholder="123456"
    />
  );
}

export function RecoveryCodes({ codes, onDone }: { codes: string[]; onDone: () => void }) {
  const [copied, setCopied] = useState(false);
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(codes.join("\n"));
      setCopied(true);
    } catch {
      /* clipboard may be blocked; the codes are visible to copy by hand */
    }
  };
  return (
    <div className="space-y-3" data-testid="recovery-codes">
      <p className="text-sm text-muted-foreground">
        Store these recovery codes somewhere safe. Each works once if you lose your authenticator. They will not be shown again.
      </p>
      <ul className="grid grid-cols-2 gap-2 rounded-md border border-border bg-muted/40 p-3 font-mono text-sm">
        {codes.map((c) => <li key={c}>{c}</li>)}
      </ul>
      <div className="flex gap-2">
        <Button variant="outline" onClick={copy}>{copied ? "Copied" : "Copy codes"}</Button>
        <Button onClick={onDone}>I have saved them</Button>
      </div>
    </div>
  );
}

type Stage = { kind: "idle" } | { kind: "setup"; setup: MfaSetup; qr: string } | { kind: "codes"; codes: string[] } | { kind: "disable" } | { kind: "regenerate" };

export function TwoFactorCard() {
  const { user, setUser } = useAuth();
  const toast = useToast();
  const [stage, setStage] = useState<Stage>({ kind: "idle" });
  const [code, setCode] = useState("");
  const [password, setPassword] = useState("");
  const [recovery, setRecovery] = useState("");
  const enabled = !!user?.twoFactorEnabled;

  useEffect(() => {
    setCode("");
    setPassword("");
    setRecovery("");
  }, [stage.kind]);

  const begin = useMutation({
    mutationFn: async () => {
      const setup = await api<MfaSetup>("/auth/mfa/setup", { method: "POST" });
      // Rendered locally: the secret never leaves the browser for a third-party QR service.
      const qr = await QRCode.toDataURL(setup.otpauthUri, { margin: 1, width: 192, errorCorrectionLevel: "M" });
      return { setup, qr };
    },
    onSuccess: ({ setup, qr }) => setStage({ kind: "setup", setup, qr }),
  });
  const markEnabled = (on: boolean) => user && setUser({ ...(user as User), twoFactorEnabled: on });
  const enable = useMutation({
    mutationFn: () => api<{ recoveryCodes: string[] }>("/auth/mfa/enable", { method: "POST", body: { code } }),
    onSuccess: (r) => {
      markEnabled(true);
      setStage({ kind: "codes", codes: r.recoveryCodes });
    },
  });
  const disable = useMutation({
    mutationFn: () => api("/auth/mfa/disable", { method: "POST", body: { code: code || null, recoveryCode: recovery || null, password: password || null } }),
    onSuccess: () => {
      markEnabled(false);
      setStage({ kind: "idle" });
      toast({ title: "Two-factor authentication turned off", tone: "success" });
    },
  });
  const regenerate = useMutation({
    mutationFn: () => api<{ recoveryCodes: string[] }>("/auth/mfa/recovery-codes", { method: "POST", body: { code } }),
    onSuccess: (r) => setStage({ kind: "codes", codes: r.recoveryCodes }),
  });
  const error = begin.error ?? enable.error ?? disable.error ?? regenerate.error;

  return (
    <Card>
      <CardHeader>
        <div className="flex items-center justify-between gap-3">
          <CardTitle className="flex items-center gap-2"><ShieldCheck className="h-4 w-4" />Two-factor authentication</CardTitle>
          <Badge tone={enabled ? "success" : "neutral"}>{enabled ? "On" : "Off"}</Badge>
        </div>
        <CardDescription>Require a code from an authenticator app (1Password, Google Authenticator, Authy…) when signing in.</CardDescription>
      </CardHeader>
      <CardContent className="space-y-4">
        {stage.kind === "idle" && !enabled && (
          <Button onClick={() => begin.mutate()} loading={begin.isPending}>Set up two-factor authentication</Button>
        )}
        {stage.kind === "idle" && enabled && (
          <div className="flex flex-wrap gap-2">
            <Button variant="outline" onClick={() => setStage({ kind: "regenerate" })}>New recovery codes</Button>
            <Button variant="outline" onClick={() => setStage({ kind: "disable" })}>Turn off</Button>
          </div>
        )}

        {stage.kind === "setup" && (
          <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); enable.mutate(); }}>
            <div className="flex flex-col gap-4 sm:flex-row sm:items-start">
              {/* eslint-disable-next-line @next/next/no-img-element -- data: URL generated in the browser */}
              <img src={stage.qr} alt="QR code for your authenticator app" width={192} height={192} className="rounded-md bg-white p-2" />
              <div className="space-y-2 text-sm">
                <p>1. Scan the QR code with your authenticator app.</p>
                <p className="text-muted-foreground">Can&apos;t scan? Enter this key manually:</p>
                <code data-testid="totp-secret" className="block break-all rounded bg-muted px-2 py-1 font-mono text-xs">{stage.setup.secret}</code>
                <p>2. Enter the 6-digit code it shows.</p>
              </div>
            </div>
            <Field label="Verification code" htmlFor="mfa-enable-code"><CodeInput id="mfa-enable-code" value={code} onChange={setCode} autoFocus /></Field>
            <div className="flex gap-2">
              <Button type="submit" loading={enable.isPending} disabled={code.length !== 6}>Turn on</Button>
              <Button type="button" variant="ghost" onClick={() => setStage({ kind: "idle" })}>Cancel</Button>
            </div>
          </form>
        )}

        {stage.kind === "codes" && <RecoveryCodes codes={stage.codes} onDone={() => setStage({ kind: "idle" })} />}

        {stage.kind === "regenerate" && (
          <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); regenerate.mutate(); }}>
            <p className="text-sm text-muted-foreground">Your old recovery codes stop working immediately.</p>
            <Field label="Authenticator code" htmlFor="mfa-regen-code"><CodeInput id="mfa-regen-code" value={code} onChange={setCode} autoFocus /></Field>
            <div className="flex gap-2">
              <Button type="submit" loading={regenerate.isPending} disabled={code.length !== 6}>Generate new codes</Button>
              <Button type="button" variant="ghost" onClick={() => setStage({ kind: "idle" })}>Cancel</Button>
            </div>
          </form>
        )}

        {stage.kind === "disable" && (
          <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); disable.mutate(); }}>
            {user?.hasPassword && (
              <Field label="Password" htmlFor="mfa-off-pw"><Input id="mfa-off-pw" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} /></Field>
            )}
            <Field label="Authenticator code" htmlFor="mfa-off-code" hint="Or use a recovery code below"><CodeInput id="mfa-off-code" value={code} onChange={setCode} /></Field>
            <Field label="Recovery code" htmlFor="mfa-off-rc"><Input id="mfa-off-rc" autoComplete="off" value={recovery} onChange={(e) => setRecovery(e.target.value)} placeholder="xxxxx-xxxxx" /></Field>
            <div className="flex gap-2">
              <Button type="submit" variant="destructive" loading={disable.isPending} disabled={code.length !== 6 && !recovery}>Turn off two-factor</Button>
              <Button type="button" variant="ghost" onClick={() => setStage({ kind: "idle" })}>Cancel</Button>
            </div>
          </form>
        )}
        {error && <p role="alert" className="text-sm text-destructive">{errorMessage(error)}</p>}
      </CardContent>
    </Card>
  );
}
