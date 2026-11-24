import { expect, test } from "@playwright/test";

/**
 * Primary user journey against a running stack (docker compose up). Requires:
 *  - E2E_BASE_URL (default http://localhost:3000)
 *  - MAILPIT_URL (default http://localhost:8025) to read the verification email
 *  - E2E_TARGET_URL: an endpoint Pulse may monitor (default http://e2e-target/health in compose)
 */
const MAILPIT = process.env.MAILPIT_URL ?? "http://localhost:8025";
const TARGET = process.env.E2E_TARGET_URL ?? "http://e2e-target/health";

async function latestLink(request: import("@playwright/test").APIRequestContext, to: string, path: string) {
  for (let i = 0; i < 20; i++) {
    const list = await (await request.get(`${MAILPIT}/api/v1/search?query=to:${encodeURIComponent(to)}`)).json();
    const id = list.messages?.[0]?.ID;
    if (id) {
      const msg = await (await request.get(`${MAILPIT}/api/v1/message/${id}`)).json();
      const m = (msg.Text as string).match(new RegExp(`https?://\\S+${path}\\S+`));
      if (m) return m[0];
    }
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error("verification email not received");
}

test("register, verify, create org and monitor, see first check", async ({ page, request }) => {
  const email = `e2e-${Date.now()}@example.com`;
  await page.goto("/register");
  await page.getByLabel("Full name").fill("E2E User");
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill("e2e-password-123");
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page.getByText("Check your inbox")).toBeVisible();

  const link = await latestLink(request, email, "/verify-email");
  await page.goto(new URL(link).pathname + new URL(link).search);
  await expect(page.getByText(/Email verified/)).toBeVisible();

  await page.goto("/login");
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill("e2e-password-123");
  await page.getByRole("button", { name: "Sign in" }).click();

  await page.getByLabel("Organization name").fill("E2E Org");
  await page.getByRole("button", { name: "Continue" }).click();
  await expect(page.getByRole("heading", { name: "Reliability overview" })).toBeVisible();

  await page.goto("/app/monitors/new");
  await page.getByLabel("Name", { exact: true }).fill("E2E target");
  await page.getByLabel("URL", { exact: true }).fill(TARGET);
  await page.getByRole("button", { name: "Create monitor" }).click();
  await expect(page.getByRole("heading", { name: "E2E target" })).toBeVisible();
  await expect(page.getByText("Operational").first()).toBeVisible({ timeout: 30_000 });
  await page.getByRole("button", { name: "Pause", exact: true }).click();
  await expect(page.getByRole("button", { name: "Resume", exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Resume", exact: true }).click();
  await expect(page.getByRole("button", { name: "Pause", exact: true })).toBeVisible();
  await page.getByRole("link", { name: "Edit" }).click();
  await page.getByLabel("Name", { exact: true }).fill("E2E target updated");
  await page.getByRole("button", { name: "Save changes" }).click();
  await expect(page.getByRole("heading", { name: "E2E target updated" })).toBeVisible();
  await page.goto("/app");
  await page.getByRole("button", { name: "Focus mode" }).click();
  await expect(page.getByRole("button", { name: "Full dashboard" })).toBeVisible();
  await expect(page.getByText("Response time · last 24 hours")).toHaveCount(0);
  await page.getByRole("button", { name: "Full dashboard" }).click();
  await expect(page.getByText("Response time · last 24 hours")).toBeVisible();
  const theme = page.getByRole("button", { name: /Switch to (light|dark) theme/ });
  const wasDark = await page.locator("html").evaluate((el) => el.classList.contains("dark"));
  await theme.click();
  await expect.poll(() => page.locator("html").evaluate((el) => el.classList.contains("dark"))).toBe(!wasDark);
  await page.getByRole("button", { name: "Quick search" }).click();
  await page.getByLabel("Search workspace").fill("E2E target updated");
  await page.getByRole("link", { name: /E2E target updated/ }).click();
  await expect(page.getByRole("heading", { name: "E2E target updated" })).toBeVisible();
  await page.getByRole("button", { name: "Delete monitor" }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Delete", exact: true }).click();
  await expect(page).toHaveURL(/\/app\/monitors$/);
  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(page).toHaveURL(/\/login/);
});

test("public status page 404s for unknown slug", async ({ page }) => {
  const res = await page.goto("/status/definitely-not-a-real-page");
  expect(res?.status()).toBe(404);
});
