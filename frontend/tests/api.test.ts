import { api, ApiError, errorMessage, setAccessToken } from "@/lib/api";

describe("api client", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    setAccessToken(null);
  });

  it("sends the bearer token and client header", async () => {
    setAccessToken("tok");
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(JSON.stringify({ ok: true }), { status: 200 }));
    const res = await api<{ ok: boolean }>("/organizations");
    expect(res.ok).toBe(true);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe("/api/v1/organizations");
    expect((init!.headers as Record<string, string>).Authorization).toBe("Bearer tok");
    expect((init!.headers as Record<string, string>)["X-Pulse-Client"]).toBe("web");
  });

  it("refreshes once on 401 and retries", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(new Response("{}", { status: 401 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ accessToken: "new", expiresIn: 900, user: { id: "u" } }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify([1]), { status: 200 }));
    const res = await api<number[]>("/organizations");
    expect(res).toEqual([1]);
    expect(fetchMock.mock.calls[1][0]).toBe("/api/v1/auth/refresh");
    expect(((fetchMock.mock.calls[2][1]!).headers as Record<string, string>).Authorization).toBe("Bearer new");
  });

  it("raises typed errors with field details", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(JSON.stringify({ code: "validation_failed", message: "Request validation failed", fieldErrors: { name: "must not be blank" } }), { status: 400 }));
    const err = await api("/auth/register", { method: "POST", body: {} }).catch((e) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect(errorMessage(err)).toBe("Request validation failed: name must not be blank");
  });
});
