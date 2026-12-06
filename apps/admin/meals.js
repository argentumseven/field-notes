"use strict";
// Passive meal → grocery suggestions. Everything here is derived on this device
// from records already in the snapshot; nothing is written until a person taps
// Add. Matching is deliberately forgiving and always shows which grocery item it
// matched, so a wrong guess is visible instead of silently hiding a need.
const FieldMeals = (() => {
  const UNITS = new Set(
    (
      "cup cups c tbsp tbs tbsps tablespoon tablespoons tsp tsps teaspoon teaspoons " +
      "g gram grams kg kilogram kilograms mg ml millilitre millilitres milliliter milliliters " +
      "l litre litres liter liters dl cl oz ounce ounces lb lbs pound pounds " +
      "tin tins can cans clove cloves bunch bunches pinch pinches handful handfuls " +
      "pack packs packet packets jar jars slice slices piece pieces stick sticks " +
      "sprig sprigs head heads bag bags bottle bottles box boxes dash dashes " +
      "fillet fillets sheet sheets knob knobs"
    ).split(" "),
  );
  const SIZES = new Set(["large", "medium", "small", "big", "heaped", "level"]);
  const NUMBER =
    /^(?:\d+(?:[.,]\d+)?(?:\/\d+)?|[¼½¾⅓⅔⅛⅜⅝⅞]|\d+[¼½¾⅓⅔⅛⅜⅝⅞]|\d+(?:[.,]\d+)?[-–]\d+(?:[.,]\d+)?|a|an|one|two|three|four|five|six|x\d+|\d+x)$/i;
  const JOINED =
    /^(\d+(?:[.,]\d+)?)(g|kg|mg|ml|l|dl|cl|oz|lb|lbs|tsp|tbsp|cups?)$/i;
  const DAY_SECONDS = 86400;

  function clean(line) {
    return String(line || "")
      .replace(/^\s*(?:[-*•·▪◦]+|\d+[.)]|\[[ xX]?\])\s*/, "")
      .replace(/\s+/g, " ")
      .trim();
  }
  // Recipe ingredient text is free-form. Headings such as "For the sauce:" are
  // skipped; everything else becomes one line.
  function lines(text) {
    return String(text || "")
      .split(/\r?\n/)
      .map(clean)
      .filter((l) => l && !(/:$/.test(l) && l.length <= 40));
  }
  function singular(word) {
    if (word.length <= 3) return word;
    if (/ies$/.test(word)) return word.slice(0, -3) + "y";
    if (/(?:oes|ches|shes|sses|xes|zes)$/.test(word))
      return word.slice(0, -2);
    if (/(?:ss|us|is)$/.test(word)) return word;
    if (/s$/.test(word)) return word.slice(0, -1);
    return word;
  }
  function keyOf(name) {
    const words = String(name || "")
      .toLowerCase()
      .replace(/\([^)]*\)/g, " ")
      .replace(/[^\p{L}\p{N}\s]/gu, " ")
      .split(/\s+/)
      .filter(Boolean);
    return words.map(singular).join(" ");
  }
  function parse(raw) {
    const text = clean(raw);
    const base = text
      .replace(/\([^)]*\)/g, " ")
      .split(",")[0]
      .replace(/\s+/g, " ")
      .trim();
    const tokens = base.split(" ").filter(Boolean),
      amount = [];
    let units = 0;
    // "a lime" → 1 Lime; "a pinch of salt" keeps "a pinch" as the amount.
    if (
      /^(?:a|an)$/i.test(tokens[0] || "") &&
      tokens.length > 1 &&
      !UNITS.has(tokens[1].toLowerCase())
    ) {
      tokens.shift();
      amount.push("1");
    }
    while (tokens.length > 1) {
      const t = tokens[0],
        bare = t.replace(/\.$/, "").toLowerCase();
      if (!units && NUMBER.test(bare)) amount.push(tokens.shift());
      else if (!units && JOINED.test(bare)) {
        amount.push(tokens.shift());
        units++;
      } else if (units < 2 && amount.length && UNITS.has(bare)) {
        amount.push(tokens.shift());
        units++;
      } else if (amount.length && bare === "of") tokens.shift();
      else if (SIZES.has(bare)) amount.push(tokens.shift());
      else break;
    }
    let name = tokens.join(" ").trim() || base || text;
    name = name.charAt(0).toUpperCase() + name.slice(1);
    return { line: text, name, quantity: amount.join(" "), key: keyOf(name) };
  }
  function words(key) {
    return new Set(key.split(" ").filter(Boolean));
  }
  // Equal keys, or every word of the shorter name appears in the longer one:
  // "onion" matches "Red onions"; "salt" does not match "Salted butter".
  function matches(a, b) {
    if (!a || !b) return false;
    if (a === b) return true;
    const x = words(a),
      y = words(b),
      [small, large] = x.size <= y.size ? [x, y] : [y, x];
    return small.size > 0 && [...small].every((w) => large.has(w));
  }

  function ingredientsFor(record, byId) {
    const d = record.data;
    if (Array.isArray(d.meal_ingredients) && d.meal_ingredients.length)
      return { source: "meal", lines: d.meal_ingredients.map(clean) };
    const recipe = d.recipe_id ? byId(d.recipe_id) : null;
    if (recipe && recipe.kind === "note" && !recipe.deleted)
      return { source: "recipe", lines: lines(recipe.data.ingredients) };
    return { source: "none", lines: [] };
  }

  function dayStart(day) {
    return new Date(day + "T00:00:00").getTime() / 1000;
  }
  function occurrenceDay(data) {
    return data.all_day
      ? data.start_date
      : FieldPlanning.localDay(new Date(data.starts_at * 1000));
  }
  // Meal occurrences that start between today and the end of the horizon.
  function upcoming(events, from, days = 7) {
    const until = FieldPlanning.shiftDay(from, days),
      start = dayStart(from),
      end = dayStart(until);
    return events
      .filter((e) => e.data.meal_kind)
      .flatMap((e) =>
        FieldRecurrence.instances(e, from, until).map((x) => ({
          record: e,
          data: x.data,
        })),
      )
      .filter(({ data }) =>
        data.all_day
          ? data.start_date < until && data.end_date > from
          : data.starts_at >= start && data.starts_at < end,
      )
      .map((x) => ({
        ...x,
        day: occurrenceDay(x.data),
        at: x.data.all_day ? dayStart(x.data.start_date) : x.data.starts_at,
      }))
      .sort((a, b) => a.at - b.at || a.data.title.localeCompare(b.data.title));
  }

  // "Have it" is a per-device hint that expires after a week. It never edits
  // shared data, so another household member still sees the real need.
  const HAVE_KEY = "field-notes-meal-have";
  function haveMap(now = Date.now() / 1000) {
    try {
      const raw = JSON.parse(localStorage.getItem(HAVE_KEY) || "{}");
      return Object.fromEntries(
        Object.entries(raw).filter(
          ([k, until]) => typeof k === "string" && until > now,
        ),
      );
    } catch {
      return {};
    }
  }
  function setHave(key, on, now = Date.now() / 1000) {
    const map = haveMap(now);
    if (on) map[key] = now + 7 * DAY_SECONDS;
    else delete map[key];
    try {
      localStorage.setItem(HAVE_KEY, JSON.stringify(map));
    } catch {}
  }

  function groceryLists(lists) {
    return lists
      .filter((l) => l.data.template === "groceries")
      .sort((a, b) => a.data.title.localeCompare(b.data.title));
  }

  // The list that Add writes to. Only Groceries-type lists qualify and a list
  // is never picked by its title. A remembered choice is used while that list
  // still exists; a single list is used without asking; with several and no
  // valid choice the person picks first. `lost` reports that the remembered
  // list was deleted or stopped being a Groceries list.
  const TARGET_KEY = "field-notes-meal-grocery-list";
  function rememberedTarget() {
    try {
      return localStorage.getItem(TARGET_KEY) || "";
    } catch {
      return "";
    }
  }
  function rememberTarget(id) {
    try {
      if (id) localStorage.setItem(TARGET_KEY, id);
      else localStorage.removeItem(TARGET_KEY);
    } catch {}
  }
  function target(lists, remembered = rememberedTarget()) {
    const groceries = groceryLists(lists),
      chosen = remembered
        ? groceries.find((l) => l.id === remembered) || null
        : null;
    return {
      lists: groceries,
      list: chosen || (groceries.length === 1 ? groceries[0] : null),
      chosen: !!chosen,
      lost: !!remembered && !chosen,
    };
  }

  // Grocery items across every Groceries-type list, keyed once per render.
  function inventory(lists, tasks) {
    const groceries = groceryLists(lists),
      ids = new Set(groceries.map((l) => l.id));
    return {
      lists: groceries,
      items: tasks
        .filter((t) => ids.has(t.data.project_id))
        .map((t) => ({ task: t, key: keyOf(t.data.title) })),
    };
  }
  // On list: an unchecked match. Bought: checked off in the last four days.
  // Have it: this device said so this week. Otherwise it is still needed; an
  // older checked match is offered for reopening instead of a duplicate.
  function classify(p, stock, have, now) {
    const hits = stock.items.filter((i) => matches(i.key, p.key)),
      open = hits.find((i) => i.task.data.status !== "done"),
      bought = hits.find(
        (i) =>
          i.task.data.status === "done" &&
          (i.task.data.completed_at || 0) >= now - 4 * DAY_SECONDS,
      ),
      checked = hits.find((i) => i.task.data.status === "done");
    return {
      ...p,
      status: open ? "listed" : bought ? "bought" : have[p.key] ? "have" : "needed",
      match: (open || bought)?.task || null,
      reopen: !open && !bought ? checked?.task || null : null,
    };
  }
  function statuses(lines, stock, now = Date.now() / 1000, have = haveMap(now)) {
    return lines
      .map(parse)
      .filter((p) => p.key)
      .map((p) => classify(p, stock, have, now));
  }

  // Shopping status for every ingredient of every upcoming meal, grouped by
  // ingredient so "Onion" for two meals is one suggestion with both reasons.
  function shopping({
    events,
    lists,
    tasks,
    byId,
    today,
    days = 7,
    now = Date.now() / 1000,
    have = haveMap(now),
  }) {
    const stock = inventory(lists, tasks),
      meals = [],
      grouped = new Map();
    for (const meal of upcoming(events, today, days)) {
      const source = ingredientsFor(meal.record, byId),
        entries = statuses(source.lines, stock, now, have);
      for (const entry of entries) {
        const group = grouped.get(entry.key) || {
          key: entry.key,
          name: entry.name,
          quantities: [],
          meals: [],
          status: entry.status,
          match: entry.match,
          reopen: entry.reopen,
        };
        if (entry.quantity && !group.quantities.includes(entry.quantity))
          group.quantities.push(entry.quantity);
        if (
          !group.meals.some(
            (m) => m.id === meal.record.id && m.day === meal.day,
          )
        )
          group.meals.push({
            id: meal.record.id,
            title: meal.data.title,
            day: meal.day,
            at: meal.at,
          });
        grouped.set(entry.key, group);
      }
      meals.push({ ...meal, source: source.source, ingredients: entries });
    }
    const all = [...grouped.values()].sort(
      (a, b) => a.meals[0].at - b.meals[0].at || a.name.localeCompare(b.name),
    );
    return {
      lists: stock.lists,
      meals,
      items: all,
      needed: all.filter((i) => i.status === "needed"),
      counts: Object.fromEntries(
        ["needed", "listed", "bought", "have"].map((s) => [
          s,
          all.filter((i) => i.status === s).length,
        ]),
      ),
    };
  }
  // A single meal's suggestions in the grouped shape that Add expects.
  function suggestions(entries, meal) {
    const grouped = new Map();
    for (const e of entries) {
      const g = grouped.get(e.key) || {
        key: e.key,
        name: e.name,
        quantities: [],
        meals: [meal],
        status: e.status,
        match: e.match,
        reopen: e.reopen,
      };
      if (e.quantity && !g.quantities.includes(e.quantity))
        g.quantities.push(e.quantity);
      grouped.set(e.key, g);
    }
    return [...grouped.values()];
  }

  // A first guess at the aisle for a grocery item, so a grocery list can be
  // grouped by aisle without filing every item by hand. Whole words only;
  // anything unknown stays uncategorized and every guess stays editable.
  const AISLES = [
    ["Frozen", "frozen ice cream popsicle"],
    ["Bakery", "bread bagel bun roll baguette croissant tortilla pita wrap muffin cake loaf naan"],
    ["Dairy & eggs", "milk cheese cheddar mozzarella parmesan feta yogurt yoghurt butter cream egg kefir"],
    ["Meat & seafood", "chicken beef pork lamb turkey mince sausage bacon ham steak fish salmon tuna cod shrimp prawn fillet"],
    ["Produce", "apple banana orange lemon lime grape berry strawberry blueberry raspberry avocado tomato potato onion garlic carrot celery lettuce spinach kale cabbage cucumber pepper broccoli cauliflower mushroom zucchini courgette herb parsley coriander cilantro basil mint ginger pear peach plum mango melon leek squash pumpkin corn bean sprout salad scallion shallot"],
    ["Drinks", "water juice soda coffee tea beer wine lemonade"],
    ["Snacks", "chip crisp cracker cookie biscuit popcorn chocolate candy pretzel nut almond peanut cashew"],
    ["Cleaning & household", "detergent soap bleach sponge foil towel tissue napkin trash bag dishwasher laundry cleaner"],
    ["Personal care", "shampoo conditioner toothpaste toothbrush deodorant razor lotion sunscreen floss"],
    ["Pet supplies", "dog cat litter kibble pet"],
    ["Pantry", "rice pasta spaghetti noodle flour sugar salt oil vinegar oat cereal lentil chickpea stock broth sauce spice honey jam peanut butter tin can canned soup cumin paprika cinnamon yeast quinoa"],
  ].map(([aisle, words]) => [aisle, new Set(words.split(" "))]);
  function aisleFor(name) {
    const words = keyOf(name).split(" ").filter(Boolean);
    if (!words.length) return "";
    // Frozen and bakery words win over the food they describe.
    for (const [aisle, set] of AISLES)
      if (words.some((w) => set.has(w))) return aisle;
    return "";
  }

  const STATUS = {
    needed: "To buy",
    listed: "On list",
    bought: "Bought",
    have: "Have it",
  };
  function shortDay(day, today) {
    if (day === today) return "today";
    if (day === FieldPlanning.shiftDay(today, 1)) return "tomorrow";
    return new Date(day + "T12:00").toLocaleDateString([], {
      weekday: "short",
    });
  }
  function reason(item, today) {
    const names = item.meals
      .slice(0, 2)
      .map((m) => m.title + " (" + shortDay(m.day, today) + ")");
    return (
      "For " +
      names.join(", ") +
      (item.meals.length > 2 ? " +" + (item.meals.length - 2) + " more" : "")
    );
  }
  // The grocery item created by Add: the plain name, its quantity, and a note
  // naming the meal so the person shopping knows why it is there.
  function itemData(item, list, today) {
    const fields = new Set(
      list.data.fields || ["quantity", "store", "notes"],
    );
    return {
      title: item.name.slice(0, 240),
      ...(fields.has("quantity") && item.quantities.length
        ? { quantity: item.quantities.join(" + ").slice(0, 80) }
        : {}),
      ...(fields.has("notes") ? { notes: reason(item, today) } : {}),
      project_id: list.id,
    };
  }

  return {
    clean,
    lines,
    parse,
    keyOf,
    matches,
    ingredientsFor,
    upcoming,
    haveMap,
    setHave,
    groceryLists,
    target,
    rememberTarget,
    rememberedTarget,
    inventory,
    statuses,
    shopping,
    suggestions,
    STATUS,
    reason,
    shortDay,
    itemData,
    aisleFor,
  };
})();
if (typeof module !== "undefined") module.exports = FieldMeals;
