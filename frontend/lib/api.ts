import type { ApiErrorBody, AuthResponse } from "./types";

export class ApiError extends Error {
  constructor(
    public status: number,
    public body: ApiErrorBody,
  ) {
    super(body.message || `Request failed (${status})`);
  }
}

/**
 * The access token lives only in memory (never localStorage) so XSS cannot exfiltrate a
 * long-lived credential. The refresh token is an HttpOnly cookie the browser sends to /api/v1/auth.
 */
let accessToken: string | null = null;
let refreshing: Promise<AuthResponse | null> | null = null;
const listeners = new Set<(auth: AuthResponse | null) => void>();

export function setAccessToken(token: string | null) {
  accessToken = token;
}

export function getAccessToken() {
  return accessToken;
}

export function onAuthChange(fn: (auth: AuthResponse | null) => void) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

/** Single-flight refresh: concurrent 401s share one refresh request (refresh tokens rotate). */
export function refreshSession(): Promise<AuthResponse | null> {
  if (!refreshing) {
    refreshing = fetch("/api/v1/auth/refresh", {
      method: "POST",
      credentials: "same-origin",
      headers: { "X-Pulse-Client": "web" },
    })
      .then(async (res) => {
        if (!res.ok) return null;
        return (await res.json()) as AuthResponse;
      })
      .catch(() => null)
      .then((auth) => {
        accessToken = auth?.accessToken ?? null;
        listeners.forEach((l) => l(auth));
        return auth;
      })
      .finally(() => {
        refreshing = null;
      });
  }
  return refreshing;
}

type Options = Omit<RequestInit, "body"> & { body?: unknown; raw?: boolean; retry?: boolean };

export async function api<T = unknown>(path: string, opts: Options = {}): Promise<T> {
  const { body, raw, retry = true, headers, ...rest } = opts;
  const h: Record<string, string> = { "X-Pulse-Client": "web", ...(headers as Record<string, string>) };
  if (body !== undefined) h["Content-Type"] = "application/json";
  if (accessToken) h["Authorization"] = `Bearer ${accessToken}`;
  const res = await fetch(`/api/v1${path}`, {
    ...rest,
    headers: h,
    credentials: "same-origin",
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (res.status === 401 && retry && !path.startsWith("/auth/")) {
    const auth = await refreshSession();
    if (auth) return api<T>(path, { ...opts, retry: false });
  }
  if (!res.ok) {
    let err: ApiErrorBody;
    try {
      err = await res.json();
    } catch {
      err = { code: "http_error", message: `Request failed (${res.status})` };
    }
    throw new ApiError(res.status, err);
  }
  if (raw) return res as unknown as T;
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

export function errorMessage(e: unknown): string {
  if (e instanceof ApiError) {
    const fields = e.body.fieldErrors ? Object.entries(e.body.fieldErrors).map(([k, v]) => `${k} ${v}`).join(", ") : "";
    return fields ? `${e.message}: ${fields}` : e.message;
  }
  return e instanceof Error ? e.message : "Something went wrong";
}
