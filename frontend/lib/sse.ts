"use client";

import { useEffect, useRef } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { getAccessToken, refreshSession } from "./api";

/**
 * Live updates over Server-Sent Events. EventSource cannot send an Authorization header, so we
 * stream with fetch() and parse the text/event-stream format ourselves. Reconnects with backoff.
 */
export function useLiveEvents(orgId: string | null, onEvent?: (type: string, data: unknown) => void) {
  const qc = useQueryClient();
  const callback = useRef(onEvent);
  useEffect(() => { callback.current = onEvent; }, [onEvent]);
  useEffect(() => {
    if (!orgId) return;
    let stopped = false;
    let controller: AbortController | null = null;
    let attempt = 0;

    const handle = (type: string, data: unknown) => {
      callback.current?.(type, data);
      if (type.startsWith("MONITOR") || type === "HEALTH_CHECK_COMPLETED") {
        qc.invalidateQueries({ queryKey: ["monitors", orgId] });
        qc.invalidateQueries({ queryKey: ["overview", orgId] });
        const id = (data as { monitorId?: string })?.monitorId;
        if (id) {
          qc.invalidateQueries({ queryKey: ["monitor", orgId, id] });
          qc.invalidateQueries({ queryKey: ["checks", orgId, id] });
        }
      }
      if (type.startsWith("INCIDENT")) {
        qc.invalidateQueries({ queryKey: ["incidents", orgId] });
        qc.invalidateQueries({ queryKey: ["overview", orgId] });
        const id = (data as { incidentId?: string })?.incidentId;
        if (id) qc.invalidateQueries({ queryKey: ["incident", orgId, id] });
      }
      if (type === "NOTIFICATION") qc.invalidateQueries({ queryKey: ["notifications", orgId] });
    };

    const connect = async () => {
      while (!stopped) {
        controller = new AbortController();
        try {
          let token = getAccessToken();
          if (!token) token = (await refreshSession())?.accessToken ?? null;
          const res = await fetch(`/api/v1/organizations/${orgId}/events/stream`, {
            headers: { Authorization: `Bearer ${token}`, Accept: "text/event-stream" },
            signal: controller.signal,
          });
          if (res.status === 401) await refreshSession();
          if (!res.ok || !res.body) throw new Error(`stream ${res.status}`);
          attempt = 0;
          const reader = res.body.getReader();
          const decoder = new TextDecoder();
          let buf = "";
          for (;;) {
            const { done, value } = await reader.read();
            if (done) break;
            buf += decoder.decode(value, { stream: true });
            let idx;
            while ((idx = buf.indexOf("\n\n")) >= 0) {
              const block = buf.slice(0, idx);
              buf = buf.slice(idx + 2);
              let type = "message";
              const dataLines: string[] = [];
              for (const line of block.split("\n")) {
                if (line.startsWith("event:")) type = line.slice(6).trim();
                else if (line.startsWith("data:")) dataLines.push(line.slice(5));
              }
              if (!dataLines.length) continue;
              try {
                handle(type, JSON.parse(dataLines.join("\n")));
              } catch {
                handle(type, null);
              }
            }
          }
        } catch {
          /* reconnect below */
        }
        if (stopped) return;
        attempt++;
        await new Promise((r) => setTimeout(r, Math.min(30_000, 1000 * 2 ** Math.min(attempt, 5))));
      }
    };
    connect();
    return () => {
      stopped = true;
      controller?.abort();
    };
  }, [orgId, qc]);
}
