import { test } from "node:test";
import assert from "node:assert/strict";
import { chromium } from "playwright";
import { projectsFixture } from "./projects-fixture.mjs";
import { password } from "./support.mjs";

async function scene(options = {}) {
  const s = await projectsFixture();
  let browser;
  try {
    for (const [title, store] of [
      ["Apples", "Costco"],
      ["Milk", "Cosctco"],
      ["Rice", "H Mart"],
      ["Matches", ""],
    ])
      await s.create("task", { title, store, project_id: s.grocery.id });
    await options.before?.(s);
    browser = await chromium.launch({
      executablePath: process.env.CHROMIUM_PATH || "/usr/bin/chromium",
      headless: true,
      args: ["--no-sandbox"],
    });
    const page = await browser.newPage({
      viewport: options.viewport || { width: 1440, height: 1080 },
      colorScheme: "dark",
    });
    const errors = [];
    page.on("pageerror", (e) => errors.push(e.message));
    await page.goto(s.f.admin);
    await page.getByLabel("User name", { exact: true }).fill("Alex");
    await page.getByLabel("Password", { exact: true }).fill(password);
    await page.getByRole("button", { name: "Sign in", exact: true }).click();
    await page
      .getByRole("heading", { name: "Calendar", exact: true })
      .waitFor();
    const menu = page.getByRole("button", { name: "Open menu", exact: true });
    if (await menu.isVisible()) await menu.click();
    await page.getByRole("button", { name: "Lists", exact: true }).click();
    await page
      .getByRole("button", {
        name: "Open list: Costco Shopping List",
        exact: true,
      })
      .click();
    const press = (name) =>
      page.getByRole("button", { name, exact: true }).click();
    return {
      ...s,
      page,
      errors,
      press,
      chip: (name) => page.locator("main .store-chip", { hasText: name }),
      items: () => page.locator(".checklist-items").innerText(),
      stores: async () =>
        (await s.f.request("/api/snapshot", { token: s.alex })).data.stores
          .map((v) => v.name)
          .sort(),
      async close() {
        await browser.close();
        await s.f.close();
      },
    };
  } catch (e) {
    await browser?.close();
    await s.f.close();
    throw e;
  }
}

test("One tap filters groceries by store and new items join the store shown", async () => {
  const s = await scene();
  try {
    const { page } = s;
    await s.chip("H Mart").click();
    assert.equal(await s.chip("H Mart").getAttribute("aria-pressed"), "true");
    assert.match(await s.items(), /Rice/);
    assert.doesNotMatch(await s.items(), /Apples|Matches/);
    const quick = page.locator(".quick-add");
    assert.equal(await quick.locator("select").inputValue(), "H Mart");
    await quick.locator("input").fill("Kimchi");
    await quick.getByRole("button", { name: "Add item", exact: true }).click();
    await page.getByText("Kimchi", { exact: true }).waitFor();
    assert.match(await s.chip("H Mart").innerText(), /2/);
    await s.chip("No store").click();
    assert.match(await s.items(), /Matches/);
    assert.doesNotMatch(await s.items(), /Kimchi/);
    await s.chip("All stores").click();
    assert.match(await s.items(), /Kimchi[^]*Matches|Matches[^]*Kimchi/);
    assert.deepEqual(s.errors, []);
  } finally {
    await s.close();
  }
});

test("An item picks its store; a new name is matched before it becomes a second store", async () => {
  const s = await scene();
  try {
    const { page } = s;
    await s.press("Open item: Matches");
    const store = page.getByRole("group", { name: "Stores", exact: true });
    const pressed = () =>
      store.locator('[aria-pressed="true"]').allInnerTexts();
    assert.deepEqual(await store.locator(".store-chip").allInnerTexts(), [
      "Cosctco",
      "Costco",
      "H Mart",
    ]);
    assert.deepEqual(await pressed(), []);
    await s.press("Add a store…");
    const typed = page.getByLabel("New store name", { exact: true });
    await typed.fill("Hmart");
    await page.getByText("H Mart is already in the list.").waitFor();
    await typed.fill("Costko");
    await page.getByText("Did you mean Costco?").waitFor();
    await s.press("Use Costco");
    assert.deepEqual(await pressed(), ["Costco"]);
    await s.press("Add a store…");
    await typed.fill("  Corner   shop ");
    await s.press("Save item");
    await s.chip("Corner shop").waitFor();
    assert.ok((await s.stores()).includes("Corner shop"));
    const saved = async () =>
      (await s.f.request("/api/snapshot", { token: s.alex })).data.records.find(
        (r) => r.data.title === "Matches",
      ).data;
    assert.deepEqual((await saved()).stores, ["Costco", "Corner shop"]);
    // The item is found under each of its stores, by filter and by heading.
    for (const [name, other] of [
      ["Costco", "Corner shop"],
      ["Corner shop", "Costco"],
    ]) {
      await s.chip(name).click();
      const row = page.locator(".checklist-item", { hasText: "Matches" });
      assert.equal(await row.count(), 1);
      assert.match(
        (await row.locator(".store").innerText()).replace(/\s+/g, " "),
        new RegExp("^Also at " + other + "$"),
      );
    }
    await s.chip("All stores").click();
    await page.getByLabel("Group by", { exact: true }).selectOption("store");
    assert.equal(
      await page.locator(".checklist-item", { hasText: "Matches" }).count(),
      2,
    );
    // Details are labelled and never run together with bullets.
    assert.equal(
      await page.locator(".list-facts", { hasText: "·" }).count(),
      0,
    );
    // Turning one store off leaves the other.
    await page
      .getByRole("button", { name: "Open item: Matches", exact: true })
      .first()
      .click();
    await store.getByRole("button", { name: "Costco", exact: true }).click();
    await s.press("Save item");
    await page.locator("#dialog").waitFor({ state: "hidden" });
    assert.equal((await saved()).store, "Corner shop");
    assert.equal((await saved()).stores, undefined);
    assert.deepEqual(s.errors, []);
  } finally {
    await s.close();
  }
});

for (const [name, viewport] of [
  ["desktop", { width: 1440, height: 1080 }],
  ["phone-width", { width: 390, height: 844 }],
])
  test(`Every store can be renamed, combined and deleted (${name})`, async () => {
    const s = await scene({ viewport });
    try {
      const { page } = s;
      await s.press("Edit stores");
      const rows = page.locator(".store-row");
      assert.equal(await rows.count(), 3);
      for (const label of ["Rename", "Delete"])
        assert.equal(
          await rows
            .getByRole("button", { name: new RegExp("^" + label) })
            .count(),
          3,
          label + " is offered on every store",
        );
      // Fixing a typo to an existing store joins the two.
      await s.press("Rename Cosctco");
      await page.getByLabel("New name", { exact: true }).fill("costco");
      await s.press("Combine with Costco");
      await page.waitForFunction(
        () => document.querySelectorAll(".store-row").length === 2,
      );
      await s.press("Rename Costco");
      await page.getByLabel("New name", { exact: true }).fill("Costco West");
      await page.keyboard.press("Enter");
      await rows.filter({ hasText: "Costco West" }).waitFor();
      // Deleting asks once when items use it, and keeps them.
      await s.press("Delete H Mart");
      await page
        .getByText("1 item stays on your lists without this store.")
        .waitFor();
      await s.press("Keep");
      assert.equal(await rows.count(), 2);
      await s.press("Delete H Mart");
      await rows
        .last()
        .getByRole("button", { name: "Delete H Mart" })
        .last()
        .click();
      await page.waitForFunction(
        () => document.querySelectorAll(".store-row").length === 1,
      );
      await page.getByLabel("Add a store", { exact: true }).fill("Aldi");
      await s.press("Add store");
      await page.getByText("Not used", { exact: true }).waitFor();
      await s.press("Delete Aldi");
      await page.waitForFunction(
        () => document.querySelectorAll(".store-row").length === 1,
      );
      const box = await page.locator("#dialog-body").evaluate((n) => ({
        scroll: n.scrollWidth,
        client: n.clientWidth,
      }));
      assert.ok(box.scroll <= box.client, "Nothing is cut off sideways");
      await s.press("Close");
      assert.deepEqual(await s.stores(), ["Costco West"]);
      assert.match(await s.items(), /Rice/);
      assert.match(await s.chip("No store").innerText(), /2/);
      assert.deepEqual(s.errors, []);
    } finally {
      await s.close();
    }
  });

test("An older grocery list without the Store field turns it on in one tap", async () => {
  const s = await scene({
    before: (s) =>
      s.send(
        "list.update",
        s.grocery.id,
        { fields: ["quantity", "notes"] },
        s.grocery.revision,
      ),
  });
  try {
    assert.equal(await s.page.locator(".store-filter").count(), 0);
    await s.press("Use stores on this list");
    await s.chip("Costco").waitFor();
    assert.equal(await s.page.locator(".store-offer").count(), 0);
    assert.deepEqual(s.errors, []);
  } finally {
    await s.close();
  }
});
