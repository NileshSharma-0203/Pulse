/**
 * Same-origin proxy from the Next.js server to the Pulse API, resolved at *runtime* from
 * BACKEND_URL (next.config rewrites are frozen at build time, which breaks container images).
 * Streams request and response bodies, so Server-Sent Events work, and passes redirects and
 * Set-Cookie through untouched. In AWS the ALB routes /api/* straight to the API service and
 * this handler is only a fallback.
 */
export const dynamic = "force-dynamic";
export const runtime = "nodejs";

const HOP_BY_HOP = new Set(["connection", "keep-alive", "transfer-encoding", "te", "trailer", "upgrade", "host", "content-length"]);

async function proxy(req: Request, { params }: { params: Promise<{ path: string[] }> }) {
  const backend = process.env.BACKEND_URL || "http://localhost:8080";
  const { path } = await params;
  const url = new URL(req.url);
  const target = `${backend}/api/${path.map(encodeURIComponent).join("/")}${url.search}`;

  const headers = new Headers();
  req.headers.forEach((v, k) => {
    if (!HOP_BY_HOP.has(k.toLowerCase())) headers.set(k, v);
  });
  // A same-origin browser request is not cross-origin from the user's point of view; drop Origin so
  // the API's CORS check does not reject it. Foreign origins are forwarded and still rejected.
  const origin = headers.get("origin");
  const host = req.headers.get("x-forwarded-host") ?? req.headers.get("host");
  if (origin && host) {
    try {
      if (new URL(origin).host === host) headers.delete("origin");
    } catch {
      /* malformed Origin: forward as-is and let the API reject it */
    }
  }
  if (host) headers.set("x-forwarded-host", host);
  headers.set("x-forwarded-proto", url.protocol.replace(":", ""));

  const hasBody = !["GET", "HEAD"].includes(req.method);
  let upstream: Response;
  try {
    upstream = await fetch(target, {
      method: req.method,
      headers,
      body: hasBody ? req.body : undefined,
      redirect: "manual",
      cache: "no-store",
      signal: req.signal,
      // @ts-expect-error -- required by Node's fetch when streaming a request body
      duplex: hasBody ? "half" : undefined,
    });
  } catch {
    return Response.json({ code: "bad_gateway", message: "API is unreachable" }, { status: 502 });
  }

  const out = new Headers();
  upstream.headers.forEach((v, k) => {
    if (!HOP_BY_HOP.has(k.toLowerCase()) && k.toLowerCase() !== "set-cookie" && k.toLowerCase() !== "content-encoding") out.set(k, v);
  });
  for (const c of upstream.headers.getSetCookie()) out.append("set-cookie", c);
  if (upstream.headers.get("content-type")?.startsWith("text/event-stream")) {
    out.set("cache-control", "no-cache, no-transform");
    out.set("x-accel-buffering", "no");
  }
  return new Response(upstream.body, { status: upstream.status, statusText: upstream.statusText, headers: out });
}

export { proxy as GET, proxy as POST, proxy as PUT, proxy as PATCH, proxy as DELETE, proxy as HEAD, proxy as OPTIONS };
