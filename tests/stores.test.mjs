import { test } from "node:test";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { execFileSync } from "node:child_process";
import { join } from "node:path";
import { readFileSync, writeFileSync } from "node:fs";
import vm from "node:vm";
import { fixture, password } from "./support.mjs";

async function scene() {
  const f = await fixture();
  let token = await f.login();
  assert.equal(
    (await f.request("/api/reauth", { token, body: { password } })).status,
    200,
  );
  const snapshot = async (as = token) =>
    (await f.request("/api/snapshot", { token: as })).data;
  const send = async (
    action,
    target,
    data = {},
    revision = null,
    extra = {},
  ) => {
    const s = await snapshot();
    return f.request("/api/commands", {
      token: extra.token || token,
      body: {
        operation_id: extra.operation || randomUUID(),
        epoch: s.epoch,
        generation: extra.generation ?? s.generation,
        action,
        target,
        expected_revision: revision,
        data,
      },
    });
  };
  const ok = async (...args) => {
    const r = await send(...args);
    assert.equal(r.status, 200, JSON.stringify(r.data));
    return r.data;
  };
  const list = randomUUID();
  await ok("list.create", list, { title: "Groceries", template: "groceries" });
  const item = async (title, store) =>
    (
      await ok("task.create", randomUUID(), {
        title,
        project_id: list,
        ...(store === undefined ? {} : { store }),
      })
    ).record;
  const names = async () => (await snapshot()).stores.map((s) => s.name).sort();
  const shown = async (id) =>
    (await snapshot()).records.find((r) => r.id === id);
  return { f, token, snapshot, send, ok, list, item, names, shown };
}

test("One defined store absorbs every case, spacing and punctuation variant", async () => {
  const s = await scene();
  try {
    assert.deepEqual((await s.snapshot()).stores, []);
    const id = randomUUID();
    const made = await s.ok("store.create", id, { name: "  Trader   Joe's " });
    assert.equal(made.store.name, "Trader Joe's");
    for (const typed of ["trader joe's", "TRADER JOES", " Trader-Joe’s  "]) {
      const saved = await s.item("Item " + typed, typed);
      assert.equal(saved.data.store, "Trader Joe's");
    }
    assert.deepEqual(await s.names(), ["Trader Joe's"]);
    // Someone else adding the same store offline succeeds without a duplicate.
    const again = await s.ok("store.create", randomUUID(), {
      name: "trader joes",
    });
    assert.equal(again.store.id, id);
    // A new name from an older app joins the list instead of being refused.
    assert.equal((await s.item("Milk", "aldi")).data.store, "aldi");
    assert.deepEqual(await s.names(), ["Trader Joe's", "aldi"]);
    assert.equal((await s.item("No shop")).data.store ?? "", "");
    assert.equal((await s.item("Blank shop", "   ")).data.store, "");
    for (const name of ["", "   ", "x".repeat(121)])
      assert.equal(
        (await s.send("store.create", randomUUID(), { name })).status,
        400,
      );
  } finally {
    await s.f.close();
  }
});

test("Renaming and merging stores never touches items or queued edits", async () => {
  const s = await scene();
  try {
    const milk = await s.item("Milk", "costco"),
      eggs = await s.item("Eggs", "Cosctco");
    let stores = (await s.snapshot()).stores;
    const right = stores.find((v) => v.name === "costco"),
      typo = stores.find((v) => v.name === "Cosctco");
    const taken = await s.send(
      "store.rename",
      typo.id,
      { name: "COSTCO" },
      typo.revision,
    );
    assert.equal(taken.status, 409);
    assert.match(taken.data.error, /Combine them/);
    const operation = randomUUID();
    const renamed = await s.send(
      "store.rename",
      right.id,
      { name: "Costco" },
      right.revision,
      { operation },
    );
    assert.equal(renamed.data.store.name, "Costco");
    assert.equal(
      (await s.send("store.rename", right.id, { name: "Late" }, right.revision))
        .status,
      409,
    );
    const before = (await s.snapshot()).sequence;
    await s.ok("store.merge", typo.id, { into: right.id }, typo.revision);
    assert.ok(
      (await s.snapshot()).sequence > before,
      "Phones notice the change",
    );
    assert.deepEqual(await s.names(), ["Costco"]);
    for (const item of [milk, eggs]) {
      const now = await s.shown(item.id);
      assert.equal(now.data.store, "Costco");
      assert.equal(now.revision, item.revision);
    }
    // An edit a phone queued before the merge still applies, old name and all.
    const queued = await s.ok(
      "task.update",
      eggs.id,
      { title: "Brown eggs", store: "Cosctco" },
      eggs.revision,
    );
    assert.equal(queued.record.data.store, "Costco");
    // The same misspelling stays fixed for good.
    assert.equal((await s.item("Butter", "cosctco")).data.store, "Costco");
    // Checking off returns the current name too.
    const done = await s.ok("task.complete", milk.id, {}, milk.revision);
    assert.equal(done.record.data.store, "Costco");
    const gone = await s.send("store.merge", typo.id, { into: right.id }, 1);
    assert.equal(gone.status, 404);
    stores = (await s.snapshot()).stores;
    assert.equal(
      (
        await s.send(
          "store.merge",
          right.id,
          { into: right.id },
          stores[0].revision,
        )
      ).status,
      400,
    );
  } finally {
    await s.f.close();
  }
});

test("Deleting a store keeps its items, and only people who may edit can do it", async () => {
  const s = await scene();
  try {
    const milk = await s.item("Milk", "Aldi"),
      eggs = await s.item("Eggs", "Costco");
    const find = async (name) =>
      (await s.snapshot()).stores.find((v) => v.name === name);
    let aldi = await find("Aldi");
    await s.ok("store.rename", aldi.id, { name: "Aldi Süd" }, aldi.revision);
    aldi = await find("Aldi Süd");
    await s.ok("store.delete", aldi.id, {}, aldi.revision);
    assert.deepEqual(await s.names(), ["Costco"]);
    const left = await s.shown(milk.id);
    assert.equal(left.data.store, "");
    assert.equal(left.data.title, "Milk");
    assert.equal(left.revision, milk.revision);
    assert.equal((await s.shown(eggs.id)).data.store, "Costco");
    // Checked off on a phone that was offline during the deletion.
    const done = await s.ok("task.complete", milk.id, {}, milk.revision);
    assert.equal(done.record.data.store, "");
    // Adding the same store again starts empty.
    await s.ok("store.create", randomUUID(), { name: "Aldi" });
    assert.equal((await s.shown(milk.id)).data.store, "");
    await s.f.stop();
    await s.f.start();
    assert.equal((await s.shown(milk.id)).data.store, "");
    assert.deepEqual(await s.names(), ["Aldi", "Costco"]);
    const made = await s.f.request("/api/admin", {
      token: s.token,
      body: {
        action: "user.create",
        name: "reader",
        password,
        role: "viewer",
      },
    });
    assert.equal(made.status, 200, JSON.stringify(made.data));
    const viewer = await s.f.login("reader");
    assert.equal(
      (
        await s.send("store.create", randomUUID(), { name: "Lidl" }, null, {
          token: viewer,
        })
      ).status,
      403,
    );
    assert.equal(
      (
        await s.send("store.create", randomUUID(), { name: "Lidl" }, null, {
          generation: 99,
        })
      ).status,
      409,
    );
    // A retried request returns the first result instead of running twice.
    const operation = randomUUID(),
      id = randomUUID();
    const first = await s.send("store.create", id, { name: "Lidl" }, null, {
      operation,
    });
    const retry = await s.send("store.create", id, { name: "Lidl" }, null, {
      operation,
    });
    assert.deepEqual(retry.data, first.data);
  } finally {
    await s.f.close();
  }
});

test("An item can have several stores, and older apps never lose the others", async () => {
  const s = await scene();
  try {
    const head = (await s.f.request("/api/head", { token: s.token })).data;
    assert(head.compatibility.features.includes("item-stores-v1"));
    const made = (
      await s.ok("task.create", randomUUID(), {
        title: "Milk",
        project_id: s.list,
        store: "Costco",
        stores: ["Costco", "aldi", " COSTCO ", "H Mart", " "],
      })
    ).record;
    assert.deepEqual(made.data.stores, ["Costco", "aldi", "H Mart"]);
    assert.equal(made.data.store, "Costco");
    assert.deepEqual(await s.names(), ["Costco", "H Mart", "aldi"]);
    let revision = made.revision;
    const edit = async (data) => {
      const r = (await s.ok("task.update", made.id, data, revision)).record;
      revision = r.revision;
      return [r.data.store, r.data.stores];
    };
    // An app from before this change sends back the one store it knows.
    assert.deepEqual(await edit({ title: "Oat milk", store: "Costco" }), [
      "Costco",
      ["Costco", "aldi", "H Mart"],
    ]);
    assert.deepEqual(await edit({ store: "Lidl" }), [
      "Lidl",
      ["Lidl", "aldi", "H Mart"],
    ]);
    assert.deepEqual(await edit({ store: "H Mart" }), [
      "H Mart",
      ["H Mart", "aldi"],
    ]);
    assert.deepEqual(await edit({ title: "Milk" }), [
      "H Mart",
      ["H Mart", "aldi"],
    ]);
    // Renaming, combining and deleting apply to every store of an item.
    const store = async (name) =>
      (await s.snapshot()).stores.find((v) => v.name === name);
    let aldi = await store("aldi");
    await s.ok("store.rename", aldi.id, { name: "Aldi" }, aldi.revision);
    assert.deepEqual((await s.shown(made.id)).data.stores, ["H Mart", "Aldi"]);
    assert.deepEqual(await edit({ stores: ["H Mart", "Aldi", "Lidl"] }), [
      "H Mart",
      ["H Mart", "Aldi", "Lidl"],
    ]);
    const mart = await store("H Mart"),
      lidl = await store("Lidl");
    await s.ok("store.delete", mart.id, {}, mart.revision);
    assert.deepEqual((await s.shown(made.id)).data.stores, ["Aldi", "Lidl"]);
    assert.equal((await s.shown(made.id)).data.store, "Aldi");
    aldi = await store("Aldi");
    await s.ok("store.merge", lidl.id, { into: aldi.id }, lidl.revision);
    assert.equal((await s.shown(made.id)).data.stores, undefined);
    assert.equal((await s.shown(made.id)).data.store, "Aldi");
    // History names the whole set once.
    await edit({ stores: ["Aldi", "Costco"] });
    const history = (
      await s.f.request("/api/history", {
        token: s.token,
        body: {
          epoch: (await s.snapshot()).epoch,
          generation: (await s.snapshot()).generation,
          limit: 20,
          target: made.id,
        },
      })
    ).data;
    const change = history.entries?.[0]?.changes?.filter((c) =>
      c.field.startsWith("store"),
    );
    assert.deepEqual(change, [
      {
        field: "store",
        label: "Store",
        // As it was saved, before the two stores were combined.
        before: ["Aldi", "Lidl"],
        after: ["Aldi", "Costco"],
        before_truncated: false,
        after_truncated: false,
      },
    ]);
    await s.f.stop();
    await s.f.start();
    assert.deepEqual((await s.shown(made.id)).data.stores, ["Aldi", "Costco"]);
    assert.deepEqual(await edit({ store: "" }), ["", undefined]);
    assert.deepEqual(await edit({ stores: ["Aldi", "Costco"] }), [
      "Aldi",
      ["Aldi", "Costco"],
    ]);
    assert.deepEqual(await edit({ stores: [] }), ["", undefined]);
    for (const stores of ["Aldi", [1], ["x".repeat(121)], Array(21).fill("A")])
      assert.equal(
        (await s.send("task.update", made.id, { stores }, revision)).status,
        400,
      );
  } finally {
    await s.f.close();
  }
});

test("Names already typed on items become the list on the first start", async () => {
  const s = await scene();
  try {
    // Renaming only the capitals leaves items stored under two spellings, the
    // state an older server would have left behind.
    const first = await s.item("Milk", "costco");
    const store = (await s.snapshot()).stores[0];
    await s.ok("store.rename", store.id, { name: "Costco" }, store.revision);
    const second = await s.item("Eggs", "costco");
    await s.item("Bread", "costco");
    await s.item("Rice", "H Mart");
    await s.f.stop();
    execFileSync("python3", [
      "-c",
      "import sqlite3,sys;d=sqlite3.connect(sys.argv[1]);d.execute('DROP TABLE household_stores');d.commit()",
      join(s.f.data, "field-notes.sqlite3"),
    ]);
    await s.f.start();
    assert.deepEqual(await s.names(), ["Costco", "H Mart"]);
    for (const item of [first, second]) {
      const now = await s.shown(item.id);
      assert.equal(now.data.store, "Costco");
      assert.equal(now.revision, item.revision);
    }
    // A later restart does not rebuild the list.
    const ids = (await s.snapshot()).stores.map((v) => v.id);
    await s.f.stop();
    await s.f.start();
    assert.deepEqual(
      (await s.snapshot()).stores.map((v) => v.id),
      ids,
    );
  } finally {
    await s.f.close();
  }
});

test("A restored item brings its store back, and backups and resets cover the list", async () => {
  const s = await scene();
  try {
    const milk = await s.item("Milk", "Aldi");
    const aldi = (await s.snapshot()).stores[0];
    await s.ok("store.rename", aldi.id, { name: "Aldi Süd" }, aldi.revision);
    await s.ok("task.delete", milk.id, {}, milk.revision);
    await s.ok("store.delete", aldi.id, {}, aldi.revision + 1);
    const recovery = async (body) => {
      const { epoch, generation } = await s.snapshot();
      const r = await s.f.request("/api/recovery", {
        token: s.token,
        body: { epoch, generation, ...body },
      });
      assert.equal(r.status, 200, JSON.stringify(r.data));
      return r.data;
    };
    const { entries } = await recovery({
      action: "versions",
      target: milk.id,
      limit: 50,
    });
    const preview = await recovery({
      action: "preview",
      source: entries.at(-1).id,
    });
    await recovery({
      action: "apply",
      preview_id: preview.preview_id,
      operation_id: randomUUID(),
      confirmation: preview.confirmation_phrase,
      reviewed: true,
    });
    assert.equal((await s.shown(milk.id)).data.store, "Aldi");
    assert.deepEqual(await s.names(), ["Aldi"]);

    await s.ok("store.create", randomUUID(), { name: "Unused shop" });
    const backup = await s.f.request("/api/admin/backup", { token: s.token });
    assert.equal(backup.status, 200);
    const file = join(s.f.root, "backup.enc"),
      copy = join(s.f.root, "restored");
    writeFileSync(file, backup.data, { mode: 0o600 });
    await s.f.stop();
    s.f.restore(file, copy);
    await s.f.start(copy);
    const token = await s.f.login();
    assert.deepEqual(
      (await s.snapshot(token)).stores.map((v) => v.name).sort(),
      ["Aldi", "Unused shop"],
    );
    await s.f.stop();
    await s.f.start();
    const { generation } = await s.snapshot();
    const cleared = await s.f.request("/api/admin", {
      token: s.token,
      body: {
        action: "workspace.clear",
        confirmation: "CLEAR WORKSPACE",
        generation,
      },
    });
    assert.equal(cleared.status, 200, JSON.stringify(cleared.data));
    assert.deepEqual((await s.snapshot()).stores, []);
  } finally {
    await s.f.close();
  }
});

test("The web page uses the same matching rule and catches likely slips", () => {
  const context = {};
  vm.runInNewContext(
    readFileSync("apps/admin/stores.js", "utf8") +
      "\nthis.FieldStores = FieldStores;",
    context,
  );
  const { key, find, similar, fromHost } = context.FieldStores;
  for (const name of [
    "Trader Joe's",
    "trader joes",
    " TRADER  JOE’S ",
    "Trader-Joes",
  ])
    assert.equal(key(name), "traderjoes");
  assert.equal(key(" ★ "), "★");
  const stores = [
    { id: "1", name: "Costco", aliases: ["Price Club"] },
    { id: "2", name: "Aldi", aliases: [] },
    { id: "3", name: "Amazon", aliases: [] },
  ];
  assert.equal(find(stores, "price club").name, "Costco");
  assert.equal(find(stores, ""), null);
  for (const slip of ["Cosctco", "Costo", "Cotsco"])
    assert.equal(similar(stores, slip)?.name, "Costco", slip);
  for (const other of ["Costco", "Lidl", "Aldi 2", "Al", "Market"])
    assert.equal(similar(stores, other), null, other);
  assert.equal(fromHost(stores, "www.amazon.com"), "Amazon");
  assert.equal(fromHost(stores, "smile.amazon.co.uk"), "Amazon");
  assert.equal(fromHost(stores, "www.example.com"), "example.com");
});
