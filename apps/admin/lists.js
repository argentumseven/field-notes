// List schemas, field choices and rolling checklists. No retailer requests.
const listFieldLabels = {
  quantity: "Quantity",
  store: "Store",
  notes: "Notes",
  link_url: "Web link",
  price: "Price",
  images: "Attached images",
  assignee: "Assigned to",
  due: "Due date",
  planned_for: "Planned day",
  priority: "Priority",
  estimate_minutes: "Effort",
};
const listTemplates = {
  general: "General list",
  tasks: "Task list",
  groceries: "Groceries",
  shopping: "Online shopping",
  custom: "Custom list",
};
// What each list type is for, what its checked items are called and how its
// items can be grouped. "tasks" is stored as a general list whose items are
// work tasks.
const listTypeInfo = {
  general: {
    blurb: "A simple checklist for anything you come back to.",
    done: "Checked",
    open: "unchecked",
    groups: [
      ["none", "No grouping"],
      ["item_category", "Item category"],
    ],
    placeholder: "Add an item",
  },
  tasks: {
    blurb:
      "Work with owners, due dates and priority. Items also appear in Tasks and count toward project progress.",
    done: "Done",
    open: "open",
    groups: [
      ["assignee", "Assigned to"],
      ["due", "Due date"],
      ["none", "No grouping"],
    ],
    placeholder: "Add a task",
  },
  groceries: {
    blurb:
      "Food and household shopping with quantities, stores and categories. Upcoming meals suggest what to add.",
    done: "In the cart",
    open: "to buy",
    groups: [
      ["item_category", "Item category"],
      ["store", "Store"],
      ["none", "No grouping"],
    ],
    placeholder: "Add an item, e.g. 2 onions",
  },
  shopping: {
    blurb: "Things to buy online, with links, prices and a running total.",
    done: "Bought",
    open: "to buy",
    groups: [
      ["store", "Store"],
      ["none", "No grouping"],
    ],
    placeholder: "Add an item or paste a link",
  },
  custom: {
    blurb: "Only the fields you choose, for collections, packing or anything else.",
    done: "Checked",
    open: "unchecked",
    groups: [
      ["none", "No grouping"],
      ["item_category", "Item category"],
    ],
    placeholder: "Add an item",
  },
};
const listType = (list) =>
  list.data.items_are_tasks
    ? "tasks"
    : listTypeInfo[list.data.template]
      ? list.data.template
      : "general";
function listSubtitle(list) {
  const notes = (list.data.notes || "").split("\n")[0].trim();
  return notes ? notes.slice(0, 200) : listTypeInfo[listType(list)].blurb;
}
function shortDate(day) {
  return new Date(day + "T12:00").toLocaleDateString([], {
    month: "short",
    day: "numeric",
  });
}
function dueGroup(day) {
  if (!day) return "No due date";
  const today = FieldPlanning.localDay();
  if (day < today) return "Overdue";
  if (day === today) return "Today";
  return day <= FieldPlanning.shiftDay(today, 7) ? "Next 7 days" : "Later";
}
function formatPrice(price, currency = "USD") {
  const amount = Number(price);
  try {
    return new Intl.NumberFormat([], {
      style: "currency",
      currency: currency || "USD",
    }).format(amount);
  } catch {
    return (currency || "USD") + " " + price;
  }
}
// The header of a list: its type and category, then what is left to do —
// a running total for priced lists and progress for work lists.
function listSummary(list, items, info) {
  const box = el("section", "list-summary"),
    badges = typeBadges(list),
    open = items.filter((t) => t.data.status !== "done"),
    done = items.length - open.length,
    facts = el("div", "list-summary-facts");
  facts.append(
    el("span", "list-fact", open.length + " " + info.open),
    el("span", "list-fact muted", done + " " + info.done.toLowerCase()),
  );
  if (fieldsOf(list).includes("price")) {
    const totals = new Map();
    for (const t of open)
      if (t.data.price && Number.isFinite(Number(t.data.price)))
        totals.set(
          t.data.currency || "USD",
          (totals.get(t.data.currency || "USD") || 0) +
            Math.round(Number(t.data.price) * 100),
        );
    if (totals.size)
      facts.append(
        el(
          "span",
          "list-fact",
          [...totals]
            .map(([currency, cents]) => formatPrice(cents / 100, currency))
            .join(" + ") + " to spend",
        ),
      );
  }
  box.append(badges, facts);
  if (list.data.items_are_tasks && items.length) {
    const meter = el("div", "list-progress"),
      bar = el("span", "list-progress-bar");
    bar.style.width = Math.round((done / items.length) * 100) + "%";
    meter.append(bar);
    meter.setAttribute("role", "progressbar");
    meter.setAttribute("aria-label", "Done");
    meter.setAttribute("aria-valuemin", "0");
    meter.setAttribute("aria-valuemax", String(items.length));
    meter.setAttribute("aria-valuenow", String(done));
    box.append(meter);
  }
  return box;
}
// One line and Enter adds an item; "Add item" with nothing typed opens the
// full item dialog with every field.
function quickAddForm(list, info, view, finished = false) {
  const form = el("form", "quick-add"),
    field = el("input"),
    add = el("button", "primary", "Add item");
  field.type = "text";
  // A refresh while the field is not focused redraws the page; keep the text.
  field.value = view.quickDraft || "";
  field.oninput = () => (view.quickDraft = field.value);
  field.placeholder = info.placeholder;
  field.maxLength = 2048;
  field.autocomplete = "off";
  field.setAttribute("aria-label", "Quick add to " + list.data.title);
  field.dataset.liveRefresh = "quick-add:" + list.id;
  add.type = "submit";
  add.title = "Add what you typed, or open every field when the box is empty";
  field.disabled = add.disabled = finished;
  // New items join the store being shown; otherwise the last one picked here.
  let shop = null;
  form.append(field);
  if (fieldsOf(list).includes("store") && householdStores().length) {
    shop = select(
      "Store for new items",
      [["", "No store"], ...householdStores().map((s) => [s.name, s.name])],
      "",
    ).node;
    shop.setAttribute("aria-label", "Store for new items");
    shop.value = view.store
      ? view.store === "__none"
        ? ""
        : view.store
      : FieldStores.find(householdStores(), view.addStore)?.name || "";
    shop.onchange = () => (view.addStore = shop.value);
    shop.disabled = finished;
    form.append(shop);
  }
  form.append(add);
  form.onsubmit = async (event) => {
    event.preventDefault();
    const data = quickItem(list, field.value);
    if (!data)
      return editListItem(list, null, shop?.value || "").catch((e) => {
        if (!(e instanceof DialogCanceled)) notice(e.message);
      });
    if (shop?.value && !data.store) data.store = shop.value;
    // Saving redraws the page, so the draft is cleared first and only put
    // back if the item could not be added.
    const typed = field.value;
    view.quickDraft = "";
    try {
      add.disabled = true;
      await mutate("task.create", uuid(), data, null);
      notice("Added " + data.title);
    } catch (e) {
      view.quickDraft = typed;
      notice(e.message);
    } finally {
      add.disabled = false;
    }
    const next = document.querySelector(
      '[data-live-refresh="quick-add:' + list.id + '"]',
    );
    if (next) {
      next.value = view.quickDraft || "";
      next.focus();
    }
  };
  return form;
}
// Quick add: one line becomes an item. Grocery lines keep their amount as the
// quantity; a pasted link on a shopping list becomes the item's link. The
// category is never guessed: only a person sets it.
function quickItem(list, text) {
  const fields = fieldsOf(list),
    type = listType(list),
    line = text.trim().replace(/\s+/g, " "),
    data = { project_id: list.id };
  if (!line) return null;
  // Same rule as the item dialog: a category only where the list's item
  // context does not already classify its items.
  if (!itemContext({ category: list.data.category }, list).scoped)
    data.category = list.data.category || "general";
  const link = /^https?:\/\/\S+$/i.test(line) ? safeShoppingLink(line) : null;
  if (link && fields.includes("link_url")) {
    const url = new URL(link),
      slug = decodeURIComponent(url.pathname.split("/").filter(Boolean).pop() || "")
        .replace(/[-_]+/g, " ")
        .replace(/\.[a-z0-9]+$/i, "")
        .trim();
    return {
      ...data,
      title: (slug && !/^\d+$/.test(slug) ? slug : url.hostname).slice(0, 240),
      link_url: link,
      ...(fields.includes("store")
        ? { store: FieldStores.fromHost(householdStores(), url.hostname) }
        : {}),
    };
  }
  if (type === "groceries" || (fields.includes("quantity") && type !== "tasks")) {
    const parsed = FieldMeals.parse(line);
    return {
      ...data,
      title: (parsed.quantity ? parsed.name : line).slice(0, 240),
      ...(parsed.quantity && fields.includes("quantity")
        ? { quantity: parsed.quantity.slice(0, 80) }
        : {}),
    };
  }
  return { ...data, title: line.slice(0, 240) };
}
const defaultListFields = (type) =>
  type === "tasks"
    ? [
        "notes",
        "assignee",
        "due",
        "planned_for",
        "priority",
        "estimate_minutes",
        "images",
      ]
    : type === "groceries"
      ? ["quantity", "store", "notes"]
      : type === "shopping"
        ? ["quantity", "link_url", "images"]
        : type === "custom"
          ? []
          : ["notes"];
const fieldsOf = (list) => [
  ...new Set([
    ...(list.data.fields || defaultListFields(list.data.template || "general")),
  ]),
];
// `created(id)` keeps the person on the current page after creating, for
// example when Meals creates a grocery list to add ingredients to.
async function newCollection(kind = "list", defaults = {}, created = null) {
  return collectionEditor(kind, null, defaults, created);
}
async function editCollection(record) {
  return collectionEditor(record.kind, record);
}
async function collectionEditor(kind, record, defaults = {}, created = null) {
  const d = record?.data || defaults,
    isList = kind === "list",
    chosen =
      d.fields ||
      defaultListFields(d.items_are_tasks ? "tasks" : d.template || "general");
  const fields = [
    {
      key: "title",
      label: isList ? "List name" : "Project name",
      value: d.title,
      max: 160,
    },
    // The type decides the defaults below it, so it comes right after the name.
    ...(isList
      ? [
          {
            key: "template",
            label: "List type",
            options: Object.entries(listTemplates),
            value: d.items_are_tasks ? "tasks" : d.template || "general",
          },
        ]
      : []),
    {
      key: "notes",
      label: "Description",
      type: "textarea",
      value: d.notes,
      required: false,
      max: 16384,
    },
    { ...categoryField(record), value: d.category || "general" },
    ...(!isList
      ? [
          {
            key: "assignee",
            label: "Project coordinator",
            options: assignmentOptions(),
            value: d.assignee || "",
            required: false,
          },
          {
            key: "due",
            label: "Project target date · optional",
            type: "date",
            value: d.due || "",
            required: false,
          },
          {
            key: "status",
            label: "Project state",
            options: [
              ["active", "Active"],
              ["on_hold", "On hold"],
              ["archived", "Finished"],
            ],
            value: d.status || "active",
          },
        ]
      : [
          {
            key: "project_id",
            label: "Group under a project · optional",
            options: [
              ["", "Standalone list"],
              ...records("project").map((p) => [p.id, p.data.title]),
            ],
            value: d.project_id || "",
            required: false,
          },
          {
            key: "items_are_tasks",
            label:
              "Items are work tasks · include in Tasks and project progress",
            type: "checkbox",
            value: !!d.items_are_tasks,
          },
        ]),
    ...(isList
      ? [
          ...Object.entries(listFieldLabels).map(([key, label]) => ({
            key: "field_" + key,
            label,
            type: "checkbox",
            value: chosen.includes(key),
          })),
          {
            key: "perpetual",
            label: "Rolling list · keep using it",
            type: "checkbox",
            value: d.perpetual !== false,
          },
          {
            key: "notify_additions",
            label: "Notify when items are added",
            type: "checkbox",
            value: d.notify_additions !== false,
          },
          {
            key: "item_reminders",
            label: "Scheduled item reminders",
            type: "checkbox",
            value: d.item_reminders !== false,
          },
        ]
      : []),
    ...(record &&
    isList &&
    records("task").some((t) => t.data.project_id === record.id)
      ? [
          {
            key: "conversion_confirmation",
            label: "For changing work-task status: type CONVERT LIST",
            required: false,
          },
        ]
      : []),
    ...(record
      ? [
          {
            key: "action",
            label: "Action",
            options: [
              ["save", "Save changes"],
              ["delete", "Delete empty " + kind],
            ],
          },
          {
            key: "confirmation",
            label: "For deletion, type DELETE",
            required: false,
          },
        ]
      : []),
  ];
  await formDialog(
    record ? "Edit " + kind : "New " + kind,
    isList
      ? "The type sets sensible starting fields. Changing fields later changes what you see, never existing values or reminders."
      : "An outcome with its own tasks and context.",
    fields,
    async (v) => {
      if (v.action === "delete") {
        if (v.confirmation !== "DELETE")
          throw Error("Type DELETE to remove this " + kind + ".");
        await mutate(kind + ".delete", record.id, {}, record.revision);
        state.project = null;
        state.page = isList ? "lists" : "projects";
        render();
        return;
      }
      const direct =
        record && isList
          ? records("task").filter((t) => t.data.project_id === record.id)
          : [];
      if (
        record &&
        isList &&
        direct.length &&
        Boolean(v.items_are_tasks) !== Boolean(record.data.items_are_tasks) &&
        v.conversion_confirmation !== "CONVERT LIST"
      )
        throw Error(
          "Review the change in task visibility and type CONVERT LIST.",
        );
      const data = {
        title: v.title,
        category: v.category,
        ...(record?.data.category?.startsWith("custom:") &&
        v.category !== record.data.category
          ? { category_override: true }
          : {}),
        notes: v.notes,
        ...(isList
          ? {
              template: v.template === "tasks" ? "general" : v.template,
              project_id: v.project_id || "",
              items_are_tasks: !!v.items_are_tasks,
              fields: Object.keys(listFieldLabels).filter(
                (key) => v["field_" + key],
              ),
              perpetual: v.perpetual,
              notify_additions: v.notify_additions,
              item_reminders:
                v.template === "groceries"
                  ? (record?.data.item_reminders ?? false)
                  : v.item_reminders,
            }
          : { status: v.status, due: v.due || "", assignee: v.assignee || "" }),
      };
      const id = record?.id || uuid();
      await mutate(
        kind + (record ? ".update" : ".create"),
        id,
        data,
        record?.revision ?? null,
      );
      if (!record && created) created(id);
      else if (!record) {
        state.page =
          isList && data.project_id ? "tasks" : isList ? "lists" : "projects";
        state.project = isList ? data.project_id || null : null;
        state.projectGroup = "";
        render();
      }
    },
    record ? "Save changes" : "Create " + kind,
    (nodes) => {
      if (isList) {
        // "Task list" is the one control for work items; the stored flag
        // follows it.
        nodes.items_are_tasks.closest("label").hidden = true;
        const typeHelp = el("p", "item-sub list-type-help");
        nodes.template.after(typeHelp);
        if (record) {
          const affected = records("task").filter(
            (t) => t.data.project_id === record.id,
          );
          if (affected.length) {
            const preview = el("p", "muted", "");
            const show = () => {
              const changed =
                nodes.items_are_tasks.checked !==
                Boolean(record.data.items_are_tasks);
              preview.textContent = changed
                ? "Conversion preview: " +
                  affected.length +
                  " existing items keep their IDs, notes, categories and attachments, but " +
                  (nodes.items_are_tasks.checked
                    ? "will enter Tasks and project work progress."
                    : "will become checklist/reference items and leave work progress.") +
                  " Existing in-progress work must be released first. Type CONVERT LIST before saving."
                : "Changing the list's type or visible fields does not erase item data.";
            };
            nodes.items_are_tasks.addEventListener("change", show);
            nodes.template.addEventListener("change", () =>
              setTimeout(show, 0),
            );
            typeHelp.after(preview);
            show();
          }
        }
        const group = el("details", "field-options"),
          summary = el("summary");
        group.append(summary);
        nodes.perpetual.closest("label").before(group);
        const labels = Object.keys(listFieldLabels).map((key) => [
          key,
          nodes["field_" + key].closest("label"),
        ]);
        for (const [, label] of labels) group.append(label);
        const update = () => {
          summary.textContent =
            "Customize fields · " +
            Object.keys(listFieldLabels).filter(
              (key) => nodes["field_" + key].checked,
            ).length +
            " selected";
        };
        const arrange = () => {
          nodes.item_reminders.closest("label").hidden =
            nodes.template.value === "groceries";
          const price = nodes.field_price.closest("label");
          if (nodes.template.value === "shopping") group.before(price);
          else group.append(price);
          group.open = nodes.template.value === "custom";
          typeHelp.textContent = (
            listTypeInfo[nodes.template.value] || listTypeInfo.general
          ).blurb;
          update();
        };
        for (const key of Object.keys(listFieldLabels))
          nodes["field_" + key].onchange = update;
        nodes.template.onchange = () => {
          if (
            !record &&
            nodes.category.value === "general" &&
            nodes.template.value === "groceries"
          )
            nodes.category.value = "food";
          nodes.items_are_tasks.checked = nodes.template.value === "tasks";
          const selected = defaultListFields(nodes.template.value);
          for (const key of Object.keys(listFieldLabels))
            nodes["field_" + key].checked = selected.includes(key);
          arrange();
        };
        arrange();
      }
      if (record) {
        for (const key of ["action", "confirmation"])
          nodes[key].hidden = nodes[key].previousElementSibling.hidden = true;
        const remove = button(
          "Delete " + kind + "…",
          () => {
            const deleting = nodes.action.value !== "delete";
            nodes.action.value = deleting ? "delete" : "save";
            nodes.confirmation.hidden =
              nodes.confirmation.previousElementSibling.hidden = !deleting;
            $("#dialog-submit").textContent = deleting
              ? "Delete " + kind
              : "Save changes";
            remove.textContent = deleting
              ? "Keep " + kind
              : "Delete " + kind + "…";
            if (deleting) nodes.confirmation.focus();
          },
          "danger",
        );
        remove.disabled = state.snapshot.records.some(
          (t) => t.id !== record.id && t.data.project_id === record.id,
        );
        $("#dialog-body").append(remove);
      }
    },
  );
}

function renderCollections(root) {
  const kinds =
    state.page === "lists"
      ? ["list"]
      : state.page === "projects"
        ? ["project"]
        : ["list", "project"];
  state.libraryViews ||= {};
  const view = (state.libraryViews[state.page] ||= {
    query: "",
    template: "*",
    category: "*",
    sort: "title",
    status: "current",
  });
  const tools = el("div", "toolbar"),
    filters = el("div", "view-filters"),
    library = el("section", "collection-library");
  // Search and the create action share the first row, as on every page.
  const search = el("input");
  search.type = "search";
  search.placeholder =
    kinds.length === 1 ? "Search " + kinds[0] + "s" : "Search lists and projects";
  search.setAttribute("aria-label", "Search names and descriptions");
  search.value = view.query;
  search.oninput = () => {
    view.query = search.value;
    draw();
  };
  tools.append(search);
  if (mayWrite())
    for (const kind of kinds)
      tools.append(button("New " + kind, () => newCollection(kind), "primary"));
  if (kinds.includes("list") && mayWrite())
    tools.append(button("Edit stores", manageStores));
  root.append(tools);
  const choice = (label, key, options) => {
    const n = select(label, options, view[key]),
      box = el("label");
    box.append(n.label, n.node);
    n.node.onchange = () => {
      view[key] = n.node.value;
      draw();
    };
    filters.append(box);
  };
  if (kinds.includes("list"))
    choice("List type", "template", [
      ["*", "All types"],
      ...Object.entries(listTemplates),
    ]);
  choice("Category", "category", [
    ["*", "All categories"],
    ...categoryFilterChoices(),
  ]);
  if (kinds.includes("project"))
    choice("Project state", "status", [
      ["current", "Current projects"],
      ["active", "Active"],
      ["on_hold", "On hold"],
      ["archived", "Finished"],
      ["all", "All projects"],
    ]);
  choice("Sort by", "sort", [
    ["title", "Name A–Z"],
    ["updated", "Recently changed"],
  ]);
  root.append(filters, library);
  function draw() {
    return preserveViewport(drawItems);
  }
  function drawItems() {
    library.replaceChildren();
    const group = containers()
      .filter(
        (c) =>
          kinds.includes(c.kind) &&
          (c.kind !== "project" ||
            view.status === "all" ||
            (view.status === "current"
              ? (c.data.status || "active") !== "archived"
              : (c.data.status || "active") === view.status)) &&
          (view.template === "*" ||
            c.kind !== "list" ||
            (c.data.items_are_tasks
              ? "tasks"
              : c.data.template || "general") === view.template) &&
          (view.category === "*" ||
            categoryKey(c.data.category) === categoryKey(view.category)) &&
          (c.data.title + " " + c.data.notes)
            .toLocaleLowerCase()
            .includes(view.query.toLocaleLowerCase()),
      )
      .sort((a, b) =>
        view.sort === "updated"
          ? (b.kind === "project"
              ? FieldProjects.graph().rollup(b, FieldPlanning.localDay())
                  .activity
              : b.data.last_activity_at || b.data.updated_at || 0) -
            (a.kind === "project"
              ? FieldProjects.graph().rollup(a, FieldPlanning.localDay())
                  .activity
              : a.data.last_activity_at || a.data.updated_at || 0)
          : a.data.title.localeCompare(b.data.title),
      );
    if (!group.length)
      library.append(
        el(
          "p",
          "empty",
          "No collections match. Change a filter or create a list/project.",
        ),
      );
    for (const c of group) {
      const row = button(
        "",
        () => {
          state.project = c.id;
          state.page = "tasks";
          state.query = "";
          render();
        },
        "collection-row",
      );
      row.setAttribute("aria-label", "Open " + c.kind + ": " + c.data.title);
      const facts = el("span", "collection-facts");
      row.append(
        typeBadges(c, { kind: c.kind === "list" }),
        el("strong", "", c.data.title),
        facts,
      );
      if (c.data.notes) row.append(el("span", "collection-notes", c.data.notes));
      if (c.kind === "project") {
        // One summary line and a bar instead of two overlapping counts.
        const stats = FieldProjects.graph().rollup(c, FieldPlanning.localDay());
        facts.append(
          el("span", "state-pill", FieldProjects.stateLabel(c, stats)),
          el("span", "", stats.done + " of " + plural(stats.total, "task") + " done"),
        );
        const progress = el("span", "collection-progress"),
          bar = el("span", "list-progress"),
          fill = el("span", "list-progress-bar");
        bar.setAttribute("aria-hidden", "true");
        fill.style.width =
          (stats.total ? Math.round((stats.done / stats.total) * 100) : 0) + "%";
        bar.append(fill);
        progress.append(bar);
        if (stats.overdue)
          progress.append(el("span", "fact-overdue", stats.overdue + " overdue"));
        row.append(progress);
      } else {
        const open = records("task").filter(
          (t) => t.data.project_id === c.id && t.data.status !== "done",
        ).length;
        facts.append(el("span", "", open + " " + listTypeInfo[listType(c)].open));
      }
      if (c.kind === "list" && c.data.project_id)
        row.append(
          el(
            "span",
            "item-sub",
            "In " + (byId(c.data.project_id)?.data.title || "Project"),
          ),
        );
      library.append(row);
    }
  }
  draw();
}
async function unbundleWorkList(list) {
  const tasks = records("task").filter((t) => t.data.project_id === list.id);
  if (!tasks.length) return notice("This list has no tasks to release.");
  const children = tasks.flatMap((t) => [
    t,
    ...state.snapshot.records.filter((r) => r.data.task_id === t.id),
  ]);
  const basis = {
    epoch: state.snapshot.epoch,
    generation: state.snapshot.generation,
  };
  await formDialog(
    "Unbundle work list · " + list.data.title,
    "Release " +
      tasks.length +
      " tasks to Inbox, preserving their titles, categories, comments, attachments, dates and completion states. The list itself stays as an empty list. You can separately delete the list afterward. No records are deleted.",
    [{ key: "confirmation", label: "Type UNBUNDLE" }],
    async (v) => {
      if (v.confirmation !== "UNBUNDLE")
        throw Error("Type UNBUNDLE to release tasks.");
      await mutate(
        "list.unbundle",
        list.id,
        { contents: children.map((r) => ({ id: r.id, revision: r.revision })) },
        list.revision,
        basis,
      );
      notice(
        "Tasks released to Inbox. The empty list remains and can be deleted separately.",
      );
    },
    "Release tasks",
  );
}
function safeShoppingLink(value) {
  try {
    const url = new URL(value);
    return ["http:", "https:"].includes(url.protocol) &&
      !url.username &&
      !url.password
      ? url.href
      : null;
  } catch {
    return null;
  }
}
// Suggestions from meals planned in the next 7 days, added to this list.
function mealGroceryPanel(root, list) {
  const s = mealShopping();
  if (!s.items.length) return;
  const panel = el("details", "meal-grocery-panel"),
    summary = el("summary"),
    needed = s.needed.length,
    { rows, more, shown } = mealSuggestionRows(s, list, "list:" + list.id);
  panel.open =
    shown.length > 0 && readSetting("field-notes-meal-panel") !== "closed";
  panel.ontoggle = () => {
    try {
      localStorage.setItem(
        "field-notes-meal-panel",
        panel.open ? "open" : "closed",
      );
    } catch {}
  };
  const title = el("span", "meal-grocery-title");
  title.append(
    el("strong", "", "For upcoming meals"),
    el(
      "span",
      "muted",
      needed ? needed + " to buy" : "Everything is on a list or at home",
    ),
  );
  summary.append(title);
  panel.append(summary);
  const others = [
    s.counts.listed ? s.counts.listed + " already on a list" : "",
    s.counts.bought ? s.counts.bought + " bought recently" : "",
  ].filter(Boolean);
  panel.append(
    el(
      "p",
      "meal-shopping-note",
      "From meals planned in the next 7 days" +
        (others.length ? " · " + others.join(" · ") : "") +
        ". Nothing is added until you choose.",
    ),
  );
  if (shown.length) panel.append(rows);
  if (more || (mayWrite() && needed > 1)) {
    const foot = el("footer", "meal-shopping-foot"),
      left = el("div", "meal-shopping-foot-start"),
      right = el("div", "meal-shopping-foot-end");
    if (more) left.append(more);
    if (mayWrite() && needed > 1)
      right.append(
        button(
          "Add all " + needed,
          () => addMealGroceries(s.needed, list).catch((e) => notice(e.message)),
          "primary",
        ),
      );
    foot.append(left, right);
    panel.append(foot);
  }
  root.append(panel);
}
// One labelled detail on a list row, for example "Store" with its chips.
function listFact(label, value, kind = "") {
  const fact = el("span", ("list-fact-item " + kind).trim());
  fact.append(el("span", "fact-label", label));
  for (const text of [value].flat()) fact.append(el("span", "fact-value", text));
  return fact;
}
function renderChecklist(root, list) {
  state.listViews ||= {};
  const view = (state.listViews[list.id] ||= {
    query: "",
    store: "",
    sort: "title",
    status: "all",
    itemCategory: "all",
  });
  const fields = fieldsOf(list),
    type = listType(list),
    info = listTypeInfo[type],
    all = records("task").filter((t) => t.data.project_id === list.id);
  if (!fields.includes("store")) view.store = "";
  // Someone may rename or merge the store this page is filtered by.
  if (view.store && view.store !== "__none")
    view.store =
      FieldStores.find(householdStores(), view.store)?.name || view.store;
  view.itemCategory ??= "all";
  // One name for the category everywhere on this page, the same as in the item form.
  const categories = itemContext({ category: list.data.category }, list);
  const groups = info.groups
    .filter(
      ([key]) =>
        (key !== "store" || fields.includes("store")) &&
        (key !== "assignee" || fields.includes("assignee")) &&
        (key !== "due" || fields.includes("due")),
    )
    .map(([key, label]) => [
      key,
      key === "item_category" ? categories.label : label,
    ]);
  // Until a grouping is chosen, use the first one this list's items can
  // actually fill, so a list without categories is not one "Uncategorized" pile.
  if (!view.groupChosen || !groups.some(([key]) => key === view.group))
    view.group =
      (
        groups.find(([key]) =>
          key === "store"
            ? all.some((t) => FieldStores.of(t.data).length)
            : key === "item_category"
              ? type === "groceries" && all.some((t) => t.data.item_category)
              : true,
        ) || groups.find(([key]) => key === "none") || groups[0]
      )[0];
  if (
    !["title", "added", "updated", "item_category", ...fields].includes(
      view.sort,
    )
  )
    view.sort = "title";
  const filters = el("div", "view-filters"),
    results = el("section", "checklist-items");
  const search = input("Search this list", view.query, "search");
  search.node.dataset.liveRefresh = "list-search";
  search.node.placeholder = "Search this list";
  filters.append(addField(el("div"), search).parentElement);
  const choose = (label, options, value, changed) => {
    const box = el("label"),
      node = select(label, options, value);
    box.append(node.label, node.node);
    node.node.onchange = () => {
      changed(node.node.value);
      draw();
    };
    filters.append(box);
    return node;
  };
  search.node.oninput = () => {
    view.query = search.node.value;
    draw();
  };
  choose(
    "Show",
    [
      ["all", "All items"],
      ["open", "Unchecked"],
      ["done", "Checked"],
    ],
    view.status,
    (value) => (view.status = value),
  );
  const sorts = [
    ["title", "Name A–Z"],
    ["added", "Recently added"],
    ["updated", "Recently changed"],
    ["item_category", categories.label],
    ...fields
      .filter((f) => !["notes", "images", "link_url", "store"].includes(f))
      .map((f) => [f, listFieldLabels[f]]),
  ];
  if (groups.length > 1)
    choose("Group by", groups, view.group, (value) => {
      view.group = value;
      view.groupChosen = true;
    });
  choose("Sort by", sorts, view.sort, (value) => (view.sort = value));
  choose(
    categories.label,
    itemCategoryFilters(all, view.itemCategory),
    view.itemCategory,
    (v) => (view.itemCategory = v),
  );
  const reset = button("Clear filters", () => {
    view.query = "";
    view.store = "";
    view.status = "all";
    view.itemCategory = "all";
    render();
  });
  filters.append(reset);
  const clear = button("Delete checked", () => changeChecked(false), "danger");
  const reuse = button("Reuse checked", () => changeChecked(true));
  clear.disabled = true;
  const project = FieldProjects.graph().project(list),
    finished =
      !!list.data.items_are_tasks && project?.data.status === "archived";
  // Header: type, what is left and the list's own actions.
  const head = listSummary(list, all, info),
    headActions = el("div", "toolbar-end");
  if (mayWrite())
    headActions.append(
      button("List settings", () => editCollection(list)),
      ...(list.data.items_are_tasks && all.length
        ? [
            button("Unbundle tasks", () =>
              unbundleWorkList(list).catch((e) => {
                if (e?.name !== "DialogCanceled") notice(e.message);
              }),
            ),
          ]
        : []),
    );
  headActions.append(
    button("List history", () => {
      state.historyTarget = list.id;
      state.historyTitle = list.data.title;
      state.page = "history";
      state.selected = null;
      render();
    }),
  );
  head.append(headActions);
  root.append(head);
  if (finished)
    root.append(
      el(
        "p",
        "notice-line",
        "Project finished. Reopen it before adding or reopening work.",
      ),
    );
  if (mayWrite()) root.append(quickAddForm(list, info, view, finished));
  if (fields.includes("store")) {
    root.append(
      storeFilter(all, view.store, (value) => {
        view.store = value;
        render();
      }),
    );
  } else if (type === "groceries" && mayWrite()) {
    // Lists made before stores existed keep their own field choice.
    const offer = el("p", "store-offer");
    offer.append(
      "Shop at more than one place? ",
      button("Use stores on this list", () =>
        mutate(
          "list.update",
          list.id,
          { fields: [...fields, "store"] },
          list.revision,
        ),
      ),
    );
    root.append(offer);
  }
  if (all.length) root.append(filters);
  // Bulk actions on checked items stay visible in every view: they also act
  // on checked rows that the current filter hides.
  const itemsHead = el("div", "checklist-head"),
    countLine = el("p", "checklist-count"),
    bulk = el("div", "toolbar-end");
  if (mayWrite())
    bulk.append(...(list.data.perpetual !== false ? [reuse] : []), clear);
  itemsHead.append(countLine, bulk);
  if (list.data.template === "groceries")
    mealGroceryPanel(root, list);
  if (
    list.data.notify_additions === false ||
    (list.data.template !== "groceries" && list.data.item_reminders === false)
  )
    root.append(
      el(
        "p",
        "muted",
        [
          list.data.notify_additions === false
            ? "Item-addition alerts muted"
            : "",
          list.data.template !== "groceries" &&
          list.data.item_reminders === false
            ? "Scheduled item reminders muted"
            : "",
        ]
          .filter(Boolean)
          .join(" · "),
      ),
    );
  if (all.length) root.append(itemsHead);
  root.append(results);
  let visible = [],
    matched = [];
  const matching = (item) => {
    const d = item.data;
    return (
      itemCategoryMatches(d.item_category, view.itemCategory) &&
      (!view.store ||
        (view.store === "__none"
          ? !FieldStores.of(d).length
          : FieldStores.of(d).includes(view.store))) &&
      (!view.query ||
        [
          d.title,
          d.notes,
          ...FieldStores.of(d),
          d.quantity,
          d.link_url,
          d.price,
          d.item_category,
        ]
          .filter(Boolean)
          .join(" ")
          .toLocaleLowerCase()
          .includes(view.query.toLocaleLowerCase()))
    );
  };
  const compare = (a, b) => {
    const d = a.data,
      e = b.data;
    let order = 0;
    if (view.sort === "added" || view.sort === "updated")
      order =
        (e[view.sort === "added" ? "created_at" : "last_activity_at"] ||
          e.updated_at ||
          0) -
        (d[view.sort === "added" ? "created_at" : "last_activity_at"] ||
          d.updated_at ||
          0);
    else if (view.sort === "price")
      order =
        (d.currency || "USD").localeCompare(e.currency || "USD") ||
        Number(d.price || Infinity) - Number(e.price || Infinity);
    else if (["priority", "estimate_minutes"].includes(view.sort))
      order = Number(d[view.sort] || 0) - Number(e[view.sort] || 0);
    else
      order = String(d[view.sort] || "~").localeCompare(
        String(e[view.sort] || "~"),
        undefined,
        { numeric: true, sensitivity: "base" },
      );
    return order || d.title.localeCompare(e.title) || a.id.localeCompare(b.id);
  };
  function draw() {
    return preserveViewport(drawItems);
  }
  function drawItems() {
    reset.disabled =
      !view.query &&
      !view.store &&
      view.status === "all" &&
      view.itemCategory === "all";
    results.replaceChildren();
    matched = all.filter(matching);
    // An item sold at several stores is listed under each of them.
    const groupsOf = (item) =>
      view.group === "store" && !view.store && FieldStores.of(item.data).length
        ? FieldStores.of(item.data)
        : [groupOf(item)];
    const groupOf = (item) => {
      const d = item.data;
      if (view.group === "store") return view.store ? "" : "No store";
      if (view.group === "item_category")
        return d.item_category || "Uncategorized";
      if (view.group === "assignee")
        return d.assignee ? userName(d.assignee) : "Unassigned";
      if (view.group === "due") return dueGroup(d.due);
      return "";
    };
    const dueOrder = ["Overdue", "Today", "Next 7 days", "Later", "No due date"];
    // Items without the grouped value always come last.
    const groupOrder = (a, b) => {
      const last = (name) =>
          Number(["No store", "Uncategorized", "No due date"].includes(name)),
        rank = (name) =>
          view.group === "item_category"
            ? categories.choices.indexOf(name) + 1 || 50
            : view.group === "due"
              ? dueOrder.indexOf(name)
              : name === "Unassigned"
                ? 0
                : 1;
      return last(a) - last(b) || rank(a) - rank(b) || a.localeCompare(b);
    };
    visible = matched
      .filter(
        (item) =>
          view.status === "all" ||
          (item.data.status === "done") === (view.status === "done"),
      )
      .sort(compare);
    const checked = matched.filter((t) => t.data.status === "done");
    clear.textContent = `Delete checked (${checked.length})`;
    clear.disabled = !checked.length;
    reuse.textContent = `Reuse checked (${checked.length})`;
    reuse.disabled = finished || !checked.length;
    clear.title =
      "Delete checked items matching this search, store and item category, including hidden checked rows.";
    countLine.textContent =
      visible.length === all.length
        ? all.length + (all.length === 1 ? " item" : " items")
        : "Showing " + visible.length + " of " + all.length + " items";
    for (const done of [false, true]) {
      const rows = visible.filter((t) => (t.data.status === "done") === done);
      if (!rows.length) continue;
      const section = done
        ? el("details", "checked-items")
        : el("div", "open-items");
      if (done) {
        section.append(el("summary", "", rows.length + " " + info.done.toLowerCase()));
        section.open = view.status === "done";
      }
      const placed = done
        ? rows.map((item) => ({ item, group: "" }))
        : rows
            .flatMap((item) => groupsOf(item).map((group) => ({ item, group })))
            .sort(
              (a, b) =>
                groupOrder(a.group, b.group) || compare(a.item, b.item),
            );
      let lastGroup = null;
      for (const { item, group } of placed) {
        const d = item.data,
          shops = FieldStores.of(d);
        if (group && lastGroup !== group) {
          const heading = el("div", "store-heading");
          heading.append(
            el("h3", "", group),
            el(
              "span",
              "count",
              String(placed.filter((r) => r.group === group).length),
            ),
          );
          section.append(heading);
          lastGroup = group;
        }
        const row = el("article", "checklist-item"),
          check = el("input");
        check.type = "checkbox";
        check.checked = done;
        check.setAttribute(
          "aria-label",
          (done ? "Uncheck " : "Check ") + d.title,
        );
        check.disabled =
          !mayWrite() ||
          (finished && done) ||
          (!!d.claimant && d.claimant !== state.actor.user_id);
        check.onchange = () =>
          mutate(
            done ? "task.reopen" : "task.complete",
            item.id,
            {},
            item.revision,
          ).catch((e) => notice(e.message));
        const detail = button(
          "",
          () => editListItem(list, item),
          "checklist-open",
        );
        detail.setAttribute("aria-label", "Open item: " + d.title);
        const name = el("span", "checklist-name");
        name.append(el("strong", "", d.title));
        if (fields.includes("quantity") && d.quantity)
          name.append(listFact("Qty", d.quantity, "quantity"));
        detail.append(typeBadges(item, { itemCategory: false }), name);
        // Every detail says what it is; nothing relies on order or color.
        const facts = el("span", "list-facts"),
          shown = done ? "" : view.group,
          // Under a store's own heading or filter, name only the other ones.
          here = view.store || (shown === "store" ? group : ""),
          others = shops.filter((shop) => shop !== here);
        if (fields.includes("store") && others.length)
          facts.append(
            listFact(
              others.length < shops.length
                ? "Also at"
                : others.length > 1
                  ? "Stores"
                  : "Store",
              others,
              "store",
            ),
          );
        if (d.item_category && shown !== "item_category")
          facts.append(listFact("Category", d.item_category, "category"));
        if (fields.includes("price") && d.price)
          facts.append(
            listFact("Price", formatPrice(d.price, d.currency), "price"),
          );
        if (fields.includes("link_url") && safeShoppingLink(d.link_url))
          facts.append(
            listFact(
              "Website",
              new URL(d.link_url).hostname.replace(/^www\./, ""),
            ),
          );
        if (fields.includes("assignee") && d.assignee && shown !== "assignee")
          facts.append(listFact("Assigned to", userName(d.assignee)));
        if (fields.includes("priority") && d.priority && d.priority !== 3)
          facts.append(
            listFact(
              "Priority",
              ["Urgent", "High", "Normal", "Low"][d.priority - 1],
            ),
          );
        if (fields.includes("planned_for") && d.planned_for)
          facts.append(listFact("Planned", shortDate(d.planned_for)));
        if (fields.includes("estimate_minutes") && d.estimate_minutes)
          facts.append(listFact("Effort", d.estimate_minutes + " min"));
        if (fields.includes("due") && d.due) {
          const overdue = !done && d.due < FieldPlanning.localDay();
          facts.append(
            listFact(
              overdue ? "Overdue" : "Due",
              shortDate(d.due),
              "due" + (overdue ? " overdue" : ""),
            ),
          );
        }
        if (facts.childNodes.length) detail.append(facts);
        if (fields.includes("notes") && d.notes)
          detail.append(el("span", "muted", d.notes));
        detail.append(compactHistoryNode(item));
        const actions = el("div", "checklist-actions");
        if (fields.includes("link_url") && safeShoppingLink(d.link_url)) {
          const open = el("a", "button-link", "Open link");
          open.href = safeShoppingLink(d.link_url);
          open.target = "_blank";
          open.rel = "noopener noreferrer";
          open.setAttribute("aria-label", "Open link for " + d.title);
          actions.append(open);
        }
        if (mayWrite()) {
          const remove = button(
            "Delete",
            () => deleteListItem(list, item),
            "danger",
          );
          remove.setAttribute("aria-label", "Delete item: " + d.title);
          actions.append(remove);
        }
        row.append(check, detail);
        if (fields.includes("images")) {
          const image = records("image").find(
            (i) => i.data.task_id === item.id,
          );
          if (image) {
            const picture = el("img", "list-thumbnail");
            picture.alt = "Attached preview for " + d.title;
            picture.loading = "lazy";
            picture.src = "/api/images/" + encodeURIComponent(image.id);
            actions.append(picture);
          }
        }
        if (actions.childNodes.length) row.append(actions);
        section.append(row);
      }
      results.append(section);
    }
    if (!visible.length)
      results.append(
        el(
          "p",
          "empty",
          !all.length
            ? "Your list is ready. Add an item to get started."
            : !matched.length
              ? "No items match this search or store. Use Clear filters to return to the list."
              : view.status === "open"
                ? "Everything in this view is checked. Show checked items or use Delete checked to clean up."
                : "No checked items in this view. Choose Unchecked to continue.",
        ),
      );
  }
  async function changeChecked(reusing) {
    const checked = matched.filter((t) => t.data.status === "done");
    if (!checked.length) return;
    const basis = {
      epoch: state.snapshot.epoch,
      generation: state.snapshot.generation,
    };
    const preview =
      checked
        .slice(0, 5)
        .map((item) => item.data.title)
        .join(", ") +
      (checked.length > 5 ? ` and ${checked.length - 5} more` : "");
    await confirmDialog(
      (reusing ? "Reuse " : "Delete ") +
        checked.length +
        ` checked item${checked.length === 1 ? "" : "s"}?`,
      (reusing
        ? "Uncheck the completed items matching this view to use the list again. Their notes, quantities, stores, images and history are kept. Changed items stay for review."
        : "Delete the checked items matching this search, store and item category, including hidden checked rows. Unchecked or changed items stay in place. Saved versions remain available in History while retained.") +
        " Items: " +
        preview,
      reusing ? "Uncheck and reuse" : "Delete checked",
    );
    let cleared = 0;
    const failures = [];
    state.loading = true;
    try {
      for (const item of checked) {
        try {
          await sendCommand({
            operation_id: uuid(),
            ...basis,
            action: reusing ? "task.reopen" : "task.delete",
            target: item.id,
            expected_revision: item.revision,
            data: {},
          });
          cleared++;
        } catch (e) {
          failures.push(e.message);
          if (!state.actor) break;
        }
      }
      if (state.actor) {
        await refresh();
        render();
      }
      notice(
        cleared +
          (reusing ? " unchecked for reuse" : " deleted") +
          (failures.length
            ? " · " +
              failures.length +
              ` item${failures.length === 1 ? " needs" : "s need"} review. Refresh before trying again.`
            : ""),
      );
    } finally {
      state.loading = false;
    }
  }
  draw();
}
async function deleteListItem(list, item) {
  const basis = {
    epoch: state.snapshot.epoch,
    generation: state.snapshot.generation,
  };
  await confirmDialog(
    "Delete " + item.data.title + "?",
    "Removes this item, its comments and attached images from active content. Other items stay as they are. Saved versions can be restored from History while retained.",
    "Delete item",
  );
  await mutate("task.delete", item.id, {}, item.revision, basis);
  notice(
    item.data.title +
      " deleted. Retained versions are available in List history.",
  );
}
async function editListItem(list, record, initialStore = "") {
  const d = record?.data || {
      store: initialStore,
      category: list.data.category || "general",
    },
    schema = fieldsOf(list),
    context = itemContext(d, list),
    fields = [
      { key: "title", label: "Item name", value: d.title, max: 240 },
      ...(!context.scoped
        ? [{ ...categoryField({ data: d }), value: d.category || "general" }]
        : []),
    ];
  if (record)
    fields.push({
      key: "project_id",
      label: "Project or list",
      required: false,
      value: d.project_id || "",
      options: [
        ["", "No project or list (Inbox)"],
        ...containers().map((c) => [c.id, FieldProjects.graph().path(c.id)]),
      ],
    });
  for (const key of schema) {
    if (key === "images") continue;
    if (key === "store") {
      fields.push({
        key,
        label: "Store",
        options: [["", "No store"]],
        value: "",
        required: false,
      });
      continue;
    }
    if (key === "assignee") {
      fields.push({
        key,
        label: "Assigned to",
        options: assignmentOptions(),
        value: d.assignee || "",
        required: false,
      });
      continue;
    }
    if (key === "priority") {
      fields.push({
        key,
        label: "Priority",
        options: [
          ["1", "Urgent"],
          ["2", "High"],
          ["3", "Normal"],
          ["4", "Low"],
        ],
        value: String(d.priority || 3),
      });
      continue;
    }
    fields.push({
      key,
      label: listFieldLabels[key],
      value: d[key] ?? "",
      type:
        key === "notes"
          ? "textarea"
          : ["due", "planned_for"].includes(key)
            ? "date"
            : key === "price"
              ? "text"
              : key === "estimate_minutes"
                ? "number"
                : "text",
      required: false,
      max: key === "notes" ? 16384 : key === "link_url" ? 2048 : 80,
    });
    if (key === "price")
      fields.push({
        key: "currency",
        label: "Currency",
        value: d.currency || "USD",
        max: 3,
      });
  }
  let reminders = FieldReminders.rulesFor(record) || {
      alerts: d.due
        ? [{ id: record.id, minutes_before: 0, ...FieldReminders.profile }]
        : [],
      repeat: null,
    },
    reminderDirty = false;
  let reminderOptions = FieldReminders.optionsFor(record, "task");
  let classification, shop;
  await formDialog(
    record ? (mayWrite() ? "Edit item" : "View item") : "New item",
    list.data.title,
    fields,
    async (v) => {
      const data = {
        ...v,
        item_category: classification.value,
        ...(shop ? shop.value() : {}),
      };
      for (const key of ["priority", "estimate_minutes"])
        if (key in data) data[key] = Number(data[key] || 0);
      if (data.currency) data.currency = data.currency.toUpperCase();
      if (reminderDirty) {
        FieldReminders.validate(reminders);
        data.reminders = reminders;
      }
      FieldReminders.validateOptions(reminderOptions);
      data.reminder_options = reminderOptions;
      await mutate(
        record ? "task.update" : "task.create",
        record?.id || uuid(),
        { ...data, ...(!record ? { project_id: list.id } : {}) },
        record?.revision ?? null,
      );
    },
    record ? "Save item" : "Add item",
    (nodes) => {
      const body = $("#dialog-body");
      classification = itemCategoryEditor(
        body,
        () => context,
        d.item_category || "",
        () => {},
        mayWrite(),
      );
      nodes.title.after(classification.root);
      if (nodes.store) {
        shop = storePicker(nodes.store, FieldStores.of(d), mayWrite());
        delete nodes.store;
      }
      if (record && mayWrite())
        body.append(
          button(
            "Delete item…",
            () => {
              state.dismissDialog?.();
              return deleteListItem(list, record);
            },
            "danger",
          ),
        );
      if (mayWrite() && list.data.template !== "groceries") {
        const reminderControls = FieldReminders.controls(
          body,
          reminders,
          () =>
            (nodes.due?.value ?? d.due) ||
            (nodes.planned_for?.value ?? d.planned_for) ||
            FieldPlanning.localDay(),
          (v) => {
            reminders = v;
            reminderDirty = true;
          },
          {
            value: reminderOptions,
            kind: "task",
            changed: (v) => {
              reminderOptions = v;
            },
          },
          () =>
            !!(
              (nodes.due?.value ?? d.due) ||
              (nodes.planned_for?.value ?? d.planned_for)
            ),
        );
        for (const date of [nodes.due, nodes.planned_for])
          date?.addEventListener("input", reminderControls.refresh);
      }
      if (safeShoppingLink(d.link_url))
        body.append(
          button("Open link in browser", () =>
            window.open(
              safeShoppingLink(d.link_url),
              "_blank",
              "noopener,noreferrer",
            ),
          ),
        );
      if (schema.includes("images")) {
        if (!record)
          body.append(
            el(
              "p",
              "muted",
              "Create this item to attach an image. Previews use only your attached images.",
            ),
          );
        else {
          for (const image of records("image").filter(
            (i) => i.data.task_id === record.id,
          )) {
            const img = el("img", "item-attachment");
            img.alt = image.data.name;
            img.src = "/api/images/" + encodeURIComponent(image.id);
            body.append(img);
          }
          if (mayWrite()) {
            const file = addField(
              body,
              input("Attach image (PNG, JPEG, WebP · up to 4 MiB)", "", "file"),
            );
            file.accept = "image/png,image/jpeg,image/webp";
            file.onchange = async () => {
              const selected = file.files[0];
              if (!selected) return;
              if (selected.size > 4 * 1024 * 1024) {
                notice("Choose an image up to 4 MiB.");
                return;
              }
              try {
                const bytes = await new Promise((resolve, reject) => {
                  const reader = new FileReader();
                  reader.onload = () => resolve(reader.result.split(",")[1]);
                  reader.onerror = reject;
                  reader.readAsDataURL(selected);
                });
                await mutate(
                  "image.create",
                  uuid(),
                  {
                    task_id: record.id,
                    parent_incarnation: record.data.recovery_incarnation || 0,
                    name: selected.name,
                    bytes,
                  },
                  null,
                );
                notice(
                  "Image attached. Location metadata removed. Reopen the item to view it.",
                );
              } catch (e) {
                notice(e.message);
              }
            };
          }
        }
      }
      if (record) {
        body.append(historyNode(record));
        const comments = records("comment").filter(
          (c) => c.data.task_id === record.id,
        );
        for (const c of comments)
          body.append(
            el("p", "item-comment", c.data.author + " · " + c.data.body),
          );
        if (mayWrite()) {
          const text = addField(body, input("Add a comment", "", "textarea"));
          body.append(
            button("Post comment", async () => {
              if (!text.value.trim()) return;
              await mutate(
                "comment.create",
                uuid(),
                {
                  task_id: record.id,
                  parent_incarnation: record.data.recovery_incarnation || 0,
                  body: text.value,
                },
                null,
              );
              text.value = "";
              notice("Comment posted.");
            }),
          );
        }
      }
    },
    !mayWrite(),
  );
}
