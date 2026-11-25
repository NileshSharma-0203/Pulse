import { expect, test, type Page, type APIRequestContext } from "@playwright/test";
import { createHmac } from "node:crypto";

/**
 * Primary user journey against a running stack (docker compose up). Requires:
 *  - E2E_BASE_URL (default http://localhost:3000)
 *  - MAILPIT_URL (default http://localhost:8025) to read the verification email
 *  - E2E_TARGET_URL: an endpoint Pulse may monitor (default http://e2e-target:8080/health in compose)
 */
const MAILPIT = process.env.MAILPIT_URL ?? "http://localhost:8025";
const TARGET = process.env.E2E_TARGET_URL ?? "http://e2e-target:8080/health";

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
  await page.getByRole("dialog").getByRole("link", { name: /E2E target updated/ }).click();
  await expect(page.getByRole("heading", { name: "E2E target updated" })).toBeVisible();
  await page.getByRole("button", { name: "Delete monitor" }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Delete", exact: true }).click();
  await expect(page).toHaveURL(/\/app\/monitors$/);
  await page.getByRole("button", { name: "Sign out", exact: true }).click();
  await expect(page).toHaveURL(/\/login/);
});

test("public status page 404s for unknown slug", async ({ page }) => {
  const res = await page.goto("/status/definitely-not-a-real-page");
  expect(res?.status()).toBe(404);
});

/** RFC 6238 TOTP (SHA-1, 30 s, 6 digits) — the same parameters authenticator apps use. */
function totp(secret: string, step = Math.floor(Date.now() / 30_000)): string {
  const alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
  let bits = "";
  for (const ch of secret.replace(/=+$/, "").toUpperCase()) bits += alphabet.indexOf(ch).toString(2).padStart(5, "0");
  const key = Buffer.from(bits.match(/.{8}/g)!.map((b) => parseInt(b, 2)));
  const msg = Buffer.alloc(8);
  msg.writeBigUInt64BE(BigInt(step));
  const h = createHmac("sha1", key).update(msg).digest();
  const o = h[h.length - 1] & 0xf;
  return String((h.readUInt32BE(o) & 0x7fffffff) % 1_000_000).padStart(6, "0");
}

async function nextStepCode(secret: string, usedStep: number) {
  // A code is single-use (replay protection), so wait for the next 30-second window.
  while (Math.floor(Date.now() / 30_000) <= usedStep) await new Promise((r) => setTimeout(r, 500));
  return totp(secret);
}

async function registerVerified(page: Page, request: APIRequestContext, email: string, password: string) {
  await page.goto("/register");
  await page.getByLabel("Full name").fill("E2E 2FA");
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page.getByText("Check your inbox")).toBeVisible();
  const link = await latestLink(request, email, "/verify-email");
  await page.goto(new URL(link).pathname + new URL(link).search);
  await expect(page.getByText(/Email verified/)).toBeVisible();
}

async function passwordStep(page: Page, email: string, password: string) {
  await page.goto("/login");
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Sign in" }).click();
}

test("two-factor: enrol with QR secret, sign in with TOTP, then with a single-use recovery code", async ({ page, request }) => {
  test.setTimeout(150_000);
  const email = `e2e-2fa-${Date.now()}@example.com`;
  const password = "e2e-password-456";
  await registerVerified(page, request, email, password);
  await passwordStep(page, email, password);
  await page.getByLabel("Organization name").fill("2FA Org");
  await page.getByRole("button", { name: "Continue" }).click();
  await expect(page.getByRole("heading", { name: "Reliability overview" })).toBeVisible();

  await page.goto("/app/settings");
  await page.getByRole("tab", { name: "Account" }).click();
  await page.getByRole("button", { name: "Set up two-factor authentication" }).click();
  await expect(page.getByAltText("QR code for your authenticator app")).toBeVisible();
  const secret = (await page.getByTestId("totp-secret").textContent())!.trim();
  const enrolStep = Math.floor(Date.now() / 30_000);
  await page.getByLabel("Verification code").fill(totp(secret, enrolStep));
  await page.getByRole("button", { name: "Turn on" }).click();
  await expect(page.getByTestId("recovery-codes").locator("li")).toHaveCount(10);
  const codes = await page.getByTestId("recovery-codes").locator("li").allTextContents();
  expect(codes).toHaveLength(10);
  await page.getByRole("button", { name: "I have saved them" }).click();
  await expect(page.getByText("On", { exact: true })).toBeVisible();

  await page.getByRole("button", { name: "Sign out", exact: true }).click();
  await expect(page).toHaveURL(/\/login/);

  // Password alone is not enough any more.
  await passwordStep(page, email, password);
  await expect(page.getByRole("heading", { name: "Two-factor authentication" })).toBeVisible();
  await page.getByLabel("Authentication code").fill("000000" === totp(secret) ? "111111" : "000000");
  await page.getByRole("button", { name: "Verify" }).click();
  await expect(page.getByText("That code is not valid")).toBeVisible();
  await page.getByLabel("Authentication code").fill(await nextStepCode(secret, enrolStep));
  await page.getByRole("button", { name: "Verify" }).click();
  await expect(page.getByRole("heading", { name: "Reliability overview" })).toBeVisible();
  await page.getByRole("button", { name: "Sign out", exact: true }).click();
  // Wait for sign-out to finish; otherwise a slow runner loads /login while the old session is still valid.
  await expect(page).toHaveURL(/\/login/);

  // Recovery code works exactly once.
  for (const expectOk of [true, false]) {
    await passwordStep(page, email, password);
    await page.getByRole("button", { name: "Use a recovery code" }).click();
    await page.getByLabel("Recovery code").fill(codes[0]);
    await page.getByRole("button", { name: "Verify" }).click();
    if (expectOk) {
      await expect(page.getByRole("heading", { name: "Reliability overview" })).toBeVisible();
      await page.getByRole("button", { name: "Sign out", exact: true }).click();
      await expect(page).toHaveURL(/\/login/);
    } else {
      await expect(page.getByText("That code is not valid")).toBeVisible();
    }
  }
});
