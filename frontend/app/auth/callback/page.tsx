"use client";

import { useRouter } from "next/navigation";
import { useEffect } from "react";
import { useAuth } from "@/lib/auth";

/** OAuth lands here after the backend set the refresh cookie; AuthProvider exchanges it for a session. */
export default function OAuthCallback() {
  const { user, loading } = useAuth();
  const router = useRouter();
  useEffect(() => {
    if (loading) return;
    router.replace(user ? "/app" : "/login?error=oauth");
  }, [user, loading, router]);
  return <p className="p-10 text-center text-sm text-muted-foreground">Signing you in…</p>;
}
