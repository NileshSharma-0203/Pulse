import { formatDuration, formatInterval, formatMs, formatPercent, humanize, timeAgo } from "@/lib/format";

describe("format helpers", () => {
  it("formats durations", () => {
    expect(formatDuration(null)).toBe("—");
    expect(formatDuration(42)).toBe("42s");
    expect(formatDuration(125)).toBe("2m 5s");
    expect(formatDuration(3 * 3600 + 120)).toBe("3h 2m");
    expect(formatDuration(2 * 86400 + 3600)).toBe("2d 1h");
  });
  it("formats milliseconds and percentages", () => {
    expect(formatMs(87.4)).toBe("87 ms");
    expect(formatMs(1534)).toBe("1.53 s");
    expect(formatPercent(99.98765, 3)).toBe("99.988%");
    expect(formatPercent(null)).toBe("—");
  });
  it("formats intervals", () => {
    expect(formatInterval(30)).toBe("30s");
    expect(formatInterval(300)).toBe("5m");
    expect(formatInterval(3600)).toBe("1h");
  });
  it("formats relative time", () => {
    const now = Date.parse("2026-01-01T12:00:00Z");
    expect(timeAgo(null)).toBe("never");
    expect(timeAgo("2026-01-01T11:59:58Z", now)).toBe("just now");
    expect(timeAgo("2026-01-01T11:55:00Z", now)).toBe("5m ago");
    expect(timeAgo("2026-01-01T12:10:00Z", now)).toBe("in 10m");
  });
  it("humanizes enum codes", () => {
    expect(humanize("CONNECTION_REFUSED")).toBe("Connection refused");
  });
});
