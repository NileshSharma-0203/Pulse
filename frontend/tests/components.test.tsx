import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { StatusBadge, SeverityBadge } from "@/components/status";
import { UptimeBars, uptimeColor } from "@/components/charts";
import { Button } from "@/components/ui/button";
import { EmptyState, ErrorState } from "@/components/ui/misc";
import { hasRole } from "@/lib/org";

describe("components", () => {
  it("renders monitor status labels", () => {
    render(<StatusBadge status="DOWN" />);
    expect(screen.getByText("Down")).toBeInTheDocument();
  });
  it("renders severity", () => {
    render(<SeverityBadge severity="CRITICAL" />);
    expect(screen.getByText("Critical")).toBeInTheDocument();
  });
  it("colors uptime bars by threshold", () => {
    expect(uptimeColor(null)).toBe("bg-muted");
    expect(uptimeColor(100)).toBe("bg-success");
    expect(uptimeColor(97)).toBe("bg-warning");
    expect(uptimeColor(80)).toBe("bg-destructive");
    render(<UptimeBars days={[{ date: "2026-01-01", uptimePercentage: 99.5, downtimeSeconds: 10, incidents: 1 }]} />);
    expect(screen.getAllByRole("listitem")).toHaveLength(1);
    expect(screen.getByLabelText("2026-01-01 99.50 percent")).toBeInTheDocument();
  });
  it("disables loading buttons", async () => {
    const onClick = vi.fn();
    render(<Button loading onClick={onClick}>Save</Button>);
    const btn = screen.getByRole("button", { name: "Save" });
    expect(btn).toBeDisabled();
    await userEvent.click(btn);
    expect(onClick).not.toHaveBeenCalled();
  });
  it("renders empty and error states", async () => {
    const retry = vi.fn();
    render(<><EmptyState title="Nothing here" /><ErrorState message="boom" onRetry={retry} /></>);
    expect(screen.getByText("Nothing here")).toBeInTheDocument();
    expect(screen.getByRole("alert")).toHaveTextContent("boom");
    await userEvent.click(screen.getByText("Try again"));
    expect(retry).toHaveBeenCalled();
  });
  it("checks role hierarchy for permission-based rendering", () => {
    expect(hasRole("ADMIN", "DEVELOPER")).toBe(true);
    expect(hasRole("VIEWER", "DEVELOPER")).toBe(false);
    expect(hasRole(null, "VIEWER")).toBe(false);
  });
});
