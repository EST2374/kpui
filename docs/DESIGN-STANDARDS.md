# Design Standards

Shared visual, accessibility, and component rules for kpui's component library and example apps.
[LOOK.md](LOOK.md) defines the *identity* (why the "drop" shape, calm palette, and quiet scale
were chosen); this document turns it into **concrete, enforceable standards** for reviews and PRs.

---

## 1. Shape Language: The Drop ("Tropfen")

Every rectangular interactive surface or card in default consumer apps uses the drop shape: three
rounded corners and one nearly square **top-right** corner.

```kotlin
rounded(r, dropCorner, r, r) // topLeft, topRight, bottomRight, bottomLeft
```

| Surface | Corner radius `r` | Top-right (`dropCorner`) |
| --- | --- | --- |
| Small chips / checkboxes / ticks | 25–30% of side (e.g., `4–6.px`) | `4.px` *(or `2.px` below 20 px side)* |
| Buttons, text fields, tabs, banners | `14–16.px` | `4.px` |
| Cards, keypad keys, alarm rows, action tiles | `18–20.px` | `4.px` |
| Large dialog cards, FAB, kids tiles | `22–32.px` | `4.px` |

**Rules.**
- Never duplicate a local `drop()` helper per app. Use the shared helper `drop(radius)` in the
  apps' `Common.kt`, which also follows the shape the user picked ([LOOK.md](LOOK.md), "The
  user's own shape and colour"); outside the apps, `corners(radius)` cuts as the theme says.
- Keep `dropCorner` consistent across an app (`4.px` default). Do not mix `4.px` and `6.px`
  inside the same screen.
- **Stay round** only where roundness has meaning: avatars, icon buttons (`48×48` touch circles),
  radio buttons, toggle thumbs, FABs only if explicitly circular, unread count badges.
- **Bottom sheets** are cut like a button, in the shape the user picked: with the drop the upper left corner is round
  (`30.px`) and the upper right one nearly square. They lie flush with the foot of the screen, so the lower two are
  square. The component `sheet` does it by itself, a panel that is not one (the map's) with `sheetCorners()` from the
  apps' `Common.kt`. Never `roundedT(...)`, which keeps two round corners whatever is picked.
- **IDE / Editor track (`examples/editor`)** is intentionally exempt: it uses dense desktop tool
  geometry rather than consumer-app shapes.

---

## 2. Colour & WCAG Contrast Standards

All text and meaningful UI iconography **must meet WCAG 2.1 AA**:
- Normal text (< 18 px, or < 14 px bold): **≥ 4.5:1**
- Large text (≥ 18 px regular / ≥ 14 px bold) and essential UI controls/icons: **≥ 3.0:1**
- Always verify **both** states:
  1. `onAccent` on top of `accent` (buttons, badges, active chips).
  2. `accent` on top of `window` **and** `surface` (links, operator keys, active tab labels, timestamps).

### Verified Reference Palettes

**Shared neutral surfaces (`LOOK.md`):**
- **Light:** `window = #F4F4F2`, `surface = #FFFFFF`, `text = #111111`
- **Dark:** `window = #111111`, `surface = #1F1F1F`, `text = #E3E5EA` / `#FFFFFF`

**Approved accent pairs (all verified ≥ 4.5:1):**

| Use | Mode | Accent | On-Accent | On-Accent / Accent | Accent / Surface | Accent / Window |
| --- | --- | --- | --- | --- | --- | --- |
| Core `Theme.light()` | Light | `#2F6FEB` | `#FFFFFF` | **4.57:1** | — | — |
| Core `Theme.dark()` | Dark | `#4C8DFF` | `#0F1218` | **5.86:1** | — | — |
| Core `danger` (Light) | Light | `#D63B30` | `#FFFFFF` | **4.64:1** | — | — |
| Core `danger` (Dark) | Dark | `#E5584D` | `#150A0A` | **5.40:1** | — | — |
| Apps' `danger` (`kpuiThemes`) | Light | `#C9342A` | `#FFFFFF` | **5.24:1** | **5.24:1** | **4.76:1** |
| Apps' `danger` (`kpuiThemes`) | Dark | `#E5584D` | `#150A0A` | **5.40:1** | **4.58:1** | **5.25:1** |
| Default app green | Light | `#246F45` | `#FFFFFF` | **6.11:1** | **6.11:1** | **5.55:1** |
| Default app green | Dark | `#4CB87A` | `#0A1F14` | **6.93:1** | **6.63:1** | **7.59:1** |
| Blue app (Messages/Photos) | Light | `#3367D6` | `#FFFFFF` | **5.18:1** | **5.18:1** | **4.71:1** |
| Blue app (Messages/Photos) | Dark | `#8AB4F8` | `#0B1E3F` | **7.84:1** | **7.82:1** | **8.96:1** |
| PDF reader red | Light | `#BF473D` | `#FFFFFF` | **5.02:1** | **5.02:1** | **4.56:1** |
| PDF reader red | Dark | `#E5766C` | `#2A0906` | **6.26:1** | **5.60:1** | **6.42:1** |
| Chat green | Light | `#0C7D5E` | `#FFFFFF` | **5.11:1** | **5.11:1** | — |
| Chat green | Dark | `#23C498` | `#06231B` | **7.45:1** | **6.58:1** | — |

**Quiet on purpose:** two things in the tools stay under 4.5:1, since the eye is meant to pass over them: the logs'
line numbers (2.8:1) and the database's `NULL`, which stands where a cell holds nothing (2.4:1). They are the
exception; a new one needs a line here.

**Do not use:**
- The core's light `danger` (`#D63B30`) as text on `#F4F4F2` (4.21:1). The apps' own passes there.
- An accent as text on a wash of itself (the reader's red on 16 % of it: 3.6:1). On a wash stands `palette.text`.
- The light theme's accent on a page that is dark in a light app too (the photo editor). Give such a page
  the app's dark theme with `themed(...)`.
- `#2E8B57` with white text or on `#1F1F1F` / `#F4F4F2` (3.85–4.45:1, fails AA).
- `#FFFFFF` on `#4C8DFF` (3.20:1) or `#E5584D` (3.60:1) in dark themes.
- Hardcoded hex literals inside view builders for surfaces/text/accents; always read from `theme.palette` or a single app `*Colors` object at the top of the file.
- `track == border` in dark mode (keep unfilled tracks slightly distinct from border hairlines).

**Semantic rules:**
- Red (`palette.danger`) is reserved for destructive actions, errors, and missed/declined states.
- Selected bottom-bar tabs use a **neutral raised drop block** (`palette.surface`), not a loud accent fill.
- Hover/pressed state shifts must adapt to theme polarity: **darken** on light themes, **lighten** on dark themes (never hardcode `.darken(0.1f)`).

---

## 3. Sizing, Spacing & Touch Targets

- Base spacing unit: **`4.px`** (`theme.metrics.spacingUnit`). Prefer step overloads (`gap(2)`, `p(4)`) or multiples of 4 px for layout spacing.
- **Cards** stand **`12.px`** from the window's edge (`CARD_EDGE`), as far as the search field and the actions in the
  bar above them, so that a page has one line down each side. Rows of cards that scroll sideways and grids of tiles
  begin there too. Single cards are **`8.px`** apart (`CARD_GAP`). Rows that belong together share one `card { }`
  (all three in the apps' `Common.kt`). A page on a desktop, such as the toolbox, may have a wider margin.
- **Touch targets:** Minimum **`44×44 px`** on phones (standard icon buttons `48×48 px`, those in a bar at the top `44×44 px`). Visual geometry may be smaller if the hit box keeps ≥ 44 px.
- **Control heights:**
  - Desktop: `32.px` (`theme.metrics.controlHeight`)
  - Phone buttons, fields and menu rows: `44.px`. The apps' themes (`AppThemes`) set it by themselves
    while the window is as large as a phone's, so do not write a height at the call: it would hold on
    the desktop too. Chips stay at `36.px` and a choice of few at `40.px`, with a touch area of 44.
  - Phone dial / keypad keys: `56.px`+
  - Top screen header (default apps): **`60.px`**, with no background of its own: build the
    screen with `underTop` so that its content runs on, open, under the header and the status
    bar. The app's name is a `topTitle`, which goes up with the content, or, where the first page
    is searched, the search field in its place (`searchTop`); the title of a page
    behind it a `topHeading` with the way back, which sets the title's size and weight itself; the buttons, four at the most, are in
    `topActions` (`LOOK.md`, "The top is the page's"). The header's
    height goes into `underTop(height = ...)`, a search field under it included, and the
    scroll container gets `pt(room)` and `scrollPadding(top = room)`.
  - Bottom tab bar (default apps): **`56.px`**, which `withAppNavigation` sets, without a line above it; what scrolls above it,
    or above a message's field, says `fadeFoot()` (`LOOK.md`, "The foot is the page's too").
- **Never** rely on rigid fixed widths for localized/scalable labels (use `minW(...)` or `flex1()` so large system `fontScale` does not clip text).

---

## 4. Typography

- **Default app scale (`LOOK.md`):**
  - Screen title: `24.px`, `FontWeight.Medium` (no bold uppercase titles)
  - Title of a page behind the first one: `20.px`, `FontWeight.Medium`, `17.px` with a second line under it in a `topBar`
  - Card / section title: `17–18.px`, `FontWeight.Medium`
  - Heading over a group of rows or cards: `groupHeading("Default apps")` (`Pieces.kt` in the apps), `13.px`, `FontWeight.Medium`, `palette.textMuted`, `24.px` from the page's edge, and a heading for a screen reader; `groupTitle` is its words alone, for a row with something at its end
  - Body text: `14–15.px`, `FontWeight.Normal`
  - Secondary / metadata / timestamps: `12–13.px`, `palette.textMuted`
  - Tab labels: `11.px`, `FontWeight.Medium`
- **No layout jumping on changing numbers:** Whenever numeric readouts change live (counters, timers, stopwatches, percentages, track positions), either reserve width (`minW(...)` + `textEnd()` / `textCenter()`) or use the fixed-width `digits()` helper until kpui exposes tabular figures.
- **Consistent units:** One format in all apps, from one function each (`Dates.kt` and `Sizes.kt` in the apps), which `WordingTest` holds as far as sources can show it:
  - a time is `clockText(...)` or `Dates.time(...)`: `9:05`, without a zero before the hour, or `9:05 AM` where the phone shows twelve hours (`TimeStyle`);
  - a date in a list is `Dates.shortDate(...)`, `30 Nov`, with the year when it is not this one; `Dates.timeOrDate(...)` is the time today and the date before;
  - a length is `lengthText(...)`, `2 h 5 min` and `11 h`, on a player `formatDuration(...)`, `1:05:00`;
  - a size is `formatSize(...)`, `3 MB`, with 1000 bytes to a kilobyte;
  - `"40%"` has no space before `%`, what goes on ends in `…` and not in three dots, quotes are “curly”, and the spelling is British ("Colour", "Aeroplane mode").
- **A sentence ends with a full stop**, also when it stands alone ("No notes yet."); a label, a button or a status of a few words does not.
- **Consistency across views:** Checked checklist items must use the same visual treatment in both previews and editors (muted text **and** `lineThrough(true)`).
- **Avoid orphan punctuation/emoji** in static demo copy by tightening phrasing or wrapping cleanly.

---

## 5. Components, Icons & Surfaces

- **No soft drop shadows** on default consumer-app surfaces (`LOOK.md`). Create hierarchy through subtle surface tone steps (`window` → `surface`), crisp borders (`1.px`), or spacing.
- **Dividers:**
  - Use `borderB(1.px); borderColor(...)` instead of mutating `style.borderWidths` manually.
  - Omit trailing bottom dividers on the last row of a list and around a selected/highlighted row.
- **Disabled state:** Filled `Primary`/`Danger` buttons should switch to neutral disabled tokens (`bg = palette.track`, `text = palette.textMuted`) rather than applying bare `opacity(0.5f)` to a saturated fill.
- **Icons:**
  - What several apps show (trash, share, settings, sync, a chevron, the three dots) is drawn once, in `AppIcons` (`Common.kt`); an app's own set may name it again but not draw it again. One meaning has one sign: `Sync` goes to a server and back, `Repeat` comes again.
  - A sign is drawn, never a character in a text (`✓`, `▾`, `›`): a font without it shows a box.
  - Set inherited color on the **parent container** (`textColor(muted)`) whenever a parent defines `hover { textColor(...) }`. Setting `color(...)` directly on `Icon` blocks inheritance and breaks hover feedback.
  - Document filled vs. outlined SVG paths (until `IconData(path, stroked)` exists).
  - Optically center asymmetric glyphs such as Play triangles rather than relying purely on bounding-box centers.
- **Gradients:**
  - Avoid purple-blue gradients and frosted glass (`LOOK.md`).
  - Adjacent vertical gradient panels must share the exact same **opaque** edge color (never apply `.withAlpha(...)` to only one side of a seam).
  - Keep screen-head color washes subtle (15–25% in dark mode, less in light) and use at most one per screen.
- **Scrolling containers with rounded borders:** Always add `overflowHidden()` so striped rows or progress bars do not poke outside rounded corners. Inset horizontal progress bars inside rounded cards (`mx(8.px); roundedFull()`).
- **Empty states:** Every mutable list or search result (to-dos, chats, notes, history) must render a calm, helpful empty message rather than blank space. In the apps it is `emptyPage("No notes yet.", "The + adds one.", NoteIcons.Edit)`: the sign of what is missing over what is missing and what will come, in the middle. A search that finds nothing has no sign.
- **Deleting:** The button that deletes what a page is about is `deleteButton("Delete alarm", "edit-delete")`: quiet, in `palette.danger`, last on the page. The button that saves is at the top right, filled, and says "Save".
- **The floating button** is `floatingAction("new-note", AppIcons.Plus, "New note")`, `60.px`; only where a window has no room above its keyboard it lies in the bar, as high as the bar's buttons.
- **Redundant handlers:** Put `onClick` on the single logical row/control container, not duplicated on nested visual indicators. The exception is the part that takes the focus: Enter and Space click only the focused element, so that part needs the handler (as the checkbox's box does).
- **Searching:** Every app's search field is `searchPill(query, "Search notes", "note-search")` (`Common.kt`): the glass, the button that clears it, the drop and `44.px`. On an app's first page it is the top row, with the buttons beside it and no name of the app over it: `searchTop(query, "Search notes", "note-search", actions = { ... })`. Its placeholder says "Search" and what for, in words short enough for the room three buttons leave it. Back empties it before it leaves the app; a page that is open only to search closes with one back (`backEmpties = false`). What finds nothing says so with `noMatch("note")`: "No note matches."
- **Picture placeholders:** Use subtle geometric/layered `canvas` artwork rather than oversized centered initials; never repeat on every row of a list the picture that heads its page.

---

## 6. App Architecture & Platform Hygiene

- **One shared theme helper per app suite:** Build default apps from `kpuiThemes(...)` with their own accent rather than copy-pasting `window`/`surface`/`text` overrides in each app file. It brings the snackbar's look along. `LookTest` holds the apps to it.
- **Android launcher:**
  - Every launcher `<activity>` must declare its own adaptive `android:icon` and `android:roundIcon`.
  - Include `fontScale` in `android:configChanges` alongside `uiMode|orientation|screenSize|...|density` so system font scaling never destroys in-memory app state.
  - Provide `values/themes.xml` and `values-night/themes.xml` with matching `windowBackground` (and dedicated dark theme for always-dark apps) to prevent white startup flashes.
- **Tests:** Keep test-referenced height constants (`HEADER_HEIGHT`, `SEARCH_HEIGHT`, `ROW_HEIGHT`) explicit and documented, and avoid breaking coordinate-based tests without updating them in the same PR.

---

## 7. Known Framework Constraints

Design specs and PRs must respect what kpui currently supports without inventing APIs:

- **No `groupHover`:** Child elements cannot yet fade in when hovering a parent row. Show contextual row actions cleanly (muted tint, active item only) until `groupHover` lands.
- **Tabular numerals:** `tabularNums()` gives every digit the same width, so a running clock or a column of numbers stands still. Do not build digit boxes by hand any more.
- **No `IconData(path, stroked)` yet:** Callers must pass `stroke(...)` explicitly for outline icons and omit it for filled icons.
- **Themes are per window or per part:** pass `Themes` to `surface(themes)` or `themed(themes) { }` instead of changing the global `ThemeManager`, and read `windowSize()` / `windowSizeClass()`, which are state.

---

## 8. PR Visual Verification Checklist

Before marking a UI change done:

- [ ] Core/component/app tests pass (`:kpui-core:desktopTest`, `:kpui-components:desktopTest`, `:examples:apps:desktopTest`).
- [ ] Screenshots regenerated and **actually opened** in:
  - Light mode (desktop & phone)
  - Dark mode (desktop & phone)
  - Relevant interactive states (typing, search, selection, disabled controls, focus ring)
- [ ] Landscape layout checked for apps supporting rotation (Calculator, Launcher, Clock).
- [ ] Contrast verified ≥ 4.5:1 for all new/modified text and ≥ 3.0:1 for essential icons/controls.
- [ ] No unintended hardcoded hex colors, duplicate `drop()` helpers, soft shadows, or gradient seams introduced.
- [ ] Read against section 9: no accent stripe down a card's side, no sentence that repeats its heading, no dialog on a dialog, every row with one action takes the tap as a whole, and nothing moves when content arrives.
- [ ] If Android-facing: `./gradlew :examples:android:assembleDebug` succeeds and adaptive icons + dark window backgrounds are verified.

---

## 9. Plain Interfaces: What to Leave Out

An interface that was generated and never looked at again gives itself away by what is too much in it: a stripe of
colour on every card, a sentence under every heading, a badge on every row. These ten rules are the list of
[How to unslop your UI, part 1](https://x.com/gkurttech/status/2136014514784989589) by @gkurttech, put the way they
apply to kpui's apps. Read a new screen against them once it works, and take out what they name.

1. **No coloured stripe down the left side** of a card, a row or a callout. What a colour has to say, the icon and the
   title say (a weather warning) or a tinted background does (a note's callout). The one bar that stays is the grey
   one of a quotation, which is a mark of the text like a rule, and it is never the accent colour.
2. **Delete the extra text.** A sentence under a heading or a switch that says what the name says already goes
   ("Water: What you drank, a tap for each glass"). A line stays when it tells something the name cannot: what is lost, what it costs,
   or what the phone does differently from what one expects. The usual case needs no sentence; the exception gets one
   ("Android shows no notifications of the kpui apps").
3. **Never put a dialog on a dialog.** A choice inside a dialog or a sheet is made in place (chips, a list that opens
   in the sheet, a page that slides in), or the first one closes before the next one opens. The exception is the
   question before something is lost.
4. **Plain words.** A page is called what it holds ("Files", "Storage", "Backup"), a button what it does ("Delete
   alarm"). No headline that sells, no "Welcome back", no "Manage your …".
5. **Look again, then delete more.** Once a screen is done, go through it part by part and ask who would miss it:
   the greeting, the row of numbers above a list, the filter chips over five entries, the date nobody reads. What
   nobody would miss goes.
6. **A badge is for the exception.** If every row carries one ("Delivered", "Active", "Saved"), none says anything.
   Mark only the row that differs: the message that failed, the train that is late, the permission that is refused.
7. **Nothing moves when content arrives.** A picture, a link's preview, a count or a message that comes later gets its
   place before it is there (a fixed height, the aspect ratio from the data), so that what is below it does not jump
   under the finger.
8. **The whole row takes the tap.** A row with one action is its target from edge to edge, not only the small button,
   switch or "Change" at its end: `cursorPointer()` and `onClick` on the row, a pressed colour where it has a
   background of its own. Its switch or button keeps its own handler, since that is what the keyboard focuses
   (section 5, "Redundant handlers"); a click it takes does not reach the row, so nothing switches twice. A row with
   two actions (open the alarm, turn it on) keeps both apart.
   In the apps such a row is a `listItem`, a `toggleItem` or a `choiceItem` (`Common.kt`), which the Tab key reaches;
   one built by hand because it holds more calls `asButton()`. `RowsReachTest` counts what Tab misses.
9. **Look at real apps first.** Before a screen that every phone has (an alarm, a contact, a payment's total next to
   the button that pays), look at how two well-made apps do it, and take the order and the places people already know.
10. **One skeleton.** While something loads, the placeholder has the layout of what comes: the same rows, heights and
    picture sizes, in one style in all apps. Not a spinner here, a "Loading…" there and grey boxes of another shape
    in a third place. The apps' one is in `examples/apps` (`Loading.kt`): `loadingRows("Searching") { h(60.px) }`
    for a list, with the height and padding of its rows, and `loadingBlock { }` for a card or a picture. It fades in
    once and then stands still: a placeholder that pulses asks for frames exactly while the phone has nothing to
    draw. A whole page that opens at once (a document, the camera) keeps its one line of text.
