import { test } from "node:test";
import assert from "node:assert/strict";
import { chromium } from "playwright";
import { randomUUID } from "node:crypto";
import { fixture, password } from "./support.mjs";

// Meals feed grocery suggestions passively: linking a recipe copies its
// ingredients, the meal and grocery views show what is missing, and nothing is
// written to a list until a person taps Add.
test("recipe-linked meals suggest missing groceries and only taps add items", async () => {
  const f = await fixture();
  let browser;
  try {
    const token = await f.login(),
      basis = (await f.request("/api/snapshot", { token })).data,
      list = randomUUID(),
      recipe = randomUUID();
    const send = (action, id, data, revision = null) =>
      f.request("/api/commands", {
        token,
        body: {
          operation_id: randomUUID(),
          epoch: basis.epoch,
          generation: basis.generation,
          action,
          target: id,
          expected_revision: revision,
          data,
        },
      });
    const read = async () =>
      (await f.request("/api/snapshot", { token })).data.records;
    const today = new Date().toISOString().slice(0, 10),
      tomorrow = new Date(Date.now() + 86400000).toISOString().slice(0, 10);
    for (const [action, id, data] of [
      [
        "list.create",
        list,
        { title: "Groceries", template: "groceries", category: "food" },
      ],
      [
        "task.create",
        randomUUID(),
        { title: "Limes", project_id: list, category: "food" },
      ],
      [
        "note.create",
        recipe,
        {
          title: "Fish tacos",
          body: "Weeknight dinner.",
          note_type: "recipe",
          ingredients: "White fish\n8 corn tortillas\n2 limes",
          instructions: "Fry and serve.",
        },
      ],
    ])
      assert.equal((await send(action, id, data)).status, 200);

    browser = await chromium.launch({
      executablePath: process.env.CHROMIUM_PATH || "/usr/bin/chromium",
      headless: true,
      args: ["--no-sandbox"],
    });
    const page = await browser.newPage({
        viewport: { width: 1280, height: 900 },
        timezoneId: "UTC",
      }),
      errors = [];
    page.on("pageerror", (e) => errors.push(e.message));
    await page.goto(f.admin);
    await page.getByLabel("User name", { exact: true }).fill("owner");
    await page.getByLabel("Password", { exact: true }).fill(password);
    await page.getByRole("button", { name: "Sign in", exact: true }).click();
    await page
      .getByRole("heading", { name: "Calendar", exact: true })
      .waitFor();
    await page.evaluate((day) => {
      state.page = "meals";
      state.day = day;
      state.month = new Date(day + "T12:00:00Z");
      render();
    }, tomorrow);

    // The planner offers empty slots for upcoming days.
    assert(
      (await page
        .getByRole("button", { name: /^Plan dinner on / })
        .count()) > 0,
    );
    await page.getByRole("button", { name: "Plan food", exact: true }).click();
    await page.getByLabel("Event title", { exact: true }).fill("Taco night");
    await page.getByLabel("Ready time", { exact: true }).fill("18:30");
    await page.getByRole("tab", { name: "Details", exact: true }).click();
    await page
      .getByLabel("Recipe", { exact: true })
      .selectOption({ label: "Fish tacos" });
    assert.equal(
      await page
        .getByLabel("Ingredients · one per line", { exact: true })
        .inputValue(),
      "White fish\n8 corn tortillas\n2 limes",
    );
    assert.match(
      await page.getByLabel("Notes", { exact: true }).inputValue(),
      /Fry and serve/,
    );
    await page.getByRole("button", { name: "Save event", exact: true }).click();
    await page.locator("#dialog").waitFor({ state: "hidden" });
    let meal = (await read()).find((r) => r.data.title === "Taco night");
    assert.equal(meal.data.recipe_id, recipe);
    assert.deepEqual(meal.data.meal_ingredients, [
      "White fish",
      "8 corn tortillas",
      "2 limes",
    ]);
    const before = (await read()).filter((r) => r.kind === "task").length;

    // The shopping strip and meal detail derive status without writing.
    const strip = page.locator(".meal-shopping");
    await strip.getByText("2 to buy", { exact: true }).waitFor();
    await strip.getByText("1 on a list", { exact: true }).waitFor();
    await page.getByRole("button", { name: /^Taco night/ }).click();
    const detail = page.locator(".meal-detail");
    await detail.getByText("From recipe · Fish tacos").waitFor();
    assert.equal(await detail.locator(".meal-chip.needed").count(), 2);
    assert.equal(await detail.locator(".meal-chip.listed").count(), 1);
    assert.equal((await read()).filter((r) => r.kind === "task").length, before);
    await detail
      .getByRole("button", { name: "Add 2 missing to Groceries", exact: true })
      .click();
    await detail.locator(".meal-chip.needed").first().waitFor({ state: "detached" });
    const added = (await read()).filter(
      (r) => r.kind === "task" && r.data.project_id === list,
    );
    const tortillas = added.find((t) => t.data.title === "Corn tortillas");
    assert.equal(tortillas.data.quantity, "8");
    assert.match(tortillas.data.notes, /^For Taco night \(/);
    assert(added.some((t) => t.data.title === "White fish"));
    assert.equal(added.length, 3);
    await detail.getByRole("button", { name: "Close", exact: true }).click();

    // Grocery list: suggestions for another meal; Have it is local only.
    const soup = randomUUID();
    assert.equal(
      (
        await send("event.create", soup, {
          title: "Soup",
          meal_kind: "dinner",
          notes: "",
          all_day: false,
          starts_at: Date.parse(tomorrow + "T12:00:00Z") / 1000,
          ends_at: null,
          meal_ingredients: ["1 bunch coriander", "Vegetable stock", "Limes"],
        })
      ).status,
      200,
    );
    await page.evaluate((id) => {
      state.project = id;
      state.page = "tasks";
      return refresh().then(render);
    }, list);
    const panel = page.locator(".meal-grocery-panel");
    await panel.getByText("2 to buy", { exact: true }).waitFor();
    const count = (await read()).filter((r) => r.kind === "task").length;
    await panel
      .getByRole("button", { name: "I have Coriander", exact: true })
      .click();
    await panel.getByText("1 to buy", { exact: true }).waitFor();
    assert.equal((await read()).filter((r) => r.kind === "task").length, count);
    await panel
      .getByRole("button", { name: "Add Vegetable stock to Groceries", exact: true })
      .click();
    await panel.getByText("Everything is on a list or at home", { exact: true }).waitFor();
    const stock = (await read()).find(
      (r) => r.kind === "task" && r.data.title === "Vegetable stock",
    );
    assert.equal(stock.data.project_id, list);
    assert.match(stock.data.notes, /^For Soup \(/);
    await panel
      .getByRole("button", { name: "Show Coriander again", exact: true })
      .click();
    await panel.getByText("1 to buy", { exact: true }).waitFor();

    // Turning a meal into a regular event removes its ingredient copy.
    await page.evaluate(() => {
      state.project = null;
      state.page = "meals";
      render();
    });
    await page.getByRole("button", { name: /^Taco night/ }).click();
    await page.getByRole("button", { name: "Edit schedule", exact: true }).click();
    await page.getByLabel("Plan as", { exact: true }).selectOption("");
    await page.getByRole("tab", { name: "Details", exact: true }).click();
    assert.equal(
      await page
        .getByLabel("Ingredients · one per line", { exact: true })
        .isVisible(),
      false,
    );
    await page.getByRole("button", { name: "Save event", exact: true }).click();
    await page.locator("#dialog").waitFor({ state: "hidden" });
    meal = (await read()).find((r) => r.id === meal.id);
    assert(!meal.data.meal_kind);
    assert.equal(meal.data.meal_ingredients, undefined);
    assert.equal(meal.data.recipe_id, undefined);

    // Viewers see suggestions but cannot add.
    await f.request("/api/reauth", { token, body: { password } });
    assert.equal(
      (
        await f.request("/api/admin", {
          token,
          body: { action: "user.create", name: "Guest", role: "viewer", password },
        })
      ).status,
      200,
    );
    const guest = await browser.newPage({ viewport: { width: 1280, height: 900 }, timezoneId: "UTC" });
    guest.on("pageerror", (e) => errors.push(e.message));
    await guest.goto(f.admin);
    await guest.getByLabel("User name", { exact: true }).fill("Guest");
    await guest.getByLabel("Password", { exact: true }).fill(password);
    await guest.getByRole("button", { name: "Sign in", exact: true }).click();
    await guest.getByRole("heading", { name: "Calendar", exact: true }).waitFor();
    await guest.evaluate((id) => {
      state.project = id;
      state.page = "tasks";
      render();
    }, list);
    await guest.locator(".meal-grocery-panel").getByText("1 to buy", { exact: true }).waitFor();
    assert.equal(
      await guest.locator(".meal-grocery-panel").getByRole("button", { name: /^Add/ }).count(),
      0,
    );
    assert.equal(today <= tomorrow, true);
    assert.deepEqual(errors, []);
  } finally {
    await browser?.close();
    await f.close();
  }
});
