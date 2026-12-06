// Typed collections and standalone reference notes share the command/revision
// boundary. Inbox is the absence of a container, never an artificial project.
function containers() {
  return [...records("list"), ...records("project")].sort((a, b) =>
    a.data.title.localeCompare(b.data.title),
  );
}
async function addExistingTask(project) {
  if (project.data.status === "archived")
    throw Error("Reopen the project before adding work.");
  const basis = {
    epoch: state.snapshot.epoch,
    generation: state.snapshot.generation,
  };
  // Capture revisions when opening the form so a concurrent edit cannot be
  // silently overwritten. Only membership is changed; task content is kept.
  const tasks = records("task")
    .filter((t) => t.data.project_id !== project.id)
    .sort((a, b) => a.data.title.localeCompare(b.data.title));
  if (!tasks.length) {
    notice("No tasks outside this project. Create a new task here first.");
    return;
  }
  await formDialog(
    "Add existing task",
    "Move a task into " +
      project.data.title +
      ". Its notes, dates, comments and images stay with it.",
    [
      {
        key: "task",
        label: "Task to move",
        options: tasks.map((t) => [
          t.id,
          t.data.title + " · " + projectName(t.data.project_id),
        ]),
        value: tasks[0].id,
      },
    ],
    async ({ task }) => {
      if (
        basis.epoch !== state.snapshot.epoch ||
        basis.generation !== state.snapshot.generation
      )
        throw new Error("The workspace changed. Reopen the project.");
      const chosen = tasks.find((t) => t.id === task);
      if (state.drafts.has(task))
        throw new Error("Save or discard this task's draft before moving it.");
      await mutate(
        "task.update",
        task,
        { project_id: project.id },
        chosen.revision,
      );
      render();
      notice("Task moved to " + project.data.title + ".");
    },
    "Move task",
  );
}
async function newStandaloneTask() {
  const initialParent = byId(
    state.projectGroup && state.projectGroup !== "__direct"
      ? state.projectGroup
      : state.project,
  );
  if (FieldProjects.graph().project(initialParent)?.data.status === "archived")
    throw Error("Reopen the project before adding work.");
  let classification;
  let reminders = { alerts: [], repeat: null },
    reminderDirty = false;
  await formDialog(
    "New task",
    "Capture everything you need in one step. Dates stay optional.",
    [
      { key: "title", label: "Task title", max: 240 },
      { ...categoryField(), value: initialParent?.data.category || "general" },
      {
        key: "notes",
        label: "Notes",
        type: "textarea",
        required: false,
        max: 16384,
      },
      {
        key: "project_id",
        label: "Project or list",
        options: [
          ["", "No project or list (Inbox)"],
          ...containers()
            .filter(
              (c) => c.kind === "project" || c.data.items_are_tasks === true,
            )
            .map((c) => [c.id, FieldProjects.graph().path(c.id)]),
        ],
        value: initialParent?.id || "",
        required: false,
      },
      {
        key: "assignee",
        label: "Assigned to",
        options: assignmentOptions(),
        value: "",
        required: false,
      },
      {
        key: "priority",
        label: "Priority",
        options: [
          ["1", "Urgent"],
          ["2", "High"],
          ["3", "Normal"],
          ["4", "Low"],
        ],
        value: "3",
      },
      {
        key: "due",
        label: "Due date · optional",
        type: "date",
        required: false,
      },
      {
        key: "planned_for",
        label: "Planned day · optional",
        type: "date",
        required: false,
      },
    ],
    async (v) => {
      const data = {
        ...v,
        priority: Number(v.priority),
        item_category: classification.value,
      };
      if (reminderDirty) {
        FieldReminders.validate(reminders);
        data.reminders = reminders;
      }
      const id = uuid();
      await mutate("task.create", id, data, null);
      state.selected = id;
      state.query = "";
      render();
    },
    "Create task",
    (nodes) => {
      let ownCategory = false;
      classification = itemCategoryEditor($("#dialog-body"), () => {
        const parent = byId(nodes.project_id.value),
          context = itemContext({ category: nodes.category.value }, parent);
        const scoped = parent?.kind === "list" && context.scoped;
        nodes.category.hidden = scoped;
        document.querySelector(
          'label[for="' + nodes.category.id + '"]',
        ).hidden = scoped;
        return context;
      });
      nodes.category.after(classification.root);
      nodes.category.onchange = () => {
        ownCategory = true;
        classification.refresh();
      };
      nodes.project_id.onchange = () => {
        if (!ownCategory)
          nodes.category.value =
            byId(nodes.project_id.value)?.data.category || "general";
        classification.refresh();
      };
      const reminderControls = FieldReminders.controls(
        $("#dialog-body"),
        reminders,
        () =>
          nodes.due.value ||
          nodes.planned_for.value ||
          FieldPlanning.localDay(),
        (v) => {
          reminders = v;
          reminderDirty = true;
        },
        null,
        () => !!(nodes.due.value || nodes.planned_for.value),
      );
      for (const date of [nodes.due, nodes.planned_for])
        date.addEventListener("input", reminderControls.refresh);
    },
  );
}

function noteFollowUpControls(parent, initial = {}, changed = () => {}) {
  const section = el("section", "repeat-editor"),
    choice = el("label", "dialog-choice"),
    enabled = el("input");
  enabled.type = "checkbox";
  enabled.checked = !!initial.on_radar;
  choice.append(enabled, document.createTextNode("Keep in Later & reminders"));
  section.append(choice);
  const when = initial.remind_at ? new Date(initial.remind_at * 1000) : null,
    date = input(
      "Remind on · optional",
      initial.followup?.date || (when ? FieldPlanning.localDay(when) : ""),
      "date",
    ),
    time = input(
      "At",
      initial.followup?.time ||
        (when ? FieldPlanning.localTime(when) : "09:00"),
      "time",
    );
  date.node.required = false;
  time.node.required = false;
  if (initial.followup) enabled.checked = initial.followup.onRadar;
  const fields = el("div", "view-filters");
  fields.append(
    addField(el("div"), date).parentElement,
    addField(el("div"), time).parentElement,
  );
  section.append(fields);
  const quick = el("div", "repeat-presets");
  for (const [days, label] of [
    [1, "Tomorrow"],
    [7, "In a week"],
    [null, "Someday · no date"],
  ])
    quick.append(
      button(label, () => {
        enabled.checked = true;
        date.node.value =
          days === null
            ? ""
            : FieldPlanning.shiftDay(FieldPlanning.localDay(), days);
        render();
        changed();
      }),
    );
  section.append(
    quick,
    el(
      "p",
      "muted",
      "An idea can stay undated. Use Reminders & sound for repeating nudges without a date. Clearing the date keeps any saved repeat interval. Everyone receives new reminders by default.",
    ),
  );
  const render = () => {
    fields.hidden = quick.hidden = !enabled.checked;
    time.node.disabled = !enabled.checked || !date.node.value;
  };
  enabled.onchange = () => {
    render();
    changed();
  };
  date.node.onchange = () => {
    render();
    changed();
  };
  time.node.onchange = changed;
  parent.append(section);
  render();
  return {
    raw: () => ({
      onRadar: enabled.checked,
      date: date.node.value,
      time: time.node.value,
    }),
    value: () => ({
      on_radar: enabled.checked,
      remind_at:
        enabled.checked && date.node.value
          ? FieldPlanning.scheduledInstant(
              date.node.value,
              time.node.value || "09:00",
              initial.remind_at,
            )
          : 0,
    }),
  };
}
async function newNote() {
  const later = state.page === "later",
    recipe = state.page === "recipes";
  let follow;
  await formDialog(
    recipe ? "New recipe" : later ? "New reminder note" : "New note",
    "Keep the idea and context together. Dates are optional.",
    [
      { key: "title", label: recipe ? "Recipe name" : "Note title", max: 240 },
      ...(recipe
        ? [
            {
              key: "ingredients",
              label: "Ingredients",
              type: "textarea",
              required: false,
              max: 16384,
            },
            {
              key: "instructions",
              label: "Cooking instructions",
              type: "textarea",
              required: false,
              max: 16384,
            },
          ]
        : []),
      {
        key: "body",
        label: recipe ? "Notes · optional" : "Content",
        type: "textarea",
        required: false,
        max: 16384,
      },
      { ...categoryField(), value: recipe ? "food" : "general" },
    ],
    async (v) => {
      await mutate(
        "note.create",
        uuid(),
        { ...v, ...(recipe ? { note_type: "recipe" } : {}), ...follow.value() },
        null,
      );
    },
    recipe ? "Create recipe" : later ? "Create reminder note" : "Create note",
    (nodes) => {
      const extra = el("div");
      follow = noteFollowUpControls(extra, { on_radar: later });
      editorDetails($("#dialog-body"), "More options", [
        ...editorFieldNodes(nodes.category),
        extra,
      ]);
    },
  );
  state.page = recipe ? "recipes" : later ? "later" : "notes";
  state.query = "";
  state.project = null;
  state.selected = null;
  render();
}
function renderNotes(root) {
  state.noteViews ||= {};
  const view = (state.noteViews[state.page] ||= {
    category: "",
    sort: "updated",
    when: "all",
  });
  const tools = el("div", "toolbar"),
    search = el("input");
  search.type = "search";
  search.placeholder =
    state.page === "recipes"
      ? "Search titles, ingredients and instructions"
      : "Search note titles and content";
  search.value = state.query;
  search.setAttribute("aria-label", "Find a note");
  search.oninput = () => {
    state.query = search.value;
    draw();
  };
  tools.append(search);
  if (mayWrite())
    tools.append(
      button(
        state.page === "recipes" ? "New recipe" : "New note",
        newNote,
        "primary",
      ),
    );
  root.append(tools);
  const filters = el("div", "view-filters");
  const choice = (label, options, value, change) => {
    const node = select(label, options, value),
      box = el("label");
    box.append(node.label, node.node);
    node.node.onchange = () => {
      change(node.node.value);
      draw();
    };
    filters.append(box);
  };
  choice(
    "Category",
    [["*", "All categories"], ...categoryFilterChoices()],
    view.category || "*",
    (value) => (view.category = value === "*" ? "" : value),
  );
  choice(
    "Sort by",
    [
      ["updated", "Recently changed"],
      ["title", "Name A–Z"],
      ["reminder", "Reminder time"],
      ["created", "Recently added"],
    ],
    view.sort,
    (value) => (view.sort = value),
  );
  if (state.page === "later")
    choice(
      "Show",
      [
        ["all", "All ideas & reminders"],
        ["undated", "Undated ideas"],
        ["upcoming", "Upcoming reminders"],
        ["overdue", "Needs follow-up"],
      ],
      view.when,
      (value) => (view.when = value),
    );
  root.append(filters);
  const list = el("div", "notes-list");
  root.append(list);
  function draw() {
    list.replaceChildren();
    const notes = records("note")
      .filter((n) =>
        state.page === "recipes"
          ? n.data.note_type === "recipe"
          : state.page === "notes"
            ? n.data.note_type !== "recipe"
            : n.data.on_radar,
      )
      .filter(
        (n) =>
          !view.category ||
          categoryKey(n.data.category) === categoryKey(view.category),
      )
      .filter(
        (n) =>
          state.page !== "later" ||
          view.when === "all" ||
          (view.when === "undated" && !n.data.remind_at) ||
          (view.when === "upcoming" && n.data.remind_at > Date.now() / 1000) ||
          (view.when === "overdue" &&
            n.data.remind_at > 0 &&
            n.data.remind_at <= Date.now() / 1000),
      )
      .filter((n) =>
        [n.data.title, n.data.body, n.data.ingredients, n.data.instructions]
          .filter(Boolean)
          .join(" ")
          .toLowerCase()
          .includes(state.query.toLowerCase()),
      )
      .sort((a, b) =>
        view.sort === "title"
          ? a.data.title.localeCompare(b.data.title)
          : view.sort === "reminder"
            ? (a.data.remind_at || Infinity) - (b.data.remind_at || Infinity)
            : view.sort === "created"
              ? (b.data.created_at || 0) - (a.data.created_at || 0)
              : Number(!!b.data.pinned) - Number(!!a.data.pinned) ||
                (b.data.last_activity_at || b.data.updated_at || 0) -
                  (a.data.last_activity_at || a.data.updated_at || 0),
      );
    if (!notes.length)
      list.append(
        el(
          "p",
          "empty",
          state.query
            ? "No notes match this search."
            : state.page === "recipes"
              ? "No recipes yet. Add one with its ingredients and steps, then plan it as a meal."
              : state.page === "later"
                ? "Nothing saved for later. Keep an idea without a date, or add a reminder for when it matters."
                : "Keep references, ideas and household information here. Notes stand on their own.",
        ),
      );
    for (const n of notes) {
      const row = button(
        "",
        () => {
          state.selected = n.id;
          renderDetail();
        },
        "note-row",
      );
      row.dataset.taskId = n.id;
      // The page already says Note or Recipe; keep only what tells cards apart.
      const badges = typeBadges(n, { kind: false });
      if (n.data.pinned)
        badges.prepend(el("span", "type-badge pinned-badge", "Pinned"));
      row.append(
        badges,
        el("strong", "", n.data.title),
        el(
          "span",
          "note-preview",
          // One flowing preview: line breaks become separators so blank
          // lines do not eat the clamped space.
          (n.data.ingredients || n.data.body || "")
            .trim()
            .split(/\s*\n+\s*/)
            .join(" · ")
            .slice(0, 180),
        ),
      );
      const interval = FieldReminders.rulesFor(n)?.interval;
      if (n.data.on_radar)
        row.append(
          el(
            "span",
            "badge",
            interval
              ? `Repeat every ${interval.amount} ${interval.unit}`
              : n.data.remind_at
                ? "Remind " + new Date(n.data.remind_at * 1000).toLocaleString()
                : "Someday · no reminder",
          ),
        );
      // Only the latest change on the card; the note keeps its full history.
      row.append(
        el(
          "p",
          "record-history",
          recordHistory(n).split("\n").filter(Boolean).at(-1) || "",
        ),
      );
      list.append(row);
    }
  }
  draw();
}
function renderNoteDetail(note) {
  const recipe = note.data.note_type === "recipe";
  const backdrop = el("div", "detail-backdrop");
  backdrop.onclick = closeDetail;
  const detail = el("aside", "detail");
  detail.dataset.scrollKey = "note-detail:" + note.id;
  detail.setAttribute("role", "dialog");
  detail.setAttribute("aria-label", recipe ? "Recipe details" : "Note details");
  detail.setAttribute("aria-modal", "true");
  detail.tabIndex = -1;
  const head = el("div", "detail-header");
  head.append(
    el(
      "span",
      "eyebrow",
      (recipe ? "Shared recipe · revision " : "Shared note · revision ") +
        note.revision,
    ),
    button("Close", closeDetail, "quiet"),
  );
  detail.append(head);
  const draft = state.drafts.get(note.id) || {
    ...note.data,
    kind: "note",
    baseRevision: note.revision,
  };
  const title = addField(
      detail,
      input(recipe ? "Recipe name" : "Note title", draft.title),
    ),
    body = addField(
      detail,
      input(recipe ? "Notes · optional" : "Content", draft.body, "textarea"),
    ),
    pinned = addField(
      detail,
      select(
        "Pin note",
        [
          ["false", "Unpinned"],
          ["true", "Pinned"],
        ],
        String(!!draft.pinned),
      ),
    );
  const category = addField(
    detail,
    select(
      "Category",
      categoryChoices(draft.category),
      draft.category || "general",
    ),
  );
  const ingredients = recipe
      ? addField(
          detail,
          input("Ingredients", draft.ingredients || "", "textarea"),
        )
      : null,
    instructions = recipe
      ? addField(
          detail,
          input("Cooking instructions", draft.instructions || "", "textarea"),
        )
      : null;
  if (recipe) {
    ingredients.maxLength = instructions.maxLength = 16384;
    ingredients.rows = 5;
    instructions.rows = 8;
    body.rows = 3;
  }
  const optional = el("div"),
    follow = noteFollowUpControls(optional, draft, () => dirty());
  editorDetails(detail, "More options", [
    ...editorFieldNodes(pinned),
    ...editorFieldNodes(category),
    optional,
  ]);
  title.maxLength = 240;
  body.maxLength = 16384;
  body.rows = recipe ? 3 : 16;
  const dirty = () =>
    state.drafts.set(note.id, {
      ...draft,
      title: title.value,
      ...(recipe
        ? {
            note_type: "recipe",
            ingredients: ingredients.value,
            instructions: instructions.value,
          }
        : {}),
      body: body.value,
      category: category.value,
      followup: follow.raw(),
      pinned: pinned.value === "true",
    });
  for (const n of [
    title,
    body,
    pinned,
    category,
    ingredients,
    instructions,
  ].filter(Boolean)) {
    n.disabled = !mayWrite();
    n.oninput = dirty;
  }
  if (draft.baseRevision !== note.revision) {
    const conflict = el("div", "conflict");
    conflict.append(
      el("strong", "", "This note changed elsewhere. Your draft is kept."),
      el("pre", "", note.data.title + "\n\n" + note.data.body),
      button("Use server version", () => {
        state.drafts.delete(note.id);
        renderDetail();
      }),
      button("Keep draft for a new save", () => {
        dirty();
        state.drafts.get(note.id).baseRevision = note.revision;
        renderDetail();
      }),
    );
    detail.append(conflict);
  }
  if (mayWrite()) {
    detail.append(
      button(
        recipe ? "Save recipe" : "Save note",
        async () => {
          dirty();
          const d = state.drafts.get(note.id);
          await mutate(
            "note.update",
            note.id,
            {
              title: d.title,
              body: d.body,
              ...(recipe
                ? {
                    note_type: "recipe",
                    ingredients: d.ingredients,
                    instructions: d.instructions,
                  }
                : {}),
              pinned: d.pinned,
              category: d.category,
              ...(note.data.category?.startsWith("custom:") &&
              d.category !== note.data.category
                ? { category_override: true }
                : {}),
              ...follow.value(),
            },
            d.baseRevision,
          );
          state.drafts.delete(note.id);
          renderDetail();
          notice("Note saved.");
        },
        "primary",
      ),
      button(
        "Delete note",
        async () => {
          await confirmDialog(
            "Delete this note?",
            "Existing backups are unchanged.",
            "Delete note",
          );
          await mutate("note.delete", note.id, {}, note.revision);
          state.drafts.delete(note.id);
          closeDetail();
        },
        "danger",
      ),
    );
  }
  document.body.append(backdrop, detail);
  detail.focus({ preventScroll: true });
}
