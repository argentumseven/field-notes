import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import vm from "node:vm";

// Pure derivation: ingredients → grocery suggestions. No server, no writes.
const storage = new Map();
const ctx = {
  localStorage: {
    getItem: (k) => storage.get(k) ?? null,
    setItem: (k, v) => storage.set(k, String(v)),
    removeItem: (k) => storage.delete(k),
  },
};
ctx.window = ctx;
vm.createContext(ctx);
for (const file of ["planning.js", "recurrence.js", "meals.js"])
  vm.runInContext(readFileSync("apps/admin/" + file, "utf8"), ctx, {
    filename: file,
  });
const meals = vm.runInContext("FieldMeals", ctx);
const plain = (v) => JSON.parse(JSON.stringify(v));

test("ingredient lines parse into a name, quantity and matching key", () => {
  const cases = [
    ["2 cloves garlic, minced", "Garlic", "2 cloves", "garlic"],
    ["200g spaghetti", "Spaghetti", "200g", "spaghetti"],
    ["1 1/2 cups chicken stock", "Chicken stock", "1 1/2 cups", "chicken stock"],
    ["½ tsp salt", "Salt", "½ tsp", "salt"],
    ["3 large onions", "Onions", "3 large", "onion"],
    ["a pinch of salt", "Salt", "a pinch", "salt"],
    ["a lime", "Lime", "1", "lime"],
    ["- 400 g tin chopped tomatoes", "Chopped tomatoes", "400 g tin", "chopped tomato"],
    ["1 bunch coriander (cilantro)", "Coriander", "1 bunch", "coriander"],
    ["2-3 potatoes", "Potatoes", "2-3", "potato"],
    ["Eggs", "Eggs", "", "egg"],
    ["Corn tortillas", "Corn tortillas", "", "corn tortilla"],
  ];
  for (const [line, name, quantity, key] of cases) {
    const p = meals.parse(line);
    assert.deepEqual([p.name, p.quantity, p.key], [name, quantity, key], line);
  }
  assert.deepEqual(plain(meals.lines("For the sauce:\n- 2 eggs\n1. flour\n\n• milk")), [
    "2 eggs",
    "flour",
    "milk",
  ]);
});

test("matching accepts plural and subset names but not different words", () => {
  const m = (a, b) => meals.matches(meals.keyOf(a), meals.keyOf(b));
  assert(m("Red onions", "onion"));
  assert(m("Oats and coffee", "Oats"));
  assert(m("Tomatoes", "tomato"));
  assert(m("Berries", "berry"));
  assert(!m("Salted butter", "salt"));
  assert(!m("Lemons", "Limes"));
  assert(!m("", "Limes"));
});

const DAY = 86400;
const today = "2026-12-07";
const noon = (day) => Date.parse(day + "T12:00:00") / 1000;
function workspace() {
  const recipe = {
    id: "r1",
    kind: "note",
    data: {
      title: "Fish tacos",
      note_type: "recipe",
      ingredients: "White fish\n8 corn tortillas\n2 limes",
    },
  };
  const list = {
    id: "g1",
    kind: "list",
    data: { title: "Groceries", template: "groceries" },
  };
  const other = { id: "l2", kind: "list", data: { title: "Hardware", template: "general" } };
  const now = noon(today);
  const tasks = [
    { id: "t1", kind: "task", data: { title: "Limes", project_id: "g1", status: "active" } },
    {
      id: "t2",
      kind: "task",
      data: { title: "Onions", project_id: "g1", status: "done", completed_at: now - DAY },
    },
    {
      id: "t3",
      kind: "task",
      data: { title: "Tortillas", project_id: "g1", status: "done", completed_at: now - 20 * DAY },
    },
    // A matching name on a non-grocery list never counts as stocked.
    { id: "t4", kind: "task", data: { title: "White fish", project_id: "l2", status: "active" } },
  ];
  const events = [
    {
      id: "e1",
      kind: "event",
      data: {
        title: "Fish tacos",
        meal_kind: "dinner",
        recipe_id: "r1",
        starts_at: noon("2026-12-08") + 6 * 3600,
      },
    },
    {
      id: "e2",
      kind: "event",
      data: {
        title: "Soup",
        meal_kind: "dinner",
        meal_ingredients: ["1 onion", "2 limes", "Stock"],
        starts_at: noon("2026-12-09"),
      },
    },
    // Outside the 7-day horizon and in the past: ignored.
    { id: "e3", kind: "event", data: { title: "Later", meal_kind: "dinner", meal_ingredients: ["Saffron"], starts_at: noon("2026-12-20") } },
    { id: "e4", kind: "event", data: { title: "Before", meal_kind: "dinner", meal_ingredients: ["Truffle"], starts_at: noon("2026-12-01") } },
    // Regular events are never meals, even if a field slipped through.
    { id: "e5", kind: "event", data: { title: "Dentist", meal_kind: "", meal_ingredients: ["Floss"], starts_at: noon("2026-12-08") } },
  ];
  const byId = (id) => [recipe, list, other, ...tasks, ...events].find((r) => r.id === id);
  return { recipe, list, tasks, events, lists: [list, other], byId, now };
}

test("shopping groups upcoming meal ingredients and reports their status", () => {
  const w = workspace();
  const s = meals.shopping({
    events: w.events,
    lists: w.lists,
    tasks: w.tasks,
    byId: w.byId,
    today,
    now: w.now,
    have: {},
  });
  const status = Object.fromEntries(s.items.map((i) => [i.key, i.status]));
  assert.deepEqual(plain(status), {
    "white fish": "needed",
    "corn tortilla": "needed",
    lime: "listed",
    onion: "bought",
    stock: "needed",
  });
  assert.deepEqual(plain(s.counts), { needed: 3, listed: 1, bought: 1, have: 0 });
  // One suggestion for limes, with both meals as reasons and both amounts.
  const limes = s.items.find((i) => i.key === "lime");
  assert.deepEqual(plain(limes.meals.map((m) => m.title)), ["Fish tacos", "Soup"]);
  assert.deepEqual(plain(limes.quantities), ["2"]);
  // An old checked match is reopened instead of duplicated.
  const tortillas = s.items.find((i) => i.key === "corn tortilla");
  assert.equal(tortillas.reopen.id, "t3");
  assert.equal(s.meals.length, 2);
  assert(!JSON.stringify(plain(s)).includes("Saffron"));
  assert(!JSON.stringify(plain(s)).includes("Floss"));
  assert(!JSON.stringify(plain(s)).includes("Truffle"));
});

test("have-it hints are local, expire after a week and never touch records", () => {
  const w = workspace();
  const before = JSON.stringify(w);
  meals.setHave("stock", true, w.now);
  let s = meals.shopping({ events: w.events, lists: w.lists, tasks: w.tasks, byId: w.byId, today, now: w.now });
  assert.equal(s.items.find((i) => i.key === "stock").status, "have");
  s = meals.shopping({ events: w.events, lists: w.lists, tasks: w.tasks, byId: w.byId, today, now: w.now + 8 * DAY });
  assert.equal(s.items.find((i) => i.key === "stock")?.status ?? "needed", "needed");
  meals.setHave("stock", false, w.now);
  assert.equal(JSON.stringify(w), before);
});

test("a meal's own ingredient copy wins over the linked recipe", () => {
  const w = workspace();
  const meal = { id: "m", kind: "event", data: { meal_kind: "dinner", recipe_id: "r1", meal_ingredients: ["Prawns"] } };
  assert.deepEqual(plain(meals.ingredientsFor(meal, w.byId)), { source: "meal", lines: ["Prawns"] });
  delete meal.data.meal_ingredients;
  assert.equal(meals.ingredientsFor(meal, w.byId).source, "recipe");
  meal.data.recipe_id = "missing";
  assert.deepEqual(plain(meals.ingredientsFor(meal, w.byId)), { source: "none", lines: [] });
});

test("added grocery items carry the name, merged quantity and the reason", () => {
  const item = {
    key: "lime",
    name: "Limes",
    quantities: ["2", "1"],
    meals: [
      { title: "Fish tacos", day: today },
      { title: "Soup", day: "2026-12-08" },
    ],
  };
  const list = { id: "g1", data: { title: "Groceries", template: "groceries" } };
  assert.deepEqual(plain(meals.itemData(item, list, today)), {
    title: "Limes",
    quantity: "2 + 1",
    notes: "For Fish tacos (today), Soup (tomorrow)",
    project_id: "g1",
  });
  // A list without quantity or notes fields gets only what it can show.
  const bare = { id: "g2", data: { title: "Quick", template: "groceries", fields: ["store"] } };
  assert.deepEqual(plain(meals.itemData(item, bare, today)), { title: "Limes", project_id: "g2" });
});

test("Add targets a chosen Groceries-type list, never one picked by title", () => {
  const list = (id, title, template = "groceries") => ({
    id,
    kind: "list",
    data: { title, template },
  });
  const home = list("l-home", "Groceries"),
    market = list("l-market", "Farmers market"),
    errands = list("l-errands", "Groceries", "general");
  // A general list named "Groceries" is not a grocery list.
  assert.equal(meals.target([errands]).list, null);
  assert.deepEqual(plain(meals.target([errands]).lists), []);
  // One grocery list is used without asking, whatever it is called.
  assert.equal(meals.target([errands, market], "").list.id, "l-market");
  // Several lists and no choice: the person chooses first.
  const several = meals.target([home, market, errands], "");
  assert.equal(several.list, null);
  assert.deepEqual(
    several.lists.map((l) => l.id),
    ["l-market", "l-home"],
  );
  // A remembered choice wins while it still exists.
  assert.equal(meals.target([home, market], "l-home").list.id, "l-home");
  assert.equal(meals.target([home, market], "l-home").chosen, true);
  // Deleted or retyped: reported as lost, and nothing is guessed among several.
  const gone = meals.target([home, market], "l-deleted");
  assert.equal(gone.list, null);
  assert.equal(gone.lost, true);
  const retyped = meals.target([market, { ...home, data: { ...home.data, template: "general" } }], "l-home");
  assert.equal(retyped.lost, true);
  assert.equal(retyped.list.id, "l-market", "the only remaining grocery list");
  // The choice is per browser and can be cleared.
  meals.rememberTarget("l-market");
  assert.equal(meals.rememberedTarget(), "l-market");
  assert.equal(meals.target([home, market]).list.id, "l-market");
  meals.rememberTarget("");
  assert.equal(meals.rememberedTarget(), "");
});

test("grocery quick add guesses an aisle from whole words only", () => {
  const cases = [
    ["Red onions", "Produce"],
    ["2 cups red lentils", "Pantry"],
    ["Frozen peas", "Frozen"],
    ["Greek yogurt", "Dairy & eggs"],
    ["Corn tortillas", "Bakery"],
    ["White fish fillets", "Meat & seafood"],
    ["Dish soap", "Cleaning & household"],
    ["Saltines", ""],
    ["Batteries", ""],
  ];
  for (const [name, aisle] of cases)
    assert.equal(meals.aisleFor(meals.parse(name).name), aisle, name);
  // The guess is always one of the grocery category choices.
  const choices = new Set(["Produce", "Dairy & eggs", "Meat & seafood", "Bakery", "Pantry", "Frozen", "Drinks", "Snacks", "Cleaning & household", "Personal care", "Pet supplies", "Other"]);
  for (const [name] of cases) {
    const aisle = meals.aisleFor(name);
    assert(!aisle || choices.has(aisle), name + " → " + aisle);
  }
});
