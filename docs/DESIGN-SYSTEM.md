# Design system v3

The web administration UI (`apps/admin/app.css`, block "Design system v3")
and the Android app (`apps/mobile/src/commonMain/kotlin/org/fieldnotes/ui`)
share one visual language. This page records the rules so new screens stay
consistent. See [INTERFACE.md](INTERFACE.md) for layout and navigation.

## Principles

- **Tonal surfaces, not borders.** Raised areas are lighter (dark theme) or
  whiter (light theme). Borders are hairlines and are used only where a person
  is expected to type or choose.
- **No frames around controls.** Buttons, chips, icon buttons, badges and
  switchers are tonal fills. A frame remains only on text fields, menus and the
  focus ring.
- **One accent.** Periwinkle (`#aebbff` dark, `#4155c2` light) marks the
  primary action and the selected state. Amber means "to buy" or preparation.
  Green means done, have or bought. Red is reserved for destructive actions
  and errors.
- **Same height for controls that sit together.** See "Control sizing" below.
- **System fonts only.** No font, icon font or stylesheet is downloaded at
  runtime. Icons are inline vectors drawn for this project.

The principles follow common, published guidance:
- **Touch targets:** Material 3 and the Android accessibility guidance ask for
  at least 48dp, and WCAG 2.2 sets a minimum target size.
- **Selection:** the selected state should be carried by more than colour.
- **Hierarchy:** tonal elevation and spacing establish it.

No third-party design assets or code are copied.

## Tokens

| Token | Web | Android |
| --- | --- | --- |
| Spacing | `--space-1…8` (4–32px) | 4/8/12/16/24dp |
| Control radius | `--control-radius: 10px` | `ControlShape` (10dp) |
| Card radius | `--radius-m/l` (12/16px) | `shapes.medium/large` (12/16dp) |
| Menu radius | 16px | `MenuShape` (16dp) |
| Control height | `--control-height: 40px` | `ControlHeight` (48dp) |
| Surfaces | `--surface-1/2/3` | `surfaceContainerLow/…/High` |
| Status | `--success/warning/danger(-bg)` | `successColors()`, `tertiary*`, `error*` |

## Type sizes

One size per job, the same steps on the web and the phone. No other sizes are
used, and nothing is smaller than 11.

| Size | Web token | Android style | Used for |
| --- | --- | --- | --- |
| 28 | `--text-2xl` | `headlineMedium` | Web page title, phone sign-in and pairing |
| 20 | `--text-xl` | `titleLarge` | Phone page title, dialog and section titles |
| 16 | `--text-l` | `titleMedium`, `bodyLarge` | Item titles; typing on the phone |
| 14 | `--text-m` | `bodyMedium`, `labelLarge`, `titleSmall` | Body text and buttons; the default |
| 13 | `--text-s` | – | Dense secondary text on the web |
| 12 | `--text-xs` | `bodySmall`, `labelMedium` | Details, timestamps and hints |
| 11 | `--text-2xs` | `labelSmall`, `overline` | Badges, calendar cells and uppercase section labels only |

- Only uppercase section labels (`.eyebrow`, `overline`) have wide letter spacing.
- Home-screen widgets use 11, 12, 14, 16, 18 and 22sp. Smaller values there are
  dot and bar symbols, not text.
- New CSS uses a token, never a pixel size.

## Control sizing

Every control that can sit beside another one has the same height on its
platform:
- **Web, 40px:** buttons, selects, text inputs and the segmented frame.
- **Android, 48dp:** `PrimaryButton`, `SecondaryButton`, `QuietButton`,
  `IconControl`, `ChoiceChip`, `PickerButton`, `ExpandButton` and
  `ViewSwitcher`. 48dp is also the touch-target minimum, so nothing gains
  invisible padding that would shift alignment.

Compact variants change padding and type size, never height. Cards that
happen to be buttons, such as list rows, calendar slots and events, keep their
own sizes.

More rules:
- **Paired actions match in width as well as height.** "Have it" and "Add",
  "Plan food" and "Plan prep", and the segments of a view switcher are the same
  width, with the main action last.
- **Filter rows align on the controls' bottom edge.** Labels sit above with
  the same gap.

`apps/mobile/.../ui/Buttons.kt` holds the Android wrappers. Do not call
Material's `Button`, `TextButton`, `OutlinedIconButton` or `FilterChip`
directly in app screens.
- `controlTone()` is the shared fill. It is translucent, so a control stays
  visible on the page, on a card and in a dialog.
- `IconControl(quiet = true)` drops the fill where an icon stands alone, such as
  in a top bar or at the end of a row.

`Surfaces.kt` holds the rest:
- `Panel` is the borderless card. It changes tone when nested.
- `InputField` is the only text field. It has a soft outline.
- `PasswordField` adds show and hide.
- `EmptyState`, `ErrorText`, `UnsavedBar` and `pageBarColors()` cover empty
  views, problems, unsent edits and top bars.

## Selected state

The selected state looks the same everywhere: the accent-tinted container
(`--accent-bg` / `primaryContainer`) with accent text and icon. This covers:
- the drawer and sidebar destination
- the bottom bar
- view switchers
- choice chips
- the current menu choice, which also shows a check mark

## Menus, pickers and expanders

- **Menus (`FieldMenu`):**
  - a rounded 16dp sheet with a hairline edge
  - white in the light theme, a lighter tone in the dark theme
  - 48dp rows with an inset highlight
  - optional leading icons, group labels and dividers
- **Pickers (`PickerButton`):** show "Label: value" as one text node, with
  the label muted, followed by a chevron that turns when the menu is open.
  Library filters drop the label while their default names the subject ("All
  categories"), so they fit one row more often.
- **Expanders (`ExpandButton`):** use the same chevron, turning when expanded,
  instead of typed ▾/▴ characters. They report Expanded or Collapsed to
  accessibility services.
- **On the web:**
  - selects use a drawn chevron instead of the browser's arrow
  - `<details>` disclosures use a chevron that rotates when open
  - sidebar groups keep their own marker

## Icons

`FieldIcons.kt` draws the navigation and menu icons from simple geometry: a
24dp grid, 1.8 stroke and round ends. They cover calendar, meals, tasks,
lists, focus, reminders, folder, note, recipe book, history, inbox, people,
waiting, completed, chevrons, check, settings sliders, layers, pencil and sign
out. The bundled `material-icons-core` set lacks most of these, and mixing its
filled shapes with line icons looks uneven. The bottom bar no longer uses the
same icon for Tasks and Lists.

## Verification

- **Web control heights:** measured in Chromium on the Calendar, Meals, meal
  detail, Lists, a groceries list, Tasks, Focus and Management. Every button,
  select, text input and segmented frame measured 40px.
- **Android:**
  - The shared Compose UI is compiled for the host target.
  - Screens are rendered with Compose Desktop at phone size (412×915dp,
    density 2.625) for visual review. These renders are not an Android device
    or emulator.
  - `PlannerInteractionTest` and `AppShellTest` pass against the restyled
    components. `AppShellTest` compares edge pixels with the fill to catch a
    frame on buttons, chips, icon buttons and cards in both themes.
  - The Android build (androidMain, APK) and physical-device checks are listed
    separately in [VALIDATION.md](VALIDATION.md).
