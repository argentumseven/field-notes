// Household stores. The server keeps one list and one spelling per store; the
// page picks from it, so nobody retypes a name on every item.
const FieldStores = (() => {
  const tidy = (name) => (name || "").replace(/[\s\p{Cc}]+/gu, " ").trim();
  // Same rule as the server: case, spacing and punctuation are not a new store.
  const key = (name) =>
    (
      tidy(name)
        .toLowerCase()
        .match(/[\p{Alphabetic}\p{N}]/gu) || []
    ).join("") || tidy(name).toLowerCase();
  const find = (stores, name) => {
    const wanted = key(name);
    if (!wanted) return null;
    return (
      stores.find((s) => key(s.name) === wanted) ||
      stores.find((s) => (s.aliases || []).some((a) => key(a) === wanted)) ||
      null
    );
  };
  // How many letters differ, counting two swapped neighbours as one slip.
  function slips(a, b) {
    const rows = [[...Array(b.length + 1).keys()]];
    for (let i = 1; i <= a.length; i++) {
      rows[i] = [i];
      for (let j = 1; j <= b.length; j++) {
        rows[i][j] = Math.min(
          rows[i - 1][j] + 1,
          rows[i][j - 1] + 1,
          rows[i - 1][j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1),
        );
        if (i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1])
          rows[i][j] = Math.min(rows[i][j], rows[i - 2][j - 2] + 1);
      }
    }
    return rows[a.length][b.length];
  }
  // A likely misspelling of a store that already exists. Short names differ by
  // one letter too easily to guess.
  function similar(stores, name) {
    const typed = key(name);
    if (typed.length < 4 || find(stores, name)) return null;
    let best = null;
    for (const store of stores) {
      const other = key(store.name);
      if (other.length < 4) continue;
      // "Aldi 2" is a second shop, not a typing slip.
      if (typed.replace(/\p{N}/gu, "") !== typed || /\p{N}/u.test(other))
        continue;
      const allowed = Math.min(typed.length, other.length) >= 7 ? 2 : 1;
      if (Math.abs(typed.length - other.length) > allowed) continue;
      const distance = slips(typed, other);
      if (distance <= allowed && (!best || distance < best.distance))
        best = { store, distance };
    }
    return best?.store || null;
  }
  // A pasted link names the shop by its address: amazon.com is Amazon.
  function fromHost(stores, host) {
    const name = host.replace(/^www\./, "");
    const match =
      find(stores, name) ||
      name
        .split(".")
        .slice(0, -1)
        .map((part) => find(stores, part))
        .find(Boolean);
    return match ? match.name : name.slice(0, 120);
  }
  // Every store an item can be bought at. `store` alone is an item with one.
  const of = (data) =>
    data.stores?.length ? data.stores : data.store ? [data.store] : [];
  return { tidy, key, find, similar, fromHost, of };
})();

const householdStores = () =>
  [...(state.snapshot?.stores || [])].sort((a, b) =>
    a.name.localeCompare(b.name),
  );
// The name field shared by "Add a store" on an item and in the manager. It
// says when the store exists already and offers the likely intended one.
function storeNameInput(label, use, value = "", except = null, verb = "Use ") {
  const field = input(label, value),
    hint = el("p", "item-sub store-hint"),
    others = () => householdStores().filter((s) => s.id !== except);
  field.node.maxLength = 80;
  field.node.autocomplete = "off";
  const update = () => {
    const name = field.node.value,
      same = FieldStores.find(others(), name),
      close = same || FieldStores.similar(others(), name);
    hint.replaceChildren();
    if (!close) return;
    hint.append(
      same
        ? same.name + " is already in the list. "
        : "Did you mean " + close.name + "? ",
      button(verb + close.name, () => use(close), "quiet"),
    );
  };
  field.node.addEventListener("input", update);
  return { ...field, hint, update };
}
// Stores on an item: tap every one that sells it, or add a new one.
function storePicker(placeholder, values, enabled) {
  const label = placeholder.labels?.[0] || placeholder.previousElementSibling,
    box = el("div", "store-picker"),
    row = el("div", "store-filter"),
    chosen = [
      ...new Set(
        values.map((v) => FieldStores.find(householdStores(), v)?.name || v),
      ),
    ],
    extra = [];
  let adding = false;
  box.setAttribute("role", "group");
  box.setAttribute("aria-label", "Stores");
  const pick = (name) => {
    if (
      !householdStores().some((s) => s.name === name) &&
      !extra.includes(name)
    )
      extra.push(name);
    if (!chosen.includes(name)) chosen.push(name);
  };
  const typed = storeNameInput("New store name", (store) => {
    pick(store.name);
    close();
  });
  // A typed name joins the choice; an empty box is not an error.
  const take = () => {
    const name = FieldStores.tidy(typed.node.value);
    if (name) pick(FieldStores.find(householdStores(), name)?.name || name);
    close();
  };
  const form = el("div", "store-new"),
    close = () => {
      adding = false;
      typed.node.value = "";
      typed.update();
      draw();
      row.lastElementChild?.focus();
    };
  typed.node.onkeydown = (e) => {
    if (e.key !== "Enter") return;
    e.preventDefault();
    take();
  };
  form.append(
    typed.label,
    typed.node,
    button("Add this store", take),
    typed.hint,
  );
  function draw() {
    row.replaceChildren();
    const names = [
      ...new Set([
        ...householdStores().map((s) => s.name),
        ...chosen,
        ...extra,
      ]),
    ];
    for (const name of names) {
      const on = chosen.includes(name),
        chip = button(
          name,
          () => {
            if (on) chosen.splice(chosen.indexOf(name), 1);
            else chosen.push(name);
            draw();
            [...row.children].find((n) => n.textContent === name)?.focus();
          },
          "store-chip" + (on ? " selected" : ""),
        );
      chip.setAttribute("aria-pressed", String(on));
      chip.disabled = !enabled;
      row.append(chip);
    }
    if (!names.length && !enabled) row.append(el("span", "muted", "No store"));
    form.hidden = !adding;
    if (enabled && !adding)
      row.append(
        button(
          "Add a store…",
          () => {
            adding = true;
            draw();
            typed.node.focus();
          },
          "quiet",
        ),
      );
  }
  draw();
  box.append(
    row,
    form,
    el("p", "item-sub", "Choose every store that sells it, or none."),
  );
  if (label) label.textContent = "Stores";
  placeholder.replaceWith(box);
  return {
    value() {
      if (adding) take();
      return { store: chosen[0] || "", stores: [...chosen] };
    },
  };
}
// One tap per store. Counts are what is still to buy there.
function storeFilter(items, selected, choose) {
  const row = el("div", "store-filter"),
    open = (list) => list.filter((t) => t.data.status !== "done").length,
    at = (name) =>
      items.filter((t) => {
        const stores = FieldStores.of(t.data);
        return name ? stores.includes(name) : !stores.length;
      });
  row.setAttribute("role", "group");
  row.setAttribute("aria-label", "Filter by store");
  const names = [...new Set(items.flatMap((t) => FieldStores.of(t.data)))];
  if (selected && selected !== "__none" && !names.includes(selected))
    names.push(selected);
  names.sort((a, b) => a.localeCompare(b));
  const chip = (label, value, list) => {
    const n = button("", () => choose(value), "store-chip"),
      left = open(list);
    n.append(el("span", "", label));
    if (left) n.append(el("span", "count", String(left)));
    n.setAttribute("aria-label", label + (left ? ", " + left + " to buy" : ""));
    n.setAttribute("aria-pressed", String(selected === value));
    if (selected === value) n.classList.add("selected");
    row.append(n);
  };
  if (names.length) {
    chip("All stores", "", items);
    for (const name of names) chip(name, name, at(name));
    if (at("").length || selected === "__none")
      chip("No store", "__none", at(""));
  }
  if (mayWrite())
    row.append(
      button(
        names.length ? "Edit stores" : "Add stores",
        manageStores,
        "quiet",
      ),
    );
  return row;
}
// The household list itself. Anyone who may edit lists can change it.
async function manageStores() {
  const used = (store) =>
    records("task").filter((t) => FieldStores.of(t.data).includes(store.name))
      .length;
  let body,
    open = null;
  const act = async (...args) => {
    await mutate(...args);
    open = null;
    draw();
  };
  const run = (work) => async (value) => {
    $("#dialog-error").textContent = "";
    try {
      await work(value);
    } catch (e) {
      $("#dialog-error").textContent = e.message;
    }
  };
  const onEnter = (node, work) =>
    (node.onkeydown = (e) => {
      if (e.key !== "Enter") return;
      e.preventDefault();
      work();
    });
  const show = (store, mode) => {
    open =
      open?.id === store.id && open.mode === mode
        ? null
        : { id: store.id, mode };
    draw();
  };
  function renameForm(store) {
    const edit = el("div", "store-row-edit");
    const typed = storeNameInput(
      "New name",
      run((other) =>
        act("store.merge", store.id, { into: other.id }, store.revision),
      ),
      store.name,
      store.id,
      "Combine with ",
    );
    const save = run(() =>
      act("store.rename", store.id, { name: typed.node.value }, store.revision),
    );
    onEnter(typed.node, save);
    edit.append(
      typed.label,
      typed.node,
      button("Save name", save, "primary"),
      typed.hint,
    );
    setTimeout(() => typed.node.focus());
    return edit;
  }
  function deleteForm(store, count) {
    const ask = el("div", "store-row-delete");
    ask.append(
      el(
        "p",
        "",
        (count === 1 ? "1 item stays" : count + " items stay") +
          " on your lists without this store.",
      ),
      button(
        "Delete " + store.name,
        run(() => act("store.delete", store.id, {}, store.revision)),
        "danger",
      ),
      button("Keep", () => show(store, "delete")),
    );
    return ask;
  }
  function draw() {
    const list = el("div", "store-list"),
      stores = householdStores();
    if (!stores.length)
      list.append(el("p", "muted", "No stores yet. Add the ones you shop at."));
    for (const store of stores) {
      const row = el("section", "store-row"),
        count = used(store),
        title = el("div", "store-row-title"),
        action = (label, work, cls) => {
          const b = button(label, work, cls);
          b.setAttribute("aria-label", label + " " + store.name);
          return b;
        };
      title.append(
        el("strong", "", store.name),
        el("span", "muted", count ? plural(count, "item") : "Not used"),
      );
      row.append(
        title,
        action("Rename", () => show(store, "rename"), "quiet"),
        action(
          "Delete",
          () =>
            count
              ? show(store, "delete")
              : run(() => act("store.delete", store.id, {}, store.revision))(),
          "quiet danger-text",
        ),
      );
      if (open?.id === store.id)
        row.append(
          open.mode === "rename" ? renameForm(store) : deleteForm(store, count),
        );
      list.append(row);
    }
    body.querySelector(".store-list").replaceWith(list);
  }
  await formDialog(
    "Stores",
    "Shared by the whole household. Items pick from this list.",
    [],
    async () => {},
    "Done",
    () => {
      body = $("#dialog-body");
      const box = el("div", "store-add");
      const clear = () => {
        typed.node.value = "";
        typed.update();
        typed.node.focus();
      };
      const typed = storeNameInput("Add a store", clear);
      const save = run(async () => {
        const name = FieldStores.tidy(typed.node.value);
        if (!name) return typed.node.focus();
        if (FieldStores.find(householdStores(), name)) return typed.update();
        await act("store.create", uuid(), { name }, null);
        clear();
      });
      onEnter(typed.node, save);
      box.append(
        typed.label,
        typed.node,
        button("Add store", save, "primary"),
        typed.hint,
      );
      body.append(box, el("div", "store-list"));
      draw();
    },
    true,
  ).catch((e) => {
    if (!(e instanceof DialogCanceled)) throw e;
  });
}
