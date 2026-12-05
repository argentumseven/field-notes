import { test } from "node:test";
import assert from "node:assert/strict";
import { chromium } from "playwright";
import { DatabaseSync } from "node:sqlite";
import { join } from "node:path";
import { fixture, password } from "./support.mjs";

test(
  "Management groups Android profiles under their phone and revoking the phone needs an explicit choice",
  { timeout: 90_000 },
  async () => {
    const f = await fixture({ enrollment: true });
    let browser;
    try {
      const admin = await f.login();
      await f.request("/api/reauth", { token: admin, body: { password } });
      const user = (await f.request("/api/snapshot", { token: admin })).data
        .actor.user_id;
      const phone = (
        await f.request("/api/enrollment/tunnel-invitations", {
          token: admin,
          body: {
            user_id: user,
            public_key: Buffer.alloc(32, 61).toString("base64"),
          },
        })
      ).data.device_id;
      // The fixture cannot complete a real tunnel claim (Rust tests do); mark it active.
      const db = new DatabaseSync(join(f.data, "field-notes.sqlite3"));
      try {
        db.prepare(
          "UPDATE devices SET state='active',expires=0,name='Pixel' WHERE id=?",
        ).run(phone);
      } finally {
        db.close();
      }
      browser = await chromium.launch({
        executablePath: process.env.CHROMIUM_PATH || "/usr/bin/chromium",
        headless: true,
        args: ["--no-sandbox"],
      });
      const page = await browser.newPage({
        viewport: { width: 1280, height: 900 },
      });
      const errors = [];
      page.on("pageerror", (e) => errors.push(e.message));
      await page.goto(f.admin);
      await page.getByLabel("User name", { exact: true }).fill("owner");
      await page.getByLabel("Password", { exact: true }).fill(password);
      await page.getByRole("button", { name: "Sign in", exact: true }).click();
      await page
        .getByRole("heading", { name: "Calendar", exact: true })
        .waitFor();
      await page
        .getByRole("button", { name: "Management", exact: true })
        .click();
      await page
        .getByRole("heading", { name: "Devices", exact: true })
        .waitFor();
      const reauth = async () => {
        const confirm = page.getByRole("heading", {
          name: "Confirm it’s you",
          exact: true,
        });
        await Promise.race([
          confirm.waitFor(),
          page.locator("#dialog-submit").waitFor(),
        ]);
        if (await confirm.isVisible()) {
          await page.getByLabel("Password", { exact: true }).fill(password);
          await page
            .getByRole("button", { name: "Verify", exact: true })
            .click();
        }
      };
      const row = (title) =>
        page
          .locator(".item-row")
          .filter({ has: page.getByText(title, { exact: true }) });

      await row("Pixel")
        .getByRole("button", { name: "Add Android profile", exact: true })
        .click();
      await reauth();
      await page
        .getByRole("heading", {
          name: "Add an Android profile to Pixel",
          exact: true,
        })
        .waitFor();
      await page.getByLabel("Profile name", { exact: true }).fill("Work");
      await page
        .getByLabel("Profile public key", { exact: true })
        .fill(Buffer.alloc(32, 62).toString("base64"));
      await page.locator("#dialog-submit").click();
      await page.locator(".invite-qr").waitFor();
      await page.getByText(/Work profile on Pixel · expires/).waitFor();
      await page.getByRole("button", { name: "Done", exact: true }).click();

      // The profile sits directly under its phone, indented.
      await row("Work profile").waitFor();
      const titles = await page
        .locator(".item-row strong")
        .evaluateAll((nodes) => nodes.map((n) => n.textContent));
      assert.deepEqual(titles.slice(0, 2), ["Pixel", "Work profile"]);
      assert.match(
        await row("Work profile").locator(".item-sub").textContent(),
        /^On Pixel · owner · invited/,
      );
      assert.match(
        await row("Pixel").locator(".item-sub").textContent(),
        /1 other profile$/,
      );
      assert.equal(
        await row("Work profile").evaluate((n) =>
          n.classList.contains("device-profile"),
        ),
        true,
      );
      assert.equal(
        await row("Work profile")
          .getByRole("button", { name: "Add Android profile" })
          .count(),
        0,
      );
      await page
        .locator(".panel.wide")
        .filter({ has: page.getByRole("heading", { name: "Devices" }) })
        .screenshot({ path: join(f.root, "devices.png") });
      if (process.env.FIELD_NOTES_PROGRESS_SHOTS)
        await page
          .locator(".panel.wide")
          .filter({ has: page.getByRole("heading", { name: "Devices" }) })
          .screenshot({
            path: join(process.env.FIELD_NOTES_PROGRESS_SHOTS, "devices.png"),
          });

      // Revoking the phone offers no default for its profiles.
      await row("Pixel")
        .getByRole("button", { name: "Revoke device", exact: true })
        .click();
      await reauth();
      const choice = page.getByLabel("Other profiles on this phone", {
        exact: true,
      });
      await choice.waitFor();
      assert.equal(await choice.inputValue(), "");
      await page.locator("#dialog-submit").click();
      assert.equal(
        await page.locator("#dialog").evaluate((n) => n.open),
        true,
        "An unanswered choice keeps the dialog open",
      );
      if (process.env.FIELD_NOTES_PROGRESS_SHOTS)
        await page.locator("#dialog").screenshot({
          path: join(
            process.env.FIELD_NOTES_PROGRESS_SHOTS,
            "revoke-choice.png",
          ),
        });
      await choice.selectOption("true");
      await page.locator("#dialog-submit").click();
      await page.waitForFunction(() => !document.querySelector("#dialog").open);
      await row("Work profile")
        .getByText(/revoking/)
        .waitFor();
      assert.match(
        await row("Pixel").locator(".item-sub").textContent(),
        /revoking/,
      );
      assert.deepEqual(errors, []);
    } finally {
      await browser?.close();
      await f.close();
    }
  },
);
