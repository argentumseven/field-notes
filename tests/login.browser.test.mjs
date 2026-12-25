import assert from "node:assert/strict";
import test from "node:test";
import { chromium } from "playwright";
import { fixture, password } from "./support.mjs";

async function scene(options) {
  const f = await fixture({ downloads: null });
  const browser = await chromium.launch({
    executablePath: process.env.CHROMIUM_PATH || "/usr/bin/chromium",
    headless: true,
    args: ["--no-sandbox"],
  });
  const page = await browser.newPage(options);
  const errors = [];
  page.on("pageerror", (e) => errors.push(e.message));
  await page.goto(f.admin);
  return {
    page,
    errors,
    name: page.getByLabel("User name", { exact: true }),
    secret: page.getByLabel("Password", { exact: true }),
    submit: page.locator(".login-submit"),
    async close() {
      await browser.close();
      await f.close();
    },
  };
}

test("sign-in explains a rejected password, an unreachable server and a busy request", async () => {
  const s = await scene({ colorScheme: "dark" });
  try {
    const { page, name, secret, submit } = s;
    const alert = page.locator("#login-error");
    assert(await name.evaluate((n) => n === document.activeElement));
    assert(!(await alert.isVisible()));

    await name.fill("owner");
    await secret.fill("not-the-password");
    await secret.press("Enter");
    await alert.getByText("Invalid user name or password").waitFor();
    assert.equal(await secret.getAttribute("aria-invalid"), "true");
    assert.equal(await name.inputValue(), "owner");
    assert(await secret.evaluate((n) => n === document.activeElement));

    await page.route("**/api/login", (route) => route.abort());
    await submit.click();
    await alert.getByText("The server cannot be reached.").waitFor();
    assert.equal(
      await secret.getAttribute("aria-invalid"),
      null,
      "a network failure does not blame the password",
    );
    await page.unroute("**/api/login");
    await page.route("**/api/login", (route) =>
      route.fulfill({ status: 502, body: "<html>bad gateway</html>" }),
    );
    await submit.click();
    await alert.getByText("could not read").waitFor();
    await page.unroute("**/api/login");

    let release,
      requests = 0;
    const held = new Promise((r) => (release = r));
    await page.route("**/api/login", async (route) => {
      requests++;
      await held;
      await route.continue();
    });
    await secret.fill(password);
    await submit.click();
    await page.getByRole("button", { name: "Signing in…" }).waitFor();
    assert(await submit.isDisabled());
    await secret.press("Enter");
    release();
    await page.locator(".sidebar").waitFor();
    assert.equal(requests, 1, "a second Enter does not sign in twice");
    assert.deepEqual(s.errors, []);
  } finally {
    await s.close();
  }
});

test("the password can be revealed, is concealed again on submit, and the page fits every width in both themes", async () => {
  const s = await scene({
    viewport: { width: 1440, height: 900 },
    colorScheme: "light",
  });
  try {
    const { page, name, secret, submit } = s;
    await secret.fill("not-the-password");
    await page.getByRole("button", { name: "Show password" }).click();
    assert.equal(await secret.getAttribute("type"), "text");
    assert.equal(await secret.inputValue(), "not-the-password");
    await name.fill("owner");
    await submit.click();
    await page.getByText("Invalid user name or password").waitFor();
    assert.equal(await secret.getAttribute("type"), "password");

    const theme = () =>
      page.evaluate(() => document.documentElement.dataset.theme);
    assert.equal(await theme(), "light");
    await page.getByRole("button", { name: "Change theme" }).click();
    assert.equal(await theme(), "dark");
    await page.reload();
    await name.waitFor();
    assert.equal(await theme(), "dark", "the choice survives a reload");

    for (const [width, height] of [
      [320, 568],
      [390, 844],
      [844, 390],
      [1440, 900],
    ]) {
      await page.setViewportSize({ width, height });
      assert(
        await page.evaluate(
          () =>
            document.documentElement.scrollWidth <=
            document.documentElement.clientWidth,
        ),
        `no sideways scrolling at ${width}px`,
      );
      const boxes = await page.evaluate(() =>
        [".login-theme", ".login-card", ".login-app", ".login-foot"].map(
          (q) => {
            const r = document.querySelector(q).getBoundingClientRect();
            return [r.left, r.top, r.right, r.bottom];
          },
        ),
      );
      for (let i = 0; i < boxes.length; i++)
        for (let j = i + 1; j < boxes.length; j++) {
          const [a, b] = [boxes[i], boxes[j]];
          assert(
            a[2] <= b[0] || b[2] <= a[0] || a[3] <= b[1] || b[3] <= a[1],
            `sections ${i} and ${j} do not overlap at ${width}×${height}`,
          );
        }
    }
    assert.deepEqual(s.errors, []);
  } finally {
    await s.close();
  }
});

test("a dismissed time warning stays hidden until the warning changes", async () => {
  const s = await scene({ viewport: { width: 390, height: 844 } });
  try {
    const { page, name, secret, submit } = s;
    await name.fill("owner");
    await secret.fill(password);
    await submit.click();
    await page.locator(".sidebar").waitFor();
    const show = (status) =>
      page.evaluate((status) => {
        const now = Date.now();
        FieldClock.accept(
          { server_time_ms: now, clock_health: { status } },
          now,
          now,
          0,
        );
      }, status);
    const warning = page.locator("#clock-warning");
    await show("unknown");
    await warning.waitFor();
    await page.getByRole("button", { name: "Dismiss time warning" }).click();
    assert(!(await warning.isVisible()));
    await page.getByRole("button", { name: "Open menu" }).click();
    await page.getByRole("button", { name: "Tasks", exact: true }).click();
    await page.getByRole("heading", { name: "Tasks", exact: true }).waitFor();
    await show("unknown");
    assert(!(await warning.isVisible()), "the same message stays dismissed");
    await show("unsynchronized");
    assert(await warning.isVisible(), "a different message is shown");
    await page.getByRole("button", { name: "Dismiss time warning" }).click();
    await show("synchronized");
    await show("unsynchronized");
    assert(await warning.isVisible(), "a new occurrence is shown again");
    assert.deepEqual(s.errors, []);
  } finally {
    await s.close();
  }
});
