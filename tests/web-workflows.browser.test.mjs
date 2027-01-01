import { test } from "node:test";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { chromium } from "playwright";
import { fixture, password } from "./support.mjs";

// Meals add to a chosen grocery list (never one picked by title), grocery
// quick add, and handing tasks over by dragging them between people.
test(
  "meals add to the chosen grocery list, lists quick-add typed items and assignments move by drag or keys",
  { timeout: 120_000 },
  async () => {
    const f = await fixture();
    let browser;
    try {
      const token = await f.login();
      const basis = (await f.request("/api/snapshot", { token })).data;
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
      const home = randomUUID(),
        market = randomUUID(),
        corner = randomUUID(),
        errands = randomUUID(),
        chores = randomUUID(),
        busy = randomUUID();
      const grocery = (title) => ({ title, template: "groceries", category: "food" });
      for (const [action, id, data] of [
        ["list.create", home, grocery("Groceries")],
        ["list.create", market, grocery("Farmers market")],
        ["list.create", corner, grocery("Corner shop")],
        // A general list called Groceries must never receive meal items.
        ["list.create", errands, { title: "Groceries", template: "general", category: "general" }],
        [
          "event.create",
          randomUUID(),
          {
            title: "Soup",
            meal_kind: "dinner",
            notes: "",
            all_day: false,
            starts_at: Math.floor(Date.now() / 1000) + 7200,
            ends_at: null,
            meal_ingredients: ["2 leeks", "Vegetable stock"],
          },
        ],
        ["task.create", chores, { title: "Sort the recycling" }],
        ["task.create", busy, { title: "Fix the gate" }],
      ])
        assert.equal((await send(action, id, data)).status, 200, action);
      await f.request("/api/reauth", { token, body: { password } });
      assert.equal(
        (
          await f.request("/api/admin", {
            token,
            body: { action: "user.create", name: "Sam", role: "member", password },
          })
        ).status,
        200,
      );
      const samId = (await f.request("/api/people", { token })).data.people.find(
        (p) => p.name === "Sam",
      ).id;
      const owner = basis.actor.user_id;
      let gate = (await read()).find((r) => r.id === busy);
      assert.equal(
        (await send("task.update", busy, { assignee: owner }, gate.revision)).status,
        200,
      );
      gate = (await read()).find((r) => r.id === busy);
      assert.equal((await send("task.start", busy, {}, gate.revision)).status, 200);

      browser = await chromium.launch({
        executablePath: process.env.CHROMIUM_PATH || "/usr/bin/chromium",
        headless: true,
        args: ["--no-sandbox"],
      });
      const page = await browser.newPage({ viewport: { width: 1280, height: 900 } }),
        errors = [];
      page.on("pageerror", (e) => errors.push(e.message));
      await page.goto(f.admin);
      await page.getByLabel("User name", { exact: true }).fill("owner");
      await page.getByLabel("Password", { exact: true }).fill(password);
      await page.getByRole("button", { name: "Sign in", exact: true }).click();
      await page.getByRole("heading", { name: "Calendar", exact: true }).waitFor();

      // Several grocery lists and no choice yet: ask, and add nothing.
      await page.getByRole("button", { name: "Meals", exact: true }).click();
      const panel = page.locator(".meal-shopping");
      const target = panel.getByLabel("Add to", { exact: true });
      assert.equal(await target.inputValue(), "");
      assert.deepEqual(
        await target.locator("option").allTextContents(),
        ["Choose a list…", "Corner shop", "Farmers market", "Groceries", "New grocery list…"],
        "only Groceries-type lists, by name",
      );
      await panel.getByText("You have 3 grocery lists. Choose where to add.").waitFor();
      assert(await panel.getByRole("button", { name: "Add all 2", exact: true }).isDisabled());
      await target.selectOption(market);
      await panel
        .getByRole("button", { name: "Add all 2 to Farmers market", exact: true })
        .click();
      await panel.getByText("Everything for these meals is on a list, bought recently or at home.").waitFor();
      let items = (await read()).filter((r) => r.kind === "task" && r.data.project_id === market);
      assert.deepEqual(items.map((t) => t.data.title).sort(), ["Leeks", "Vegetable stock"]);
      assert.equal(
        (await read()).filter((r) => r.kind === "task" && [home, corner, errands].includes(r.data.project_id)).length,
        0,
      );
      // The choice is this browser's and survives a reload.
      await page.reload();
      await page.getByRole("button", { name: "Meals", exact: true }).click();
      assert.equal(await page.locator(".meal-shopping").getByLabel("Add to").inputValue(), market);

      // The chosen list stops being a grocery list: say so, guess nothing.
      const marketList = (await read()).find((r) => r.id === market);
      assert.equal(
        (await send("list.update", market, { template: "general" }, marketList.revision)).status,
        200,
      );
      for (const item of items)
        assert.equal((await send("task.delete", item.id, {}, item.revision)).status, 200);
      await page.evaluate(() => refresh().then(render));
      await panel
        .getByText("The list you added to before was deleted or is no longer a grocery list. Choose where to add.")
        .waitFor();
      assert.equal(await panel.getByLabel("Add to").inputValue(), "");

      // Quick add on a grocery list: amount → quantity, and no guessed category.
      await page.evaluate((id) => {
        state.project = id;
        state.page = "tasks";
        render();
      }, corner);
      const quick = page.getByLabel("Quick add to Corner shop", { exact: true });
      await quick.fill("2 red onions");
      await quick.press("Enter");
      await page.locator(".checklist-items").getByText("Red onions", { exact: true }).waitFor();
      const onions = (await read()).find((r) => r.kind === "task" && r.data.title === "Red onions");
      assert.equal(onions.data.project_id, corner);
      assert.equal(onions.data.quantity, "2");
      assert.equal(onions.data.item_category || "", "");
      assert.equal(await quick.inputValue(), "", "the field is ready for the next item");
      assert.equal(
        (await read()).filter((r) => r.kind === "task" && r.data.title === "Red onions").length,
        1,
      );
      assert.equal(await page.locator(".store-heading").getByText("Produce", { exact: true }).count(), 0);
      assert.equal(await page.getByText(/aisle/i).count(), 0);
      // A category someone chooses groups the list; the rest stay uncategorized.
      await quick.fill("Oat milk");
      await quick.press("Enter");
      await page.locator(".checklist-items").getByText("Oat milk", { exact: true }).waitFor();
      assert.equal(
        (await send("task.update", onions.id, { item_category: "Produce" }, onions.revision)).status,
        200,
      );
      await page.evaluate(() => refresh().then(render));
      await page.locator(".store-heading").getByText("Produce", { exact: true }).waitFor();
      assert.deepEqual(
        await page.locator(".checklist-items .store-heading h3").allTextContents(),
        ["Produce", "Uncategorized"],
      );
      assert.equal(await page.getByLabel("Group by", { exact: true }).inputValue(), "item_category");
      assert.equal(await page.getByLabel("Grocery category", { exact: true }).count(), 1);
      // Nothing typed: Add item opens every field instead.
      await page.getByRole("button", { name: "Add item", exact: true }).click();
      await page.getByRole("heading", { name: "New item", exact: true }).waitFor();
      await page.keyboard.press("Escape");

      // Assignments: drag a task onto Sam's column.
      await page.evaluate(() => {
        state.project = null;
        state.page = "assignments";
        render();
      });
      const card = page.locator('[data-task-id="' + chores + '"]');
      const column = page.locator('.assignment-group[data-assignee="' + samId + '"]');
      await column.waitFor();
      const from = await card.boundingBox(),
        to = await column.boundingBox();
      await page.mouse.move(from.x + 20, from.y + 20);
      await page.mouse.down();
      await page.mouse.move(from.x + 60, from.y + 40, { steps: 4 });
      await page.mouse.move(to.x + to.width / 2, to.y + 40, { steps: 8 });
      assert.equal(await column.evaluate((n) => n.classList.contains("drop-target")), true);
      await page.mouse.up();
      await column.locator('[data-task-id="' + chores + '"]').waitFor();
      assert.equal((await read()).find((r) => r.id === chores).data.assignee, samId);
      assert.equal(await page.locator(".meal-detail, .detail").count(), 0, "a drag does not open the task");

      // Keyboard: Alt+← hands it back to the column on the left.
      const columns = await page.locator(".assignment-group").evaluateAll((n) => n.map((g) => g.dataset.assignee));
      const left = columns[columns.indexOf(samId) - 1];
      await column.locator('[data-task-id="' + chores + '"]').focus();
      await page.keyboard.press("Alt+ArrowLeft");
      await page
        .locator('.assignment-group[data-assignee="' + left + '"] [data-task-id="' + chores + '"]')
        .waitFor();
      assert.equal((await read()).find((r) => r.id === chores).data.assignee ?? "", left);

      // Work someone has claimed cannot be dragged away.
      const claimed = page.locator('[data-task-id="' + busy + '"]');
      assert.equal(await claimed.evaluate((n) => n.classList.contains("drag-locked")), true);
      const c = await claimed.boundingBox();
      await page.mouse.move(c.x + 20, c.y + 20);
      await page.mouse.down();
      await page.mouse.move(to.x + to.width / 2, to.y + 40, { steps: 8 });
      await page.mouse.up();
      assert.equal((await read()).find((r) => r.id === busy).data.assignee, owner);

      assert.deepEqual(errors, []);
    } finally {
      await browser?.close();
      await f.close();
    }
  },
);
