// Responsibility is independent of the exclusive active-work claim.
function assignmentOptions(current = "") {
  const options = [
    ["", "Everyone · unassigned"],
    ...(state.people || [])
      .filter((p) => p.can_assign)
      .map((p) => [p.id, p.name]),
  ];
  if (current && !options.some(([id]) => id === current))
    options.push([current, userName(current) + " · unavailable"]);
  return options;
}
function renderAssignments(main) {
  const tools = el("div", "toolbar"),
    search = el("input");
  search.type = "search";
  search.placeholder = "Find assigned work";
  search.setAttribute("aria-label", "Find assigned work");
  search.value = state.query;
  tools.append(search);
  if (mayWrite())
    tools.append(button("New task", newStandaloneTask, "primary"));
  main.append(
    tools,
    el(
      "p",
      "muted",
      "Assigned means responsible; working means someone has claimed it." +
        (mayWrite()
          ? " Drag a task to another person to hand it over, or focus it and press Alt+← or Alt+→."
          : ""),
    ),
  );
  const groups = el("div", "assignment-groups");
  main.append(groups);
  search.oninput = () => {
    state.query = search.value;
    draw();
  };
  function draw() {
    groups.replaceChildren();
    const tasks = visibleTasks()
      .filter((t) => t.data.status !== "done")
      .sort(
        (a, b) =>
          (a.data.priority || 3) - (b.data.priority || 3) ||
          a.id.localeCompare(b.id),
      );
    const ids = [
      "",
      ...new Set([
        ...(state.people || []).filter((p) => p.can_assign).map((p) => p.id),
        ...tasks.map((t) => t.data.assignee).filter(Boolean),
      ]),
    ];
    for (const id of ids) {
      const rows = tasks.filter((t) => (t.data.assignee || "") === id),
        section = el("section", "assignment-group");
      section.dataset.assignee = id;
      const heading = el("div", "assignment-heading");
      heading.append(
        el("h2", "", id ? userName(id) : "Unassigned"),
        el("span", "count", String(rows.length)),
      );
      section.append(heading);
      if (!rows.length)
        section.append(
          el(
            "p",
            "assignment-empty",
            mayWrite() ? "No open tasks. Drop one here." : "No open tasks.",
          ),
        );
      for (const task of rows) {
        const card = taskCard(task);
        if (mayWrite()) assignmentDrag(card, task, ids);
        section.append(card);
      }
      groups.append(section);
    }
  }
  draw();
  if (state.selected) renderDetail();
}

// Hand a task to someone by dragging its card onto their column. Pointer
// events rather than HTML drag and drop, which Firefox does not start from
// buttons. Touch keeps normal scrolling; the task's detail panel and Alt+arrow
// keys reassign without a pointer. The server still decides: a claimed task,
// an unavailable person or a stale revision is refused and explained.
async function reassignTask(id, assignee) {
  const task = byId(id);
  if (!task || (task.data.assignee || "") === assignee) return;
  if (task.data.status === "in_progress") {
    notice(
      "Release " + task.data.title + " before handing it to another person.",
    );
    return;
  }
  try {
    await mutate(
      "task.update",
      id,
      { assignee: assignee || null },
      task.revision,
    );
    notice(
      assignee
        ? task.data.title + " is now assigned to " + userName(assignee)
        : task.data.title + " is now unassigned",
    );
  } catch (e) {
    notice(e.message);
  }
  document.querySelector('[data-task-id="' + id + '"]')?.focus();
}
function assignmentDrag(card, task, columns) {
  const locked = task.data.status === "in_progress";
  card.classList.add(locked ? "drag-locked" : "draggable-task");
  card.setAttribute("aria-keyshortcuts", "Alt+ArrowLeft Alt+ArrowRight");
  if (locked)
    card.title =
      "Being worked on. Release it before handing it to someone else.";
  card.addEventListener("keydown", (event) => {
    if (!event.altKey || !["ArrowLeft", "ArrowRight"].includes(event.key))
      return;
    event.preventDefault();
    const at = columns.indexOf(task.data.assignee || ""),
      next = columns[at + (event.key === "ArrowLeft" ? -1 : 1)];
    if (next !== undefined) reassignTask(task.id, next);
  });
  // A drag must not also open the task when the button is released.
  card.addEventListener(
    "click",
    (event) => {
      if (Date.now() - Number(card.dataset.dragEnded || 0) < 400) {
        event.stopImmediatePropagation();
        event.preventDefault();
      }
    },
    { capture: true },
  );
  card.addEventListener("pointerdown", (down) => {
    if (down.button !== 0 || down.pointerType === "touch" || locked) return;
    const box = card.getBoundingClientRect(),
      dx = down.clientX - box.left,
      dy = down.clientY - box.top;
    let ghost = null,
      over = null;
    const zoneAt = (x, y) =>
      document.elementFromPoint(x, y)?.closest(".assignment-group") || null;
    const move = (event) => {
      if (!ghost) {
        if (
          Math.hypot(
            event.clientX - down.clientX,
            event.clientY - down.clientY,
          ) < 6
        )
          return;
        ghost = card.cloneNode(true);
        ghost.classList.add("drag-ghost");
        ghost.removeAttribute("data-task-id");
        ghost.setAttribute("aria-hidden", "true");
        ghost.style.width = box.width + "px";
        document.body.append(ghost);
        card.classList.add("dragging");
        document.body.classList.add("dragging-task");
      }
      ghost.style.transform =
        "translate(" +
        (event.clientX - dx) +
        "px," +
        (event.clientY - dy) +
        "px)";
      const zone = zoneAt(event.clientX, event.clientY);
      if (zone !== over) {
        over?.classList.remove("drop-target");
        over = zone;
        if (zone && zone.dataset.assignee !== (task.data.assignee || ""))
          zone.classList.add("drop-target");
      }
    };
    const finish = (event, cancelled) => {
      window.removeEventListener("pointermove", move);
      window.removeEventListener("pointerup", up);
      window.removeEventListener("pointercancel", cancel);
      window.removeEventListener("keydown", escape);
      if (!ghost) return;
      card.dataset.dragEnded = String(Date.now());
      ghost.remove();
      card.classList.remove("dragging");
      document.body.classList.remove("dragging-task");
      over?.classList.remove("drop-target");
      const target = cancelled ? null : over;
      if (target) reassignTask(task.id, target.dataset.assignee || "");
    };
    const up = (event) => finish(event, false),
      cancel = (event) => finish(event, true),
      escape = (event) => {
        if (event.key === "Escape") finish(event, true);
      };
    window.addEventListener("pointermove", move);
    window.addEventListener("pointerup", up);
    window.addEventListener("pointercancel", cancel);
    window.addEventListener("keydown", escape);
  });
}
