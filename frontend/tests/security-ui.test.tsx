import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { timingSegments, TimingBreakdown } from "@/components/timing-breakdown";
import { CodeInput, RecoveryCodes } from "@/features/two-factor";
import type { HealthCheck } from "@/lib/types";

const base: HealthCheck = {
  id: "1", checkedAt: "2026-01-01T00:00:00Z", successful: true, responseTimeMs: 200, httpStatusCode: 200,
  dnsTimeMs: 10, connectionTimeMs: 20, tlsTimeMs: 30, ttfbMs: 100, responseSizeBytes: 10,
  errorType: null, errorMessage: null, region: "local", inMaintenance: false,
};

describe("timing breakdown", () => {
  it("splits a check into phases with the remainder as transfer", () => {
    expect(timingSegments(base).map((s) => [s.key, s.ms])).toEqual([["dns", 10], ["connect", 20], ["tls", 30], ["ttfb", 100], ["transfer", 40]]);
  });
  it("omits unmeasured phases instead of showing zeros", () => {
    const plain = timingSegments({ ...base, tlsTimeMs: null, responseTimeMs: 130 });
    expect(plain.map((s) => s.key)).toEqual(["dns", "connect", "ttfb"]);
    expect(timingSegments({ ...base, dnsTimeMs: null, connectionTimeMs: null, tlsTimeMs: null, ttfbMs: null })).toEqual([]);
  });
  it("renders an accessible summary", () => {
    render(<TimingBreakdown check={base} />);
    expect(screen.getByRole("img")).toHaveAttribute("aria-label", "DNS 10 ms, Connect 20 ms, TLS 30 ms, Server 100 ms, Transfer 40 ms");
  });
  it("explains when no phases exist", () => {
    render(<TimingBreakdown check={{ ...base, dnsTimeMs: null, connectionTimeMs: null, tlsTimeMs: null, ttfbMs: null }} />);
    expect(screen.getByText(/No phase timings/)).toBeInTheDocument();
  });
});

describe("two-factor inputs", () => {
  function Harness() {
    const [v, setV] = useState("");
    return <><CodeInput id="c" value={v} onChange={setV} /><output>{v}</output></>;
  }
  it("accepts only six digits", async () => {
    render(<Harness />);
    const input = screen.getByRole("textbox");
    expect(input).toHaveAttribute("autocomplete", "one-time-code");
    await userEvent.type(input, "12 a34-5678");
    expect(screen.getByRole("status")).toHaveTextContent("123456");
  });
  it("shows every recovery code once with an explicit acknowledgement", async () => {
    const done = vi.fn();
    render(<RecoveryCodes codes={["aaaaa-11111", "bbbbb-22222"]} onDone={done} />);
    expect(screen.getAllByRole("listitem").map((li) => li.textContent)).toEqual(["aaaaa-11111", "bbbbb-22222"]);
    expect(screen.getByText(/will not be shown again/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "I have saved them" }));
    expect(done).toHaveBeenCalled();
  });
});

import { FindingItem } from "@/features/faultlens";
describe("FaultLens finding", () => {
  it("shows confidence and the evidence behind a finding", () => {
    render(<ul><FindingItem f={{ kind: "FAILURE_LOCATION", phase: "SERVER", title: "The server answers with errors or too slowly", detail: "5xx", confidence: "HIGH", evidence: { failures: 27, httpStatuses: { "503": 25 } } }} /></ul>);
    expect(screen.getByText("high confidence")).toBeInTheDocument();
    expect(screen.getByText("failures: 27")).toBeInTheDocument();
    expect(screen.getByText("http statuses: 503 25")).toBeInTheDocument();
  });
});
