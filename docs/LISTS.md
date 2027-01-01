# Lists, fields and shared activity

Open **Library → Lists → New list**. One form chooses the name, description,
type, rolling behavior and fields. Creation is inside the library, not scattered
through the navigation. Projects and shared notes also use a single full form.
The sidebar/drawer groups Plan, Library and expandable Task views; Preferences
contains theme/account controls. Android follows the system theme or a saved
Light/Dark preference.

| Type | Initially visible fields |
| --- | --- |
| General | Notes |
| Task list | Notes, assignment, optional due/planned day, priority, effort and images |
| Groceries | Quantity, store and notes; price off |
| Online shopping | Quantity, web link and attached images; price optional |
| Custom | Choose the fields yourself |

Task lists contain work that also appears in Tasks and Assignments. Other lists
are reference checklists whose items stay in that list. A list can be standalone
or grouped under a project; its work contributes to that project's progress.
See [Tasks and projects](PROJECTS.md) for Household/honey-do examples and safe moves.

### How each type behaves on the web

On the web, **List type** comes right after the name in the list form. Changing
it fills in that type's starting fields, and a line under the menu says what
the type is for. **Task list** is the only control that makes items work tasks:
the separate checkbox is gone, and the stored flag follows the type.

| Type | Header summary | Grouped by default | Checked items are |
| --- | --- | --- | --- |
| Groceries | to buy and in the cart; a total when the Price field is on | Grocery category, once any item has one | In the cart |
| Online shopping | to buy and bought; a total to spend from prices | Store | Bought |
| Task list | open and done counts and a progress bar | Assignee, else due date | Done |
| General and Custom | unchecked and checked counts | None (item category available) | Checked |

- **Quick add.** Every list has one line at the top. Type and press Enter to add
  an item; with nothing typed, **Add item** opens the full item form.
  - On a grocery list, "2 red onions" becomes **Red onions** with quantity 2.
    Its category stays empty until someone chooses one.
  - On a shopping list, a pasted link becomes the item's web link. The item is
    titled from the page address and gets the matching store from the household
    list, or else the site's name.
- **Categories are set by hand.** Nothing is guessed from an item's name, and
  items without a category are listed under **Uncategorized**. The default
  grouping is the first one the items can fill. A **Group by** you pick yourself
  stays for that list until the page is reloaded.
- **Rows** show only the fields the type uses, and every detail has its own label:
  **Qty**, **Store** or **Stores**, **Category**, **Price**, **Website**, **Assigned
  to**, **Priority**, **Planned**, **Effort** and **Due**. Stores are separate chips.
  Details that repeat the heading above the row are left out.
- **Filter.** Lists that use stores show one button per store with the number of
  unchecked items there, plus **All stores** and **No store**. New items start in
  the store being shown.
- **Several stores per item.** Tap every store that sells the item, or none. The
  item is found under each of them, by filter and by heading, with the other ones
  shown as **Also at**. It is still one item: checking it off checks it everywhere.
- **Pick, don't type.** An item offers the existing stores and **Add a store…**.
  Upper and lower case, spaces and punctuation never make a second store:
  "trader joes" is Trader Joe's. A likely typo asks "Did you mean Costco?".
- **Edit stores**, on the Lists page and in each list, adds, renames and deletes
  stores. Everyone except viewers can use it.
  - Every store can be deleted. Its items stay on their lists without it.
  - Renaming a store changes it on all its items. Giving it the name of another
    store offers to combine the two, which is how to clean up an old typo.
- **First start after the update.** Names already typed on items become the store
  list. Spellings that differ only in case, spaces or punctuation are joined
  under the most used one. Real typos stay separate until you combine them.
- **Older grocery lists** keep their saved fields. If Store is off, the list shows
  **Use stores on this list**, which turns it on. Hidden fields keep their values.
- **Offline.** Phones queue store edits. An item saved offline with a store that
  someone deleted meanwhile brings that store back, instead of losing the choice.
- **Older phone apps** still type a free name. The server gives it the household
  spelling, or adds it to the list when it is new.

## Groups, filters and notices

List items stay in their list rather than Tasks/Focus/Assignments. Search titles and all item text; filter checked state and
sort by the enabled fields. **Delete checked** respects search/store filters
independently of which checked state is displayed. **Clear filters** offers a
direct way out of an empty filtered view. On Android, stores stay visible while
sorting/history sit under **List options**.

List settings separately offer **Notify when items are added** and **Scheduled
item reminders**. Both preserve saved rules and contents when off. A phone also
has a global shared-additions switch. Notices name who added what and to which
list; larger batches are grouped. Initial history and your own additions do not
produce a backlog of alerts.

Grocery lists do not expose scheduled item reminder controls. Other list types
retain that separate setting. [Live updates and shopping](LIVE-UPDATES.md) explains
freshness, queued removals and why an older phone may miss new amendments.

## Phone page navigation

See [Phone lists and scrolling](MOBILE-LISTS.md). The whole list page scrolls;
filters and bulk actions are under List options. Opening an item and returning
keeps your place. Checkboxes and individual delete controls remain separate.
