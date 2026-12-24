# Design Roadmap

> **Done (2026-12).** Every milestone below is in `main`. The page stays as a record of what was
> found and how it was fixed; for new screens read [DESIGN-STANDARDS.md](DESIGN-STANDARDS.md).

Actionable visual, contrast, consistency, and UX fixes for kpui's component library and example
apps, written so a coding agent (Claude) or contributor can work through them one branch at a
time in the style of [ROADMAP.md](ROADMAP.md).

Every finding below was audited against **`origin/main` (`524c5f4`)** and
**`origin/feat/w1-clock` (`011cf0a`)** with exact WCAG 2.1 contrast ratios calculated from the
hex values in code. Design rules referenced here are defined in
[DESIGN-STANDARDS.md](DESIGN-STANDARDS.md) and [LOOK.md](LOOK.md).

> **Note on branch base.** If your local `main` is behind `origin/main`, branch from
> `origin/main` (except milestone **DR6**, which builds on `origin/feat/w1-clock`).
> Keep one milestone per branch, follow [AGENTS.md](../AGENTS.md) (tests + visual checks,
> local commits only, Conventional Commits, no tool attribution), and do not run `git push`
> or open PRs.

> **Since the audit.** `main` has moved on: the clock is merged, and weather, files, camera,
> logs and contacts apps were added. Line numbers below are those of the audit; find the code by
> name. Where an item no longer applies, its milestone says so.

## Status Overview

| ID | Milestone | Priority | Branch | Depends on | Status |
| --- | --- | --- | --- | --- | --- |
| DR1 | Core dark contrast, `track`, disabled buttons & slider thumb | P0 | `fix/theme-contrast-and-components` | — | Done |
| DR2 | Centralize `drop` shape, `kpuiThemes()` & WCAG-safe green across Phone/Calculator/Notes | P0 | `refactor/look-tokens-and-contrast` | DR1 | Done |
| DR3 | Align headers, tab bars & Launcher tokens/corners | P1 | `fix/app-headers-and-launcher-consistency` | DR2 | Done |
| DR4 | Chat visual polish & WCAG contrast | P1 | `fix/chat-visual-polish` | DR1 | Done |
| DR5 | Music visual bugs, contrast & cover polish | P0 | `fix/music-visual-polish` | DR1 | Done |
| DR6 | Clock alignment to `LOOK.md` & shared helpers | P1 | `fix/clock-look-alignment` | DR2 | Done |
| DR7 | Showcase Gallery layout & polish (if using `examples/gallery`) | P1 | `fix/gallery-layout-and-polish` | DR1 | Done |
| DR8 | Missing screenshots & desktop launcher hub (optional) | P2 | `feat/desktop-launcher-and-shots` | DR4, DR5 | Done |

## Dependency Graph

```text
DR1 (core Theme & Components)
 ├──► DR2 (shared drop/kpuiThemes + Phone, Calculator, Notes)
 │     ├──► DR3 (Messages, Gallery, Launcher alignment)
 │     └──► DR6 (Clock on feat/w1-clock)
 ├──► DR4 (Chat polish) ──────────┐
 ├──► DR5 (Music bugs & polish) ──┼──► DR8 (Launcher hub & screenshots)
 └──► DR7 (Showcase Gallery) ─────┘
```

## Rules for Every Milestone

- Work one milestone per branch. Check off the milestone checkbox once verified and committed.
- Respect the test coordinate constraints documented in each milestone (especially `AppsTest.kt`
  and `Screenshots.kt`).
- Do **not** invent framework APIs that do not exist yet (e.g., there is no `groupHover`; see
  [DESIGN-STANDARDS.md](DESIGN-STANDARDS.md#7-known-framework-constraints)).
- Check every visual change with rendered screenshots in light **and** dark mode, plus compact
  phone width where applicable.

---

## Milestones

### DR1 · Core dark contrast, `track`, disabled buttons & slider thumb

- [x] Done (PR #341). The checkbox's and radio button's box kept its `onClick`: the box is
  what takes the focus, and Enter and Space click only the focused element. A pointer click
  ends at the box, so the row's handler does not run twice (`ComponentsTest` checks both).

**Branch.** `fix/theme-contrast-and-components`
**Depends on.** —

**Goal.** Bring `Theme.dark()` up to WCAG AA (≥ 4.5:1), separate `track` from `border`, make
disabled primary/danger buttons clearly inactive instead of washed-out, clean up redundant click
handling in `toggleRow`, and allow sliders to customize/hide their thumb.

**Target files (`origin/main`).**
- `kpui-components/src/commonMain/kotlin/dev/kpui/Theme.kt`
- `kpui-components/src/commonMain/kotlin/dev/kpui/Components.kt`
- `kpui-components/src/desktopTest/kotlin/dev/kpui/ComponentsTest.kt`

**Changes.**
1. **`Theme.dark()` contrast & track token (`Theme.kt`):**
   - `onAccent = rgb(0x0F1218)` on `accent = rgb(0x4C8DFF)` (**5.86:1** vs. previous **3.20:1** with white).
   - `onDanger = rgb(0x150A0A)` on `danger = rgb(0xE5584D)` (**5.40:1** vs. previous **3.60:1** with white).
   - `track = rgb(0x34373F)` so unfilled switches/sliders/progress bars are distinct from `border = rgb(0x3B3E46)`.
   - *(Alternative if white text on dark accent/danger must stay mandatory: `accent = rgb(0x2F6FEB)` gives **4.57:1**, `danger = rgb(0xD63B30)` gives **4.64:1**.)*
2. **Shape token in `Metrics` (`Theme.kt`, per `LOOK.md` Next steps #1):**
   - Add `val dropCorner: Px = 4.px` (or a shape helper) so apps stop hardcoding `4.px` vs. `6.px` vs. `1.5.px`.
3. **Disabled `Primary`/`Danger` buttons (`Components.kt`):**
   - Replace the sole `whenDisabled { opacity(0.5f) }` on filled variants (which produces pale blue with unreadable white text in light mode) with neutral disabled styling: `bg(palette.track); borderColor(palette.track); textColor(palette.textMuted)`.
4. **Redundant `onClick` in `toggleRow()` (`Components.kt`):**
   - Remove the duplicate `onClick { onToggle() }` on the inner indicator `div`; the outer `rowElement` already handles clicks.
5. **Configurable `slider()` thumb (`Components.kt`):**
   - Add backwards-compatible optional parameters `thumbSize: Px = 16.px` and `showThumb: Boolean = true`.
   - In dark mode, drop the heavy `borderStrong` stroke on the thumb (use `shadowSm()` only) so it blends cleanly on dark surfaces.

**Verification.**
- Add/update tests in `ComponentsTest.kt` (including `slider(..., showThumb = false)`).
- `./gradlew :kpui-core:desktopTest :kpui-components:desktopTest`
- `./gradlew :examples:desktop:screenshots` — inspect `gallery-light.png` and `gallery-dark.png`.

---

### DR2 · Centralize `drop` shape, `kpuiThemes()` & WCAG-safe green

- [x] Part 1: `KpuiGreen`, `kpuiThemes()`, `drop()` and the centred Play glyph in `Common.kt`;
  notes, files, weather, camera and the photo gallery use them (the snackbar's action takes
  the dark green). Since the audit the snackbar's Undo colour moved into `withAppSnackbars`.
- [x] Part 2 (`refactor/look-tokens-part-2`): phone, calculator, clock, logs, the database
  tool, settings and the notes' reader use them too; the phone's own `drop` is gone and its
  call button takes the light green with white. The calculator's display already shrinks long
  input since the audit, so no extra step was added.

**Branch.** `refactor/look-tokens-and-contrast`
**Depends on.** DR1

**Goal.** Eliminate duplicated `phoneThemes`/`calculatorThemes`/`notesThemes` builders and
cross-app `phone.drop` imports, fix WCAG contrast failures of `#2E8B57`, and fix inconsistencies
in `CalculatorView` and `NotesView`.

**Measured contrast problem with current `#2E8B57`.**
- `#2E8B57` on `#FFFFFF` = **4.25:1** (fail)
- `#2E8B57` on `#F4F4F2` (light window) = **3.85:1** (fail)
- `#2E8B57` on `#111111` (dark window) = **4.45:1** (fail)
- `#2E8B57` on `#1F1F1F` (dark surface, e.g. calculator operator keys) = **3.88:1** (fail)

**Target files (`origin/main`).**
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/Common.kt`
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/phone/PhoneView.kt`
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/calculator/CalculatorView.kt`
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/notes/NotesView.kt`
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/gallery/GalleryView.kt`

**Changes.**
1. **`Common.kt`:**
   - Add shared `kpuiThemes(accentLight, onAccentLight, accentDark, onAccentDark, mode)`:
     - Light base: `window = rgb(0xF4F4F2)`, `surface = Color.White`, `text = rgb(0x111111)`.
     - Dark base: `window = rgb(0x111111)`, `surface = rgb(0x1F1F1F)`.
     - Default green (WCAG AA):
       - Light: `accent = rgb(0x246F45)`, `onAccent = Color.White` (**6.11:1** on white, **5.55:1** on `#F4F4F2`).
       - Dark: `accent = rgb(0x4CB87A)`, `onAccent = rgb(0x0A1F14)` (**7.59:1** on `#111111`, **6.63:1** on `#1F1F1F`, **6.93:1** on button).
   - Move `drop(fill: Color, radius: Float = 14f)` and a styling-only `Styled.dropShape(radius: Px)` from `PhoneView.kt` (L24) to `Common.kt`, using `theme.metrics.dropCorner`.
   - Optically center `AppIcons.Play` (`Common.kt` L11): change `"M7 4.5v15l13-7.5z"` to `"M8.2 4.5v15l12.6-7.5z"` (triangle centroid moves from `x=11.33` to `x=12.4`).
2. **`PhoneView.kt`:**
   - Replace `phoneThemes()` (L39–46) with `kpuiThemes(...)`.
   - Remove the `internal fun Div.drop` definition; import from `dev.kpui.examples.apps`.
3. **`CalculatorView.kt`:**
   - Replace `calculatorThemes()` (L11–18) with `kpuiThemes(...)`.
   - Unify `keyButton()` (`rounded(20.px, 6.px, 20.px, 20.px)`, L203) and `clear-history` (`rounded(16.px, 4.px, 16.px, 16.px)`, L248) onto the shared `drop` helper (no mixing `6.px` and `4.px`).
   - Add one extra display font-size clamp step for very long expressions (`length > 22` in L111) so landscape displays do not wrap excessively or overflow.
4. **`NotesView.kt`:**
   - Replace `notesThemes()` (L12–18) with `kpuiThemes(...)`.
   - Remove the private `drop()` copy (L31); use the shared helper. Align `tick()` (L361) with the shared drop shape ratio (avoid ad-hoc `1.5.px`).
   - Add `lineThrough(block.checked)` inside `item()` (L298) to match `noteCard()` (L143).
   - Remove the soft drop shadow on the `new-note` FAB (L120: `shadow(rgba(0, 0, 0, 0.25f), 12.px)`), per `LOOK.md` ("Avoided on purpose: soft drop shadows"). Replace with crisp contrast (and optional `border(1.px, Color.White.withAlpha(0.08f))` in dark mode).
   - Replace hardcoded `rgb(0x7FD1A2)` on Undo (L167) with a theme/shared constant consistent with the dark green accent.
5. **`GalleryView.kt` (photo app):**
   - Switch `import dev.kpui.examples.apps.phone.drop` (L7) to `dev.kpui.examples.apps.drop`.

**Verification.**
- `./gradlew :examples:apps:desktopTest`
- Check phone screenshots for Phone, Calculator, Notes, Gallery in light and dark mode.

---

### DR3 · Align headers, tab bars & Launcher tokens/corners

- [x] Part 1: the messages' and the photo gallery's headers (60 px, 24 px Medium) and the
  messages' banners in the drop shape.
- [x] Part 2 (`fix/launcher-tokens-and-corners`): the launcher's colours are named in
  `LauncherColors`; the kids tiles and rows, the PIN pad, the removal and pin dialogs and the
  access notices take the shared drop; a settings row's choices have a minimum width and
  grow with the font; `KidsGreen` is `KpuiGreen.Dark`. Bottom sheets keep their round top
  corners, round buttons stay round.

**Branch.** `fix/app-headers-and-launcher-consistency`
**Depends on.** DR2

**Goal.** Match `LOOK.md` header and tab-bar metrics across apps (`h(60.px)`, `24.px` title,
`FontWeight.Medium`, `56.px` tab bar) and replace hardcoded colors and inconsistent corner
radii in `LauncherView`.

**Target files (`origin/main`).**
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/messages/MessagesView.kt`
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/gallery/GalleryView.kt`
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/launcher/LauncherView.kt`

**Changes.**
1. **`MessagesView.kt`:**
   - Update top header (L51) from `h(56.px)` / `22.px` / `SemiBold` to `h(60.px)` / `24.px` / `Medium`.
   - Switch `forwarding` (L65) and `not-default` (L78) banners from `rounded(14.px)` to `drop`.
   - *(Note: blue accents `#3367D6` light = 5.18:1, `#8AB4F8` on `#0B1E3F` dark = 7.84:1 already pass AA.)*
2. **`GalleryView.kt` (photo app):**
   - Update top header (L62) from `h(56.px)` / `22.px` / `SemiBold` to `h(60.px)` / `24.px` / `Medium`.
   - Keep `selectionBar` (L101) and viewer bars compact (`56.px` is acceptable for contextual toolbars, or align to `60.px` if cleaner).
   - *(Note: light `#3B6FE0` on white = 4.63:1 passes AA.)*
3. **`LauncherView.kt`:**
   - Consolidate hardcoded overlay/sheet colors into named constants or `launcherThemes()` palette fields: `rgb(0x202027)` (L360, L409, L469, L1334, L1418), `rgb(0x2A2A33)` (L1661), `rgb(0x3C3C44)` (L1696), `rgb(0xF2B8B5)` (L429), and repeated `rgb(0x8AB4F8)` (L1390, L1403, L1518).
   - Align the corner language: make `allow-*` notices (L1390, L1403), `removalQuestion` (L469), `kidsTile` (L343), `kidsSetup` rows (L377), and `pinPad` (L409) follow one consistent `dropCorner` value (keep round circles and bottom-sheet top corners explicitly documented).
   - Replace rigid `CHOICES_WIDTH = 176f` constraint in `settingRow` with `minW(CHOICES_WIDTH.px)` or flexible layout so large `fontScale` does not clip labels (`Normal | Large`, `Top | Bottom`, `A–Z | Custom`).
   - Reconcile `KidsGreen` with the shared dark green accent (`#4CB87A`) or document why kids mode uses its own accent.

**Verification.**
- `./gradlew :examples:apps:desktopTest --tests '*Launcher*' --tests '*Messages*' --tests '*Gallery*'`

---

### DR4 · Chat visual polish & WCAG contrast

- [x] Done

**Branch.** `fix/chat-visual-polish`
**Depends on.** DR1

**Goal.** Fix WCAG contrast failures in `ChatView`, tighten single-line message bubbles, add
search icon/clear affordance, and polish dark-mode details.

**Test constraints (do not break).**
- Keep `HEADER_HEIGHT = 60`, `SEARCH_HEIGHT = 52`, `ROW_HEIGHT = 72` (`ChatView.kt` L297–299) unchanged — `AppsTest.rowY()` relies on them.
- Keep composer height at ~56 px (`p(8.px, 12.px)` + `h(40.px)`) — `AppsTest` clicks `(800f, 752f)` and `(195f, 372f)`.

**Target file (`origin/main`).**
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/chat/ChatView.kt`

**Changes.**
1. **WCAG contrast fixes (`ChatColors` L8, `chatAccent` L35–40):**
   - Add `val outgoingMeta: Color` to `ChatColors`:
     - Light: `outgoingMeta = rgb(0x4A6352)` (**5.57:1** on `#D6F5CF`, vs. 4.22:1), `read = rgb(0x1869AA)` (**4.90:1** on `#D6F5CF`, vs. 2.58:1).
     - Dark: `outgoingMeta = rgb(0x9FE0CE)` (**5.45:1** on `#0B5A4A`, vs. 3.08:1), `read = rgb(0x7FD4FF)` (**4.96:1** on `#0B5A4A`, vs. 3.71:1).
   - Split light and dark accent:
     - Light: `accent = rgb(0x0C7D5E)`, `onAccent = Color.White` (**5.11:1** on white, **4.60:1** on `#F2F3F5`, vs. 3.20:1 / 2.89:1).
     - Dark: `accent = rgb(0x23C498)`, `onAccent = rgb(0x06231B)` (**7.45:1**; **6.58:1** on `#1E2A31`).
2. **Search pill (L93–94):**
   - Wrap `textField` in a pill container (`row(); itemsCenter(); gap(8.px); h(36.px); px(12.px); roundedFull(); bg(colors.bar)`) with `AppIcons.Search` on the left, transparent borderless `textField` (`flex1(); minW(0.px)`), and a clear `×` button when `model.search.isNotEmpty()`.
3. **List dividers (`chatRow`, L117):**
   - Omit `borderB(1.px)` on the last row and directly above/below the selected row.
4. **Day separator (L219):**
   - In dark mode add `border(1.px, Color.White.withAlpha(0.06f))` so `TODAY`/`YESTERDAY` stays distinct from `#0C1317`.
5. **Wallpaper dots (L201):**
   - Soften dot intensity: `radius = 1.2f`, `quad(..., 2.4f, 2.4f)`, `colors.pattern.withAlpha(if (theme.isDark) 0.70f else 0.85f)`.
6. **Message bubbles (`bubble`, L227):**
   - Use `outgoingMeta` for timestamp and unread ticks on outgoing messages.
   - Group corners with `rounded(topLeft, topRight, bottomRight, bottomLeft)`:
     - `first && mine`: `rounded(10.px, 2.px, 10.px, 10.px)`
     - `first && !mine`: `rounded(2.px, 10.px, 10.px, 10.px)`
     - continuation: `rounded(10.px)`
   - Compact single-liners: when `!message.text.contains('\n') && message.text.length <= 28`, lay out text and meta in a `row(); itemsEnd(); gap(8.px)` instead of reserving a full extra line underneath.
7. **Send-button hover (L271):**
   - Replace hardcoded `darken(0.1f)` with `if (theme.isDark) accent.lighten(0.1f) else accent.darken(0.1f)`.

**Verification.**
- `./gradlew :examples:apps:desktopTest`
- `./gradlew :examples:desktop:screenshots` — inspect all `chat-*.png` files.

---

### DR5 · Music visual bugs, contrast & cover polish

- [x] Done. Large covers (100 px and up) carry two soft discs placed by the title and small
  initials; the optional heart in the mini player was left out (the row already holds the
  play button, and the full player has one).

**Branch.** `fix/music-visual-polish`
**Depends on.** DR1

**Goal.** Fix the visible gradient seam, broken icon hover, light-mode contrast failure, clipped
mini-player progress bar, noisy quick-picks, and repetitive mobile track covers.

**Test constraint (do not break).**
- `AppsTest.theMiniPlayerAndTheTabsWorkOnAPhone()` clicks `(354f, 706f)` for the mini-player play button and `(195f, 770f)` / `(325f, 770f)` for tabs. Verify `desktopTest` passes after changing `miniPlayer` bottom padding.

**Target files (`origin/main`).**
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/music/MusicView.kt`
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/Common.kt` (if DR2 has not already fixed `AppIcons.Play`)

**Changes.**
1. **Fix hard gradient seam in `playlistPage` (L282 vs. L315):**
   - Header ends at opaque `top.mix(colors.panel, 0.55f)`, while the tracklist container starts at `top.mix(colors.panel, 0.55f).withAlpha(0.6f)` (jumps abruptly in light mode).
   - Remove `.withAlpha(0.6f)`: `bg(linearGradient(90f, top.mix(colors.panel, 0.55f), colors.panel))`.
2. **Fix broken hover in `controlIcon` (L475):**
   - Remove `color(muted)` from `icon(path)` and apply `textColor(muted)` on the parent `div` so `hover { textColor(strong) }` inherits properly.
3. **Fix light-mode accent contrast (`musicThemes`, L37–38):**
   - `#1FC45A` on white is **2.31:1**. In light mode use `rgb(0x14833C)` with `onAccent = Color.White` (**4.84:1**). Keep `#1FC45A` with `onAccent = Color.Black` (**9.10:1**) in dark mode.
   - Apply DR1's smaller/borderless slider thumb option (and update the KDoc in L34 if hover-only thumb is not implemented).
4. **Fix `miniPlayer` progress bar clipping (L494, L518–519):**
   - Add `mx(8.px)` and `roundedFull()` to the `2.px` progress bar wrapper so the rounded corner of the card no longer clips the left end.
   - Increase bottom gap above tab bar from `pb(4.px)` to `pb(8.px)`.
   - Optionally add a compact heart/like button left of play/pause.
5. **Declutter `quickPick` (L199–209):**
   - On desktop, show the green `playButton` only when `model.queueId == list.id` (all 6 visible at once is too loud, and there is no `groupHover`).
   - On compact width, add `pr(8.px)` and use `size(13.px); maxLines(2)` so playlist names do not clip harshly against the edge.
6. **Balance `playerBar` (L423–467):**
   - In the left section, replace `flex1()` on the title/artist column with `maxW(220.px)` (or put `spacer()` *after* the heart button) so the heart sits next to the track info instead of crowding `1:23`.
7. **`playlistPage`, `tableHeader` & `trackRow` (L275–395):**
   - Mobile header: overlay the back button (`absolute(); left(0.px); top(0.px)`) inside a `relative()` cover row to remove the empty vertical strip above the cover.
   - Make `Shuffle` (L320) interactive (`cursorPointer(); onClick { model.shuffle = !model.shuffle }`) and show it on compact width next to play.
   - Replace manual `borderWidths.copy(...)` in `tableHeader()` (L335) with `borderB(1.px); borderColor(theme.palette.border)`.
   - Add explicit `showCover: Boolean = !numbered` parameter to `trackRow()` (L346). Pass `showCover = false` from mobile `playlistPage` so the same cover is not repeated for every song; keep `true` in `searchPage`.
   - Give `track.title` `weight(FontWeight.Medium)`.
8. **Make search genre tiles interactive (`Browse all`, L241):**
   - Add `cursorPointer()` and `onClick { model.search = name }`.
9. **Elevate `cover()` (`Common.kt`):**
   - Add a `relative(); overflowHidden()` wrapper with a subtle `canvas` motif (1–2 soft translucent circles/diagonals at 10–16% white) and smaller corner-anchored initials for `side >= 100.px` instead of giant centered letters.

**Verification.**
- `./gradlew :examples:apps:desktopTest`
- `./gradlew :examples:desktop:screenshots` — inspect all `music-*.png` files.

---

### DR6 · Clock alignment to `LOOK.md` & shared helpers

- [x] Done. Items 1 and 2 landed with DR2 part 2; the tab bar is the components'
  `navigationBar` since the audit, so its height is that component's.

**Branch.** `fix/clock-look-alignment` (base: `origin/feat/w1-clock`, after DR2)
**Depends on.** DR2

**Goal.** Align `ClockView` with `LOOK.md`, remove the cross-app import from `phone`, and share
the tabular-width `digits()` helper.

**Target files (`origin/feat/w1-clock`).**
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/clock/ClockView.kt`
- `examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/Common.kt`

**Changes.**
1. Switch `drop` import from `dev.kpui.examples.apps.phone.drop` to `dev.kpui.examples.apps.drop`.
2. Switch `clockThemes()` to `kpuiThemes(...)` (fixes `#2E8B57` contrast across `settingRow` values, active time chips, and `Start`/`Resume` buttons).
3. Match `LOOK.md` chrome: `header()` `h(60.px)`, title `24.px` / `FontWeight.Medium`, `tabBar` `h(56.px)`.
4. Move `digits()` (fixed-width character boxes for non-tabular figures) into `Common.kt` so Timer, Stopwatch, Call duration, and Calculator can reuse it.
5. Make disabled `bigButton` match DR1's neutral disabled look instead of plain `opacity(0.5f)`.

**Verification.**
- `./gradlew :examples:apps:desktopTest --tests '*Clock*'`

---

### DR7 · Showcase Gallery layout & polish

- [x] Done. The cards go into up to four columns, each into the one that is shortest so far by
  measured heights; `Screenshots.kt` finds what it clicks by text, so it needed no change.

**Branch.** `fix/gallery-layout-and-polish`
**Depends on.** DR1

**Goal.** Fix layout imbalance, counter jumping, unlabeled progress bar, and minor polish items in
`examples/gallery/src/commonMain/kotlin/dev/kpui/examples/gallery/GalleryView.kt`.

**Changes.**
1. **`CounterView`:** Make `−` and `+` square (`size(32.px); p(0)`) and give the count `minW(40.px); textCenter()` so `-2` never shifts the `+` button.
2. **Card balance:** Replace the jagged `wrap(); itemsStart()` grid on wide windows with balanced columns/rows (preserving single-column wrapping at 390 px). Update hardcoded `(827f, 132f)` click coordinates in `Screenshots.kt` if `Inputs` moves.
3. **Header:** Replace manual `borderWidths.copy(...)` with `borderB(1.px); borderColor(theme.palette.border)`. Clarify `"${todos.remaining} open"` to `"1 task open"` / `"${n} tasks open"`.
4. **Theme section:** Turn `System | Light | Dark` into a single segmented control; give selected accent swatches a double-ring indicator (`size(28.px)` outer border around `size(20.px)` color circle).
5. **Inputs section:** Place or label `progressBar(volume)` explicitly (`Progress` + right-aligned `%`) so it is not mistaken for the `Steps` slider directly above it. Right-align (`textEnd()`) slider readouts (`40%`, `3`).
6. **To-dos:** Add an empty state (`"All done — add a task above."`); mute the `×` delete button (`textColor(theme.palette.textMuted)`) and tint it `danger` on hover.
7. **Virtual list:** Add `overflowHidden()` so striped rows stay clipped to rounded corners while scrolling.
8. **Text section:** Trim the font-fallback demo line slightly so `🎉.` does not wrap onto a line by itself.

**Verification.**
- `./gradlew :examples:desktop:screenshots` — inspect all `gallery-*.png` files.

---

### DR8 · Desktop launcher hub & missing screenshots

- [x] Done, but for item 1: `--app=launcher` / `runLauncher` is already the kpui home-screen
  launcher, and every example app has its own `run…` task, so a second launcher under that
  name was left out. Item 2 does not apply (there is no global theme manager). The new
  screenshots are `gallery-pills`, `chat-search`, `music-search`, `music-phone-search` and
  `music-phone-library`; `launcher-home` and `launcher-home-light` already covered the launcher.

**Branch.** `feat/desktop-launcher-and-shots`
**Depends on.** DR4, DR5

**Goal.** Add an optional visual showcase launcher (`--app=launcher` / Gradle task `runLauncher`)
and cover currently unscreenshotted app states.

**Changes.**
1. Add `LauncherView` (`960×640`) in `examples/desktop` with a theme-mode segmented control and equal-height cards for the example apps, registered under `--app=launcher` / `runLauncher` in `examples/desktop/build.gradle.kts`.
2. Explicitly set `ThemeManager.mode = ThemeMode.System` in the default branch of desktop `Main.kt` if still using global themes.
3. Add missing screenshots in `Screenshots.kt`: `gallery-pills`, `music-search`, `music-phone-search`, `music-phone-library`, `chat-search`, and `launcher-light` / `launcher-dark` (resetting any global theme state at the end).

**Verification.**
- `./gradlew :examples:desktop:screenshots`
- Inspect every newly generated PNG in `screenshots/`.

---

## Android Launcher Hygiene (Verify on `origin/main`)

Checked on 2026-12-20 (`feat/desktop-launcher-and-shots`): 22 of the 26 activities lacked
`fontScale`; all have it now (KpuiView applies a new font size itself). There were no
`themes.xml`; `Theme.Kpui` now gives the window the apps' light or dark colour (by
`values-night`) until kpui's first frame, and the music player, always dark, takes
`Theme.Kpui.Dark`.

The earlier local `main` (`930d959`) lacked adaptive launcher icons and `fontScale` in
`configChanges` for `ChatActivity`/`MusicActivity`. **`origin/main` already adds adaptive icons
for all apps** (`ic_*_background.xml` / `ic_*_foreground.xml`). Before closing out this roadmap,
verify on `origin/main`:
- Every `<activity>` in `examples/android/src/main/AndroidManifest.xml` includes `fontScale` in
  `android:configChanges`.
- `res/values/themes.xml` and `res/values-night/themes.xml` prevent white startup flashes for
  dark-mode activities (especially `MusicActivity`).

## After the roadmap

- [x] `fix/design-polish-round-2`: Files, Notes and Settings have the default apps' header
  (60 px, 24 px Medium); the log viewer's and the database tool's bars are 60 px with their
  file name in Medium; the last hand-written drop corners (navigation items, the clock's time
  picker, the phone's search fields, the log's filter) use `drop()`; titles of 15 px and up
  in Photos, Messages, the database tool and the access pages are Medium instead of SemiBold,
  as `LOOK.md` asks. Music, Chat and the launcher keep their own bold type on purpose: they
  follow the apps they are modelled on.
- [x] Same branch: the maps' place card, search results and zoom buttons and the messages'
  info cards (chat mode, backup progress and result, the RCS note) take the drop shape;
  pictures, search pills and bubbles stay round.
- [x] Same branch: the photo editor's "Save copy" is neutral while there is nothing to save,
  instead of a faded accent.
