"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";
import { api, onAuthChange, refreshSession, setAccessToken } from "./api";
import type { AuthResponse, User } from "./types";

interface AuthState {
  user: User | null;
  loading: boolean;
  /** Resolves to an MFA challenge token when the account has two-factor authentication on. */
  login: (email: string, password: string) => Promise<{ mfaToken: string } | void>;
  verifyMfa: (mfaToken: string, answer: { code?: string; recoveryCode?: string }) => Promise<void>;
  logout: () => Promise<void>;
  setUser: (u: User) => void;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    const off = onAuthChange((a) => setUser(a?.user ?? null));
    refreshSession().finally(() => setLoading(false));
    return () => {
      off();
    };
  }, []);

  const login = useCallback(async (email: string, password: string) => {
    const res = await api<AuthResponse>("/auth/login", { method: "POST", body: { email, password } });
    if (res.mfaRequired && res.mfaToken) return { mfaToken: res.mfaToken };
    setAccessToken(res.accessToken);
    setUser(res.user);
  }, []);

  const verifyMfa = useCallback(async (mfaToken: string, answer: { code?: string; recoveryCode?: string }) => {
    const res = await api<AuthResponse>("/auth/mfa/verify", { method: "POST", body: { mfaToken, ...answer } });
    setAccessToken(res.accessToken);
    setUser(res.user);
  }, []);

  const logout = useCallback(async () => {
    try {
      await api("/auth/logout", { method: "POST" });
    } finally {
      setAccessToken(null);
      setUser(null);
      try {
        localStorage.removeItem("pulse.org");
      } catch {
        /* storage may be unavailable */
      }
    }
  }, []);

  const value = useMemo(() => ({ user, loading, login, verifyMfa, logout, setUser }), [user, loading, login, verifyMfa, logout]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

const PRERENDER_STATE: AuthState = {
  user: null,
  loading: true,
  login: async () => {},
  verifyMfa: async () => {},
  logout: async () => {},
  setUser: () => {},
};

/** Outside the provider (e.g. during static prerendering) this reports a "loading" session. */
export function useAuth() {
  return useContext(AuthContext) ?? PRERENDER_STATE;
}
