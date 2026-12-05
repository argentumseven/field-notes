import { test } from "node:test";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { fixture, password } from "./support.mjs";

// Meals keep their own ingredient copy and an optional recipe link. The server
// validates and preserves them; it never creates grocery items on its own.
test("meal ingredients and recipe links validate, survive old writers, restart, history and transfer", async () => {
  const f = await fixture();
  try {
    const token = await f.login(),
      basis = (await f.request("/api/snapshot", { token })).data;
    const send = (action, target, data, revision = null, as = token) =>
      f.request("/api/commands", {
        token: as,
        body: {
          operation_id: randomUUID(),
          epoch: basis.epoch,
          generation: basis.generation,
          action,
          target,
          expected_revision: revision,
          data,
        },
      });
    const record = async (id) =>
      (await f.request("/api/snapshot", { token })).data.records.find(
        (r) => r.id === id,
      );
    const head = await f.request("/api/head", { token });
    assert(head.data.compatibility.features.includes("meal-groceries-v1"));

    const recipe = randomUUID();
    assert.equal(
      (
        await send("note.create", recipe, {
          title: "Fish tacos",
          body: "",
          note_type: "recipe",
          ingredients: "White fish\nCorn tortillas",
          instructions: "Fry and serve.",
        })
      ).status,
      200,
    );
    const meal = randomUUID();
    const base = {
      title: "Fish tacos",
      meal_kind: "dinner",
      notes: "",
      starts_at: 1794765600,
      ends_at: null,
      all_day: false,
    };
    let created = await send("event.create", meal, {
      ...base,
      recipe_id: recipe,
      meal_ingredients: ["  White fish  ", "Corn tortillas", "Limes"],
    });
    assert.equal(created.status, 200, JSON.stringify(created.data));
    let item = await record(meal);
    assert.equal(item.data.recipe_id, recipe);
    assert.deepEqual(item.data.meal_ingredients, [
      "White fish",
      "Corn tortillas",
      "Limes",
    ]);

    // Invalid shapes are rejected without changing the stored meal.
    for (const bad of [
      { meal_ingredients: "Limes" },
      { meal_ingredients: [42] },
      { meal_ingredients: [""] },
      { meal_ingredients: ["two\nlines"] },
      { meal_ingredients: ["x".repeat(201)] },
      { meal_ingredients: Array.from({ length: 81 }, (_, i) => "Item " + i) },
      { recipe_id: "not-a-uuid" },
      { recipe_id: 7 },
    ]) {
      const r = await send("event.update", meal, bad, item.revision);
      assert.equal(r.status, 400, JSON.stringify(bad));
    }
    assert.deepEqual((await record(meal)).data, item.data);

    // A regular event cannot silently keep or drop meal ingredients.
    assert.equal(
      (await send("event.update", meal, { meal_kind: "" }, item.revision))
        .status,
      400,
    );
    assert.equal(
      (
        await send("event.create", randomUUID(), {
          ...base,
          title: "Dentist",
          meal_kind: "",
          meal_ingredients: ["Floss"],
        })
      ).status,
      400,
    );

    // An older editor that only changes the title keeps the ingredient copy.
    const renamed = await send(
      "event.update",
      meal,
      { title: "Taco night" },
      item.revision,
    );
    assert.equal(renamed.status, 200, JSON.stringify(renamed.data));
    item = await record(meal);
    assert.deepEqual(item.data.meal_ingredients, [
      "White fish",
      "Corn tortillas",
      "Limes",
    ]);
    assert.equal(item.data.recipe_id, recipe);

    // Editing the recipe never rewrites the planned meal.
    const note = await record(recipe);
    assert.equal(
      (
        await send(
          "note.update",
          recipe,
          { ingredients: "Shrimp" },
          note.revision,
        )
      ).status,
      200,
    );
    assert.deepEqual((await record(meal)).data.meal_ingredients, [
      "White fish",
      "Corn tortillas",
      "Limes",
    ]);

    // Clearing both fields removes them.
    const cleared = await send(
      "event.update",
      meal,
      { meal_ingredients: [], recipe_id: "" },
      item.revision,
    );
    assert.equal(cleared.status, 200);
    item = await record(meal);
    assert.equal(item.data.meal_ingredients, undefined);
    assert.equal(item.data.recipe_id, undefined);
    const restored = await send(
      "event.update",
      meal,
      { meal_ingredients: ["Limes", "Coriander"], recipe_id: recipe },
      item.revision,
    );
    assert.equal(restored.status, 200);

    // Viewers cannot write meals; members cannot edit another author's meal.
    await f.request("/api/reauth", { token, body: { password } });
    for (const [name, role] of [
      ["Guest", "viewer"],
      ["Sam", "member"],
    ])
      assert.equal(
        (
          await f.request("/api/admin", {
            token,
            body: { action: "user.create", name, role, password },
          })
        ).status,
        200,
      );
    const viewer = await f.login("Guest", password),
      member = await f.login("Sam", password);
    item = await record(meal);
    assert.equal(
      (
        await send(
          "event.update",
          meal,
          { meal_ingredients: ["Viewer edit"] },
          item.revision,
          viewer,
        )
      ).status,
      403,
    );
    assert.equal(
      (
        await send(
          "event.update",
          meal,
          { meal_ingredients: ["Member edit"] },
          item.revision,
          member,
        )
      ).status,
      403,
    );

    // History records the field change; restart preserves the data.
    const history = await f.request("/api/history", {
      token,
      body: { epoch: basis.epoch, generation: basis.generation },
    });
    assert.equal(history.status, 200, JSON.stringify(history.data));
    assert(JSON.stringify(history.data).includes("Coriander"));
    await f.stop();
    await f.start();
    item = await record(meal);
    assert.deepEqual(item.data.meal_ingredients, ["Limes", "Coriander"]);

    // Encrypted transfer carries the copy and the link to another household.
    await f.request("/api/reauth", { token, body: { password } });
    const exported = await f.request("/api/transfer/export", { token });
    assert.equal(exported.status, 200);
    const target = await fixture();
    try {
      const recipient = await target.login();
      const preview = await target.request("/api/transfer/prepare", {
        token: recipient,
        body: { manifest: exported.data },
      });
      assert.equal(preview.status, 200, JSON.stringify(preview.data));
      assert.equal(
        (
          await target.request("/api/transfer/commit", {
            token: recipient,
            body: { plan_id: preview.data.plan_id },
          })
        ).status,
        200,
      );
      const imported = (
        await target.request("/api/snapshot", { token: recipient })
      ).data.records.find((r) => r.kind === "event");
      assert.deepEqual(imported.data.meal_ingredients, ["Limes", "Coriander"]);
      assert.equal(imported.data.recipe_id, recipe);
    } finally {
      await target.close();
    }
  } finally {
    await f.close();
  }
});
