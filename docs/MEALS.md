# Meals and meal prep

[Android preparation fields](screenshots/android/121-cooking-plan.png) show the free-form item and phase editor (Compose host capture, 390 × 760).

**Meals** includes meals, snacks, birthday cakes, packed lunches, batch cooking,
and any other food occasion you name. Food and phase names are fillable fields;
there is no required food-type dropdown. **Meals** opens in **Week**, with independent Day and Month choices. Each day
shows a compact meal summary and preparation start time. Open a meal to see its
preparation workflow. **Calendar → Calendar options → Show meals** is optional,
off by default, and remembered per phone/browser. The calendar shows one meal
entry; individual cooking phases stay in the meal workflow. Visibility never
disables reminders.

Choose **Plan food** or **Plan prep** and enter a name, ready time and
optional repeat pattern. For a prep session, its start time is the target time
at which the planned work should be ready. A timed event is required for a
preparation workflow; an all-day meal must first be given a ready time.

Open **Edit preparation** and add any **Item name**, notes, and named **Phases**.
These are free-form fields, with no fixed food types or required templates.
The ready time can mean dinner served, a snack packed, or a cake decorated and
ready for the celebration. Durations and dependencies work the same way for all
of them.
For each phase enter:

- Duration in minutes, including long cooks and overnight work.
- Optional ready-before-ready time, for work that should finish earlier.
- Dependencies on any other phases, including phases on other items.
- Waiting time after all prerequisites finish, if needed.
- A start reminder, finish reminder and optional periodic check interval.
- Notes such as temperatures, quantities or instructions.

New phases follow the previous phase on that item by default. Edit **Depends
on…** to change this, allow parallel work or connect separate items. The plan
works backward from ready time through durations, waits and dependencies to
calculate **Get started**. Dependencies cannot contain a loop, and the full
preparation chain must fit within 28 days. There are up to 24 items, 12 phases
per item and 64 phases per meal.

For example, a 600-minute cook followed by a 15-minute wait, a 60-minute rest,
and a dependent 30-minute finishing phase begins 705 minutes before serving.
The entries and names can describe any preparation process. You decide which
phases need reminders and checks.

**Start now** records the actual start and bases checks and the finish timer on
that time. Actual starts/completions propagate through downstream dependencies;
the ready target stays fixed and lateness is shown explicitly. Starting before
prerequisites are marked complete requires a review. **Done** stops that phase's
remaining cues; **Reset** clears its timer/completion for this date after review.
A forgotten completion does not silently cancel later scheduled reminders: check
the displayed prerequisites before starting the next phase. The app cannot infer
that food is safe or finished from a timer.

Cooking reminders inherit the meal's recipients. Their shared sound settings are
under **Cooking reminder sound** / **Cooking reminders**. Start, check and finish
cues identify the phase and item. Only the latest recent missed periodic check is
caught up, so reconnecting does not replay an entire night of checks. Android
notification permission, precise-alarm access, background and DND settings still
apply. The web editor prepares schedules; local background alerts run on Android.

Repeating meals inherit the plan and serving clock in the series' time zone,
including daylight-saving changes. Durations and waits are elapsed minutes.
Each occurrence keeps separate progress, so completing this Sunday does not
complete next Sunday. **Clear completed history** removes completed progress for
meals served more than 24 hours ago after confirmation, keeping running timers
and current/future dates. Nothing is silently evicted at the progress limit.

A meal's **Recipe** choice links a recipe and copies its ingredients into the
meal's own **Ingredients** list, one per line. Its instructions go into the
notes when they are empty. Later recipe edits never rewrite a planned meal, and
the ingredients can be edited freely. Turning a meal into an ordinary event
clears the link and the ingredients. Ordinary
before/after event reminders remain available separately. **Clone** retains the
plan, details and reminder rules but clears cooking progress; each copy is an
independent one-off with its own selected date/time. The source series and skipped
dates remain unchanged.

## Week planner and groceries

On the web, the Meals week is a grid: one row per day, starting on the
selected day, with Breakfast, Lunch, Dinner and Snacks & prep columns. An empty
cell's **+ Add** (or **+ Prep**) plans that meal for that day in one step.
**Plan food** and **Plan prep** are equal-width buttons beside the
Day/Week/Month switcher. Above the grid, **Shopping · next 7 days** summarises
what the planned meals need. On narrow screens each day becomes a card with
its slots stacked.

Groceries are suggested, never added on their own. Each phone and browser
derives the suggestions from the synced meals and lists, and nothing changes
until you tap. A meal's ingredients each show one of four states:

| State | Meaning |
| --- | --- |
| To buy | No unchecked or recently bought match on any Groceries-type list |
| On list | An unchecked item with the same name is already on a Groceries-type list |
| Bought | A matching item was checked off in the last four days |
| Have it | You marked it on this phone or browser; the hint expires after a week |

### Choosing where missing items go (web)

Ingredients are added to a list whose **type** is Groceries; the list's name is
never used to find it. A general list called "Groceries" is not a target, and
renaming a grocery list changes nothing.

- **One grocery list:** it is used, and its name is shown on the button, such as
  **Add all 5 to Farmers market**.
- **Several grocery lists:** the **Add to** menu asks which one. Nothing is added
  until you choose. The choice is remembered in this browser only.
- **No grocery list:** **Create a grocery list** makes one and selects it. The
  **Add to** menu also offers **New grocery list…**.
- **The chosen list is deleted or changes type:** the panel says so and asks
  again. Items are never sent to a guessed list.

Ways to add what's missing:
- **Shopping · next 7 days** on Meals: **Add** per ingredient, **Add all N**, and
  **Open <list>**.
- **Meal detail:** **Add N missing** next to the same **Add to** menu.
- **On a Groceries-type list:** **For upcoming meals** lists the missing
  ingredients for the next seven days and adds them to that list.
- **Already bought earlier:** an older checked-off match is reopened rather
  than duplicated.

Android's Meals screen still adds to the first Groceries-type list in
alphabetical order and shows that list's name on the button. Choosing a list on
Android is not implemented yet.

**Have it** is a per-device hint stored only on that phone or browser. It never
edits the meal or the list and is not synced. Matching ignores case,
quantities and simple plurals, and the web and Android share the same parsing
and matching test cases.

The server validates the link and ingredients. The recipe link must be a record
ID, and a meal holds at most 80 single-line ingredients of at most 200 bytes
each. Both survive older writers, history, restart, restore and transfer.
Regular events cannot carry them (feature `meal-groceries-v1`). Android keeps
ingredient edits queued until the paired server advertises that feature.

## Updating safely

The preparation workflow requires the matching updated server and Android app.
Existing events, reminder profiles, pairing, queued changes and receipts remain
intact; there is no storage-schema reset. Older apps can read meal events and
make ordinary notes edits. An older editor cannot move a meal's hidden cooking
plan by changing its schedule; it must update first. New clients retain workflow
edits when an older server does not support them. Export/import, encrypted
backups, history and restores preserve the complete plan and progress.

Changing a ready time or moving an occurrence preserves recorded actual start
and completion times. Unstarted deadlines recalculate, and reminders already
heard at the same phase/time are not replayed. A repeat change that would detach
running work requires you to finish/reset it or clone an independent plan first.
Work explicitly started ahead of the usual reminder horizon still keeps its
live checks and finish timer, including preparation for a future occasion.
