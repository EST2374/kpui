# Roadmap

kpui was pitched with five advantages over Compose Multiplatform Desktop: an explicit state model,
a specialised GPU render pipeline, a Kotlin/Native target, no Compose runtime overhead and
Tailwind-like fluent styling. This document records how much of that exists today and breaks the
rest into milestones that a contributor or a coding agent can take one at a time.

The roadmap ends in a flagship application: a code editor in the style of an IntelliJ-like IDE
on the desktop, with a counterpart for Android phones from the same model and views
([track E](#capstone--kpui-editor-track-e)). It is the end-to-end test of every milestone, in
the same way that Zed is the reason GPUI exists. The [input track](#input-track-independent)
closes the gaps between today's text fields and an editor.

Status as of 2026-12. Update the status table and the milestone checkboxes when a milestone lands.
Designs live here; who works on an item, its discussion and its progress live in its GitHub
issue, linked next to the item.

## Where we are

| Promise | Status | Evidence |
| --- | --- | --- |
| Explicit state model | **Mostly.** `Entity`, observers, `emit`/`subscribe` and entity-scoped coroutines exist. `notify()` is the explicit form; `state` properties call it on every assignment, so most updates stay implicit. A change renders the views that depend on the entity, in the windows that show them (M1), and no others: views around a changed view are laid out again without rendering (M2). A parent hands data to child views through keyed `child(key, create) { }` blocks, and `Kpui.staleReadCheck` reports a `render` that read anything but state (D1). `Kpui.invalidate()` remains for global changes. | [Entity.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Entity.kt) (`notify`, `StateProperty`, `Kpui.invalidate`), [ViewCache.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/ViewCache.kt) |
| Specialised GPU pipeline | **Done on Linux, Windows and in the browser** (M5, M5b, M10). `Scene` is a flat display list and `SceneRenderer` is replaceable. On the desktop a text is glyph runs, ids and positions that any renderer can draw, shaped by HarfBuzz and laid out in common code (M4); so it is on Android from version 12 on, while older versions keep an opaque `StaticLayout`. `kpui-gpu` batches a scene into instances of a few kinds, with a glyph atlas that holds the masks of paths too, and `kpui-wgpu` draws them with WebGPU: in windows with `KPUI_RENDERER=gpu` and in the benchmarks, where a `textHeavy` frame takes 7.0 ms instead of 40.2 with Skia's CPU rasteriser. The gallery matches Skia's in light, dark and at phone width. Skia stays the default and the reference; Android draws with `android.graphics`. Windows on Windows draw with WebGPU too (M5b, 2026-12-18), and the browser with WebGPU or, without it, WebGL 2 (M10); macOS is deferred. | [Scene.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Scene.kt), [SceneBatcher.kt](../kpui-gpu/src/commonMain/kotlin/dev/kpui/gpu/SceneBatcher.kt), [WgpuRenderer.kt](../kpui-wgpu/src/main/kotlin/dev/kpui/wgpu/WgpuRenderer.kt), [ARCHITECTURE.md](ARCHITECTURE.md) ("The GPU renderer") |
| Kotlin/Native target | **On Linux** (M6, parts 1 to 5). `kpui-core`, `kpui-components` and `kpui-gpu` compile for `linuxX64`, `linuxArm64`, `mingwX64`, `macosArm64` and `macosX64`, with their shared code in `desktopNativeMain`; the common tests run on `linuxX64`, and on `linuxArm64` under qemu (M11, part 1). `Entity.launch` runs on `Kpui.uiDispatcher`, which a host provides. On Linux, `kpui-native` brings text (HarfBuzz, FreeType, fontconfig, ICU), draws the gallery offscreen to match the JVM's screenshots, and hosts windows with SDL3 (`examples/native`, a 3.0 MB program then, 6.2 MB on 2026-12-31). Native windows draw with the GPU renderer through wgpu-native (part 4: a gallery frame in 3.0 ms), and the gallery started in 198 ms with 97 MB against the JVM's 1.1 s and 211 MB (part 5); on 2026-12-31 it is 247 ms and 105 MB against 1.8 s and 235 MB, the JVM's time being that of the desktop example with every app on its class path ([PERFORMANCE.md](PERFORMANCE.md), "The state on 2026-12-31"). Per frame it is on par with the JVM drawing with WebGPU: 0.65× to 1.12× its time in the M0 scenarios (M9, [PERFORMANCE.md](PERFORMANCE.md)). Part 6 has the native gallery running on Windows when it is built there; macOS is deferred. The JVM desktop host is AWT + Skiko `SkiaLayer`. | [kpui-core/build.gradle.kts](../kpui-core/build.gradle.kts), [Entity.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Entity.kt) (`Kpui.uiDispatcher`), [desktopNativeMain](../kpui-core/src/desktopNativeMain/kotlin/dev/kpui), [kpui-native](../kpui-native/src/nativeMain/kotlin/dev/kpui/native) |
| No Compose runtime overhead | **True, with a different cost.** There is no compiler plugin, slot table or `remember`. Unchanged views are skipped as a whole since M1: their elements, layout and draw operations are kept. Since M2 a view renders only when its state changed; hover, scrolling, focus and animations lay out and paint the elements it has, and steady frames allocate a few kilobytes. The unit of rendering is still the view: one whose state changes builds all of its elements again. Since V1 a frame visits only the views on the way to a change, and paints around it, so one changed row of 10 000 costs about what one row costs. Measured against Compose Desktop drawing the same views (P1): 37× faster scrolling a tree of 10 000 rows, a third of its latency scrolling a lazy list, a tie in the text-heavy editor, where Compose allocates less. | [ARCHITECTURE.md](ARCHITECTURE.md) ("View caching", "What a frame allocates"), [benchmarks/README.md](../benchmarks/README.md), [PERFORMANCE.md](PERFORMANCE.md) ("kpui against Compose") |
| Tailwind-like fluent styling | **Done**, as a lambda DSL (`div { flex(); gap(8.px) }`) and as GPUI-style chains (`div().flex().gap(2)`), which make the same elements and can be mixed (M3). Whole numbers are steps of the theme's spacing unit. | [Styled.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Styled.kt), [Spacing.kt](../kpui-components/src/commonMain/kotlin/dev/kpui/Spacing.kt), [ARCHITECTURE.md](ARCHITECTURE.md) ("Blocks and chains") |

Further gaps that the advantages depend on: input methods compose in place on the desktop
and on Android (M7, parts 1 and 2), but not yet natively on Windows or macOS; screen
readers on Android and on Linux, native and on the JVM (M8, parts 1 and 2), but not yet checked
on Windows, on macOS or, with a real screen reader, in the browser.

## What comes next

[ASSESSMENT.md](ASSESSMENT.md) (2026-11) weighs kpui against Compose and GPUI and ends in this
order. Pick the first open item whose dependencies have landed; items on the same line can run
in parallel on branches of their own.

1. **Credibility and the editor's foundation (P0), done.** P1 Compose twin and latency;
   A1 typed actions and key contexts; I3 popovers; V1 skipping unchanged child views;
   V2 lists with rows of any height.
2. **Compose's comfort without its runtime (P1), done.** D1 reactive props and stale-read check;
   D2 window size as state; D3 theme per window or subtree; D4 test lookup and virtual clock;
   D5 inspector overlay; D6 one import, `center()` makes flex; A2 menus and command palette.
3. **Platforms (P2).** M8 accessibility (Android, Linux native and the JVM window done; Windows
   and macOS unchecked); P2 Maven publishing and API
   stability (done, 0.1.0 is out); M10 the web target (done:
   common code, text, the host with WebGPU and the live gallery on the project's site, checked
   in Chrome and Firefox; since 2026-12-19 a browser without WebGPU draws with WebGL 2); M11 Linux
   on ARM64, which takes the native build to Linux phones and small boards (added 2026-12-04).
4. Then the editor track (E0 onwards), which needs most of the above, and the remaining layout
   and input items.
5. **Last, once everything above is done (added 2026-12-09).** Three things that frameworks of
   this kind usually have and kpui left out until then: a component set on par with Compose's
   Material (chips, sheets, snackbars, date pickers and the like, in kpui's own look); a
   navigation library (routes, a back stack, arguments between screens), shaped by what the
   example apps and the editor ended up needing; and further renderer back ends beyond Skia,
   Android's canvas and WebGPU.
   Started 2026-12-18 with the navigation library: `Nav` and `navHost`, which the example apps
   had grown since U4 ([APPS-ROADMAP.md](APPS-ROADMAP.md)), are public API of
   `kpui-components` (`Navigation.kt`, `NavTest`, the guide's "Screens and back"). A screen
   below the top keeps its element state (FEEDBACK.md of the apps, 32): a `hidden()` element
   holds the state of what is inside it. The stack and where the screens were scrolled to
   survive an Android activity's recreation and the process ending in the background (issue
   #28, done 2026-12-19): `SavedState`, `Window.saveState`/`restoreState`/`keepState`,
   `Nav.saver`, and `KpuiView` saving with the activity's views; the example apps keep their
   screens. Left for it: whatever the editor's phone shell and the messenger ask of it.
   The component set includes motion (added 2026-12-19): popups move in and out instead of
   appearing and vanishing, I3b below and [LOOK.md](LOOK.md) ("Motion").
   The first further renderer back end is WebGL 2 in the browser (2026-12-19, under M10):
   the GPU renderer's shaders exist in GLSL ES 3.00 since, which OpenGL ES 3 on Android and on
   the native desktop reads too.
   The component set followed on 2026-12-19 with `snackbar`, `iconButton`, `chip`, the
   bottom `navigationBar` and the `timePicker`, which the example apps had each built by hand.
   The date picker followed on 2026-12-20: `datePicker`, a month's days in a grid, with
   `CalendarDate` for the days it counts (Gregorian arithmetic in common code, which
   FEEDBACK.md of the apps, "Everyday apps" 9, asked for; the local day of a time still needs
   the host's time zone) and `DateNames` for its words. `DatePickerTest`, the guide's sample
   on the components page "Sliders".
   Then the `segmentedButton`, one choice out of a few as segments of one bar, as the weather
   app's units had it by hand: `SegmentedButtonTest`, the components page "Selection".
   And `select`, one choice out of a list in a field that opens a menu, whose menu opens on
   the chosen option (a popover now moves focus to an element marked `autoFocus()` in it):
   `SelectTest`, the components page "Selection".
   And `progressCircle`, progress as a ring or an arc that turns while the time is unknown,
   which the weather and messages apps say in words ("Fetching the weather..."); a canvas
   that moves by itself has `frameTimeNanos` and `nextFrame()` for it. `ProgressCircleTest`,
   the components page "Slider and progress".
   And `badge`, a count or a dot on an icon or a navigation item; a button reads the label
   of what only shows in it (a badge's "3 unread") as part of its own. `BadgeTest`, the
   components page "Selection".
   And `searchField`, a rounded field with a glass and a button that clears it, Escape and
   Enter, which the launcher, files and maps apps each built on `textField`:
   `SearchFieldTest`, the components page "Text field".
   And `topBar`, the bar at a screen's top with a back button, a title, a subtitle and the
   screen's actions, which the messages app had copied five times (FEEDBACK.md of the apps,
   162): `TopBarTest`, the components page "Navigation and drawer".
6. **The apps on everyday phones (added 2026-12-09).** Once the launcher and the apps are
   ready for people outside the project: track X below. They can be installed from F-Droid,
   they replace Samsung's and Google's apps one by one, and someone moving from WhatsApp to
   the messenger loses none of their contacts. From there on the apps also aim at privacy
   (added 2026-12-14): as little data as possible to Samsung and Google, the rest to EU or
   self-hosted services, as far as a stock phone allows (X4 to X6).
7. **Phones without Google, and Linux phones (added 2026-12-27).** The same apps on Android
   without Google's services (X6) and on Linux phones (M11). In this order: the small repairs
   named in both items and a check on a phone with GrapheneOS or /e/OS; then FuriOS as the
   first Linux phone, since it is a Debian with Phosh; Ubuntu Touch and Sailfish OS last. The
   repairs need no phone and can start at any time, the abort without Vulkan (M11, part 2)
   first, because a Linux computer can meet it too.

Deferred again by the maintainer on 2026-12-04: macOS and Windows (M5b, M6 part 6). Until a Mac
and a Windows machine are part of the work, the builds leave out their targets, which slowed
every build without anything running there; `-Pkpui.allNativeTargets` brings them back, and
releases pass it. Between releases a nightly workflow runs the JVM tests and the native tests on
GitHub's Windows and macOS runners ([WINDOWS-MACOS.md](WINDOWS-MACOS.md)).

The launcher example has a roadmap of its own, [LAUNCHER-ROADMAP.md](LAUNCHER-ROADMAP.md):
pages, drag and drop, folders, widgets and more, each a test of kpui on a real app. Most of it
waits on I4; it adds framework items K1 (drag and drop) to K4 (haptics).

The chat example has one too, [MESSENGER-ROADMAP.md](MESSENGER-ROADMAP.md): a real messenger on
Matrix, independent of any single company. It needs I1, M7's Android part, V2 and A2, and adds
K5 (picking files), K6 (notifications) and K7 (secrets).

The phone's everyday apps follow in [APPS-ROADMAP.md](APPS-ROADMAP.md): a gallery first, then
SMS, then the phone app, each with the Android roles it needs and acceptance on a Galaxy S24.
Besides I1, I4 and M7's Android part, it adds K8 (loading images) to K13 (a window over the lock
screen), and K15 (a view in an input method's window) for its own keyboard (W10).
Its settings app (W9) gets [SETTINGS-ROADMAP.md](SETTINGS-ROADMAP.md): which of the phone's
settings kpui can change itself, with which permission, instead of opening Samsung's.

For later (noted 2026-12-08), first part in (2026-12-18, the maintainer's wish from the S24):
a universal feedback button that every kpui app (the launcher,
the messenger, the everyday apps, the gallery) can include in one line. Users write wishes,
criticism or bug reports into it, and the text reaches the maintainer together with the app,
its version and the platform, so the work can follow what people actually ask for.
The first part is `FeedbackButton` in `examples/apps` (`Feedback.kt`), in the bar of each of
the example apps (the launcher's in its settings): a form (wish, bug or feedback, the
text, whether the app, kpui's version and the platform go along) that opens a new issue of the
project in the browser, filled in and labelled `feedback`, for the sender to look over and send.
GitHub mails the maintainer each new issue, so one press makes both; the app holds no token and
sends nothing itself.
The second part (2026-12-22, the maintainer's decision: "both, the service as soon as it
runs") is for the people without an account on GitHub, who are most of the apps' users. The
form's main button now needs no account: where a build names the project's feedback service
(`Feedback.server`) the app sends the report itself and says that it arrived; without one, or
when the service does not answer, the report opens as a filled-in mail to the project's
mailbox in the sender's mail app; and where no mail app takes it, the form shows the address
and copies the text. The issue on GitHub stays as a line under the form. Nothing leaves the
device that the sender has not seen. What a sender sees, where the reports arrive, what a build
sets and the service's whole contract are in [USER-FEEDBACK.md](USER-FEEDBACK.md).
Left: the service itself (kpui-backend; until it runs no build names one and the reports go by
mail), and a screenshot of the window. `FeedbackTest`, screenshots `feedback-form` and
`feedback-service`.

Also for later (noted 2026-12-08): languages. Today every text of the apps is English and
written into the code. kpui needs a way to keep an app's texts per language (English, German,
Spanish and more) with plural forms, to format dates and numbers by locale, to follow the
system's language and switch at run time without restarting, and to mirror layouts for
right-to-left languages (their text is already shaped and edited correctly). Open: which file
format the translations use, and how missing texts fall back to English.

Step 5 has begun, but its rule stays: a component or a navigation helper is added when an app
needs it, not to have every one that Compose's Material has.

## Rules for working on a milestone

- One milestone per branch (`feat/m1-view-caching`, ...). Split a milestone into several branches
  if it gets large; never merge two milestones into one branch.
- Respect "Depends on". A milestone may start before its dependencies land only if the work it
  needs from them is stubbed behind an interface.
- [AGENTS.md](../AGENTS.md) applies in full: tests for every behaviour change, look at the
  screenshots, local commits only.
- Performance milestones (M1, M2, M5, M6, M9) report the M0 benchmark before and after in the
  PR description. A change that makes a benchmark worse needs a stated reason.
- Each new dependency needs a reason in the PR, as AGENTS.md requires. Candidates named in this
  document are suggestions, not decisions; the milestone lists what has to be decided.
- `commonMain` stays free of platform types. From M6 on it must also compile for Kotlin/Native,
  so no `java.*`, no `@JvmStatic`-only APIs and no reflection beyond `KClass.isInstance`.

## Dependency graph

![Dependency graph: M0 to M2 and M4 to M6 lead to M9; M6 leads to M11, M7, M8 and, with M4 and M5, to M10; the input, actions, view cost and developer tracks; the editor stages E0 to E4 and the phone lane EM1 to EM4](images/diagrams/roadmap-dependencies.svg)

<details>
<summary>The same graph as text</summary>

```
M0 benchmark ─► M1 view caching ─► M2 allocation diet ─────────────┐
                                                                    ▼
M4 text pipeline ─► M5 GPU renderer ─► M6 Kotlin/Native desktop ─► M9 K/N performance
                         │                  │
                         └─► M5b GPU on macOS and Windows (Windows done, macOS deferred)
                                            │
                                            ├─► M11 Linux on ARM64 (part 3, phones, + I4)
                                            │
M3 fluent styling (independent)             ├─► M7 IME (JVM + Android parts can start now)
Layout track L1–L3 (independent)            └─► M8 accessibility (Android part can start now)

Input track: I1 multi-line input, I2 scroll into view, I3 popovers, I4 touch gestures
             (independent), I5 touch selection (needs I3, I4)

Actions track:     A1 typed actions and key contexts ─► A2 menus and command palette (+ I3)
View cost track:   V1 skip unchanged child views (needs M1, M2); V2 variable-height list (+ V1 helpful)
DX track:          D1 reactive props, D2 window size, D3 scoped themes, D4 test lookup and clock,
                   D5 inspector (+ D4's lookup), D6 one import and flex-making center() (all independent)
Product track:     P1 Compose twin and latency (needs M0); P2 Maven publishing (independent)
Web:               M10 Kotlin/Wasm in the browser (needs M4, M5 and M6 part 1, all landed)

Editor track (capstone), shared stages, then a desktop and a phone lane:
M1, M4 ─► E0 core and viewer ─► E1 editing core ─┬─► E2 IDE shell ─► E3 language ─► E4 native
           ▲ I4 (Android), V2     ▲ I1, M7 (JVM)  │     ▲ I2, I3, A1, A2                ▲ M5, M6, M8
                                                  │
                                                  └─► EM1 touch editing ─► EM2 phone shell ─┬─► EM3 offline (+ E3's choice)
                                                        ▲ I2, I4, I5,          ▲ I3         └─► EM4 remote (+ E3)
                                                          M7 (Android)
```

</details>

The picture is drawn by `docs/diagrams/diagrams.py` (`python3 docs/diagrams/diagrams.py`);
change it there and in the text above together.

## Milestones

### M0 · Benchmark harness

- [x] Done (the optional Compose twin followed in P1)

**Goal.** Reproducible numbers for frame cost, so every later claim ("faster than Compose", "K/N
is fine") is measured instead of assumed.

**Design.**
- New module `benchmarks/` (KMP, `desktop` target first; a native target is added in M6).
- Scenarios, each driven through `HeadlessWindow` (desktop) or the window abstraction of later
  targets:
  1. `bigList`: 10 000 rows of text with hover styles, first frame and steady-state frame.
  2. `smallChange`: same tree, one `state` assignment in a leaf view, then one frame.
  3. `textHeavy`: an editor-like view, 200 visible lines × 120 columns, scrolling by one line per
     frame.
  4. `idle`: no change; must produce no frame.
- Measure per scenario: median and p95 frame time split into render / layout / paint / replay,
  bytes allocated per frame (JVM: `com.sun.management.ThreadMXBean.getThreadAllocatedBytes`),
  number of `DrawOp`s.
- Expose phase timings from `Window.draw` through an optional `FrameStats` callback (internal
  API, zero cost when unset).
- Output JSON to `benchmarks/build/results/*.json` plus a short table on stdout.
- Gradle task `./gradlew :benchmarks:run`. Not part of `verify` (too slow), but must compile in
  `verify`.

**Files.** New `benchmarks/`, [Window.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Window.kt)
(`FrameStats` hook), `settings.gradle.kts`.

**Acceptance.** All four scenarios run headless on CI hardware in under two minutes; results are
stable within ±10 % across three runs; `idle` reports zero frames.

**Optional.** A Compose Desktop twin of `bigList` and `smallChange` in a separate, non-default
module, for the comparison the project is pitched on. It adds Compose as a dependency of that
module only.

**As built.** See [benchmarks/README.md](../benchmarks/README.md) for the scenarios and columns.
Decisions the design left open: the rows of `bigList` are views of their own and the list is
not virtualised; its steady state is scrolling by one row per frame under a resting pointer,
because an unchanged frame would measure nothing once M1 caches views; `Window.onFrameStats` is
public behind the opt-in annotation `@InternalKpuiApi`, since the harness is a module of its
own; `./gradlew verify` runs every scenario briefly as a test.

### M1 · Per-view dirty tracking and view caching

- [x] Done · Depends on: M0

**Goal.** A state change costs work proportional to the views it affects, not to the whole
window. This is what GPUI does with `cx.notify()` plus cached views, and what makes the "no
Compose runtime" argument hold up.

**Design.**
- Each `View` gets a dirty flag and a generation counter. `notifyChanged()` marks the entity's
  views dirty and requests frames only from windows that painted one of them in the last frame.
  Windows record the set of views they painted. `Kpui.invalidate()` stays for global changes
  (theme, appearance) and still redraws everything.
- Add `fun notify()` on `Entity` as the explicit form (GPUI naming). `notifyChanged()` stays as
  a deprecated alias for one release; `state` keeps notifying automatically.
- `ViewElement` caches, per `ElementId`: the rendered element subtree, its `LayoutNode` subtree,
  the slice of `Scene` ops it emitted (relative to its origin) and its hitboxes. A clean view
  whose available size and inherited text style are unchanged reuses all of it; its ops are
  copied into the new scene with an offset.
- A view is also dirty if a parent passes it different constructor input. Since views are
  long-lived instances, that is the case only when the parent mutates it; document that props
  belong in `state` properties.
- Interaction styles (`hover`, `active`, `focus`) of a cached subtree must still update: a
  hover change marks the views that own the affected hitboxes dirty.
- Opt-out: `View.cacheable = false` for views that read external mutable data.

**Files.** [Entity.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Entity.kt),
[Element.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Element.kt) (`ViewElement`),
[Window.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Window.kt), [ARCHITECTURE.md](ARCHITECTURE.md)
(State and Frame sections).

**Acceptance.** `smallChange` frame time and allocations drop by at least 10× against M0; all
existing tests pass unchanged; screenshots identical.

**Tests.** `WindowTest`: a change in view A does not call `render()` of sibling view B; hover on
an element inside a cached view updates its style; a second window without the changed view
gets no frame request.

**As built.** See "View caching" in [ARCHITECTURE.md](ARCHITECTURE.md). Against M0 on the same
machine, `smallChange` went from 100.9 ms and 46.6 MB per frame to about 8.1 ms and 2.5 MB
(12× and 19×), `bigList / steady` from 111.0 ms and 46.6 MB to about 12.5 ms and 4.2 MB. The
first frame of `bigList` allocates about 5 % more, for the caches it builds; its time and
`textHeavy` are unchanged. What remains of a `smallChange` frame is the list walking its
10 000 unchanged rows (fetching each from memory is the cost) and drawing the 21 visible ones.
Decisions the design left open or that turned out differently:

- The generation counter is a version object that `notify()` replaces, compared by identity.
  A counter incremented from two threads can miss a change; this cannot.
- "The entity's views" of a model are found by tracking: reading a `state` property while a
  view renders or paints makes the view depend on the property's owner. Without that, either
  every model change would render everything, or views would have to subscribe by hand, which
  AGENTS.md rules out.
- A dirty view makes its ancestors render too, as in GPUI; siblings and their subtrees are
  reused. (M2 changed this: the ancestors are laid out again without rendering.) Cleanliness
  is checked top-down with the versions, so `notify()` needs no lock and no knowledge of the
  tree.
- A view with `cacheable = false` renders in every frame, and its window is asked for a frame
  on every `notify()` of any entity. That is the behaviour of all views before M1.
- `Window.requestFrame()` no longer renders anything again by itself. `Window.refresh()` does,
  for the whole window, and `Window.invalidate(id)` for the view around one element.
- A new window size or scale renders everything again; only a view whose own box changes is
  laid out and painted again without rendering.
- Cached views outside the clip are left out of the scene. Without this the renderer spends
  30 ms replaying 30 000 operations nobody sees and the acceptance criterion is out of reach.
  Views that are painted (not reused) are not culled yet.
- `Window.snap` got a small bias, see ARCHITECTURE.md. A test compares the pixels of frames
  built from caches with frames rendered in full; the gallery screenshots did not change.
- Two tests asserted that every frame renders every view (`WindowTest`'s frame statistics
  test, `BenchmarksTest` for `bigList / steady`). They now assert what caching does, so
  "all existing tests pass unchanged" holds for all others.

A review after the merge found, and a follow-up fixed: pictures of views taken while views
inside them were culled (now marked partial, see ARCHITECTURE.md); a cap on kept measurements
that emptied a node's cache in the middle of a pass and made deep layouts exponential; the
same view twice under one element sharing one layout node; and caches holding on to replaced
caches of their ancestors.

Left for M2: `Layout` still makes an `Item` per child and reads each child's style, moved
hitboxes and draw operations are new objects, and the text cache forgets layouts of views that
were reused for more than two frames.

### M2 · Allocation diet

- [x] Done · Depends on: M1

**Goal.** Steady-state frames that allocate close to nothing, which matters on the JVM and is
essential on Kotlin/Native (see [Performance expectations](#performance-expectations)).

**Design.**
- `Scene` stores ops in a flat, reusable buffer (struct-of-arrays: a `FloatArray` for geometry,
  an `IntArray` for op kinds, colours and indices, a small object list for layouts, paths and
  images) instead of one object per `DrawOp`. Keep a read API that renderers iterate without
  allocating.
- `LayoutNode`s and resolved `Style`s are pooled per window and recycled at frame end. Layout
  results of clean subtrees (M1) are reused, not recomputed.
- Hitboxes go into a reusable array as well.
- Avoid boxing in hot paths (`Px`, `Point`, `Rect` as value classes or primitive pairs).

**Files.** [Scene.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Scene.kt), both renderers,
[Layout.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Layout.kt),
[Window.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Window.kt).

**Acceptance.** `textHeavy` and `bigList` steady-state allocations drop by at least 5× against
M1; no frame-time regression.

**As built.** See "What a frame allocates" and "Scene and renderers" in
[ARCHITECTURE.md](ARCHITECTURE.md). Measured against M1 with its review fixes, on the same
machine, runs of the two alternating:

| Measurement | M1 | M2 |
| --- | --- | --- |
| `bigList / steady` | 4162 kB, 12.6–16.4 ms | 2.1 kB, 10.8–15.4 ms |
| `smallChange / frame` | 2488 kB, 12.3–14.2 ms | 4.3 kB, 4.0–4.7 ms |
| `textHeavy / scroll` | 3.4–3.7 MB, 48.2–50.4 ms | 44 kB, 43.2–43.7 ms |
| `bigList / firstFrame` | 61.7 MB, 1.13–1.24 s | 54.7 MB, 1.12–1.15 s |

The time of `bigList / steady` is the same within what it varies by from run to run; nothing
got slower. Of a `textHeavy` frame, 40 ms are Skia's CPU rasteriser drawing 2900 paragraphs,
which this milestone does not touch (M5).

The scene, the hitboxes and layout were done as designed: operations and hitboxes are rows in
kept arrays, renderers read the scene through `SceneVisitor`, and the layout engine works with
NaN for unknown lengths, packed sizes and two stacks for flex items and lines. That brought
`bigList / steady` to 687 kB and `textHeavy` only to 2.3 MB: a scrolled frame still rendered
its view, and 3100 elements with a `Style` each are more than the target allows before
anything is laid out. So the larger part of the result comes from something the design did not
list. Decisions that it left open or that turned out differently:

- **A view renders only when its state changed.** In M1 a stale view (scrolled, hovered,
  focused, animating) rendered again, and so did every view around a changed one. `render`
  cannot see any of those causes, so it returned the same elements. Now the elements are kept
  until the view's own state changes, and are laid out and painted again in between. Each
  element returns the layout node it has if that still fits, so layout only visits the path to
  what changed. `uniformList` keeps the rows that stay in view.
- This changes when `render` runs. A view that reads a plain field of a view it embeds was
  rendered whenever that view changed, by being its ancestor; now it needs `notify()` itself,
  as the contract in ARCHITECTURE.md always said. `Window.invalidate(id)` and `requestFrame()`
  from an element lay out and paint; they no longer render. Custom elements have to stand
  being laid out more than once (`Div.prepare` replaces children instead of adding to them).
- Tests that counted `render()` calls now expect fewer: `WindowTest` for a changed child, a
  hover style and a scroll, `ComponentsTest` for hover in the pixel comparison,
  `BenchmarksTest` for all three scenarios (0, 1 and 0 views rendered). `LayoutTest` reads the
  number of kept measurements from a counter instead of a list. All other tests are unchanged.
- **Layout nodes and styles are not pooled.** A pool has to know when a node is free, and
  cached views hold nodes across frames. Keeping the node with its element makes the same
  allocations disappear without that question. Measurements are still stamped with the pass
  that used them and thinned out only when a later pass first looks at a node.
- **`Px`, `Point` and `Rect` stay what they are.** They are public API, and the JVM has no
  value classes with more than one field. The paths that run per element pass floats instead.
- `DrawOp` remains as the object form of an operation for tests and tools; `Scene.ops` builds
  the objects on request and `Scene.add(op)` still works. A renderer that walks `Scene.ops`
  therefore still draws, but allocates; it should implement `SceneVisitor` as both renderers
  here do.
- **The text cache no longer forgets what kept views show.** Elements hold the layouts they
  use; when their view renders again they hand them back to the cache first. This was listed
  as left over from M1.
- A view that renders again takes over the scene and hitbox arrays of the cache it replaces.
- `BenchmarksTest.steadyFramesAllocateLittle` fails if the two scrolling scenarios allocate
  like before. Bytes per frame are the same on every machine, so this can be a test.

Still open, and not needed for the acceptance: a container looks at every child in every
frame it is laid out in (this is all that is left of `bigList / steady`; a virtualised list
does not have the problem), a painted `Div` makes a rectangle and a point, a restyled one
copies its `Style`, and a first frame allocates nearly as much as before.

### M3 · Fluent styling

- [x] Done · Independent

**Goal.** GPUI-style chaining next to the lambda DSL: `div().flex().gap(2).bg(theme.palette.surface)`.

**Design.**
- Every styling extension in `Styled.kt` returns its receiver (`fun <S : Styled> S.flex(): S`).
  Inside lambda blocks the return value is ignored, so existing code compiles unchanged.
- Builder functions get a no-block overload returning the element, plus `.child(...)` /
  `.children(...)` that return the receiver.
- Spacing scale: `gap(2)` with an `Int` means "2 steps of `theme.metrics.spacingUnit`"
  (default 4 px, Tailwind's scale); `gap(8.px)` stays absolute. Same for padding, margin,
  size and radius.
- Keep `@KpuiDsl` scoping intact; add a test that chained and block forms produce identical
  `Style`s.

**Files.** [Styled.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Styled.kt),
[Elements.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Elements.kt),
`kpui-components` (`Theme.kt` metrics), README examples.

**Acceptance.** Gallery has one section written in chained style that renders identically to its
block-style twin; README shows both forms.

**As built.** See "Blocks and chains" in [ARCHITECTURE.md](ARCHITECTURE.md). The gallery's
counter is the chained section: `CounterView` was rewritten from its block form, and all four
screenshots are the same files, byte for byte, as before. `ComponentsTest` keeps a pair of
views with every component in both forms and compares their pixels; `FluentTest` compares the
styles and trees of the core.

Decisions that the design left open or that turned out differently:

- **The spacing scale is in `kpui-components`, not in `Styled.kt`.** The unit is the theme's
  (`Metrics.spacingUnit`), and kpui-core does not know themes. The overloads are still
  extensions on `Styled`, so they work on elements, in `hover { }` and in style rules. The
  unit is read when the call runs; a theme with another unit redraws everything, as any
  theme change does.
- A whole number where pixels were meant now compiles: `gap(8)` is 32 px. That is the price of
  the scale. On a `Text`, where `size` is the font size, `size(14)` is a compile error.
- **Builders come in pairs, not with a no-block overload.** The block always had a default, so
  `div()` existed. What was missing is a builder that does not add: `img`, `icon`, `canvas`,
  `uniformList`, `spacer`, `textInput` and every component now exist without a receiver as
  well, or a chain at the root of `render()` could not name them.
- **`child` returns the parent, so what the builders call is now `ParentElement.add`**, which
  returns the child. Code that used the result of `child(element)` has to call `add`; inside
  the repository that was the builders and the components.
- **An element that is added a second time moves.** Not in the design, and what makes a chain
  work inside a block: there, `card().child(button("Save"))` adds the button to the block's
  element before `child` sees it. Without the move it would be in the tree twice.
- **The functions of `Div` return `Div`**, not the type they were called on (`onClick`,
  `hover`, `id`, ...). They are members; making them generic would have made them extensions
  that every file has to import. On a `TextInput`, its own functions (`placeholder`,
  `onSubmit`) therefore come first in a chain. The styling functions keep the type.
- `Text.size`/`color`/`weight`, `Icon.stroke`, `Img.fit` and the functions of `TextInput`
  return their element too, and `surface()` takes its block optionally.

Both things left open at first followed on 2026-12-19. A chain takes a condition with
`applyIf(condition) { }` and a value that may be missing with `applyNotNull(value) { }`
(GPUI's `when` and `when_some`; `when` is a keyword in Kotlin). The scale takes parts of a
step as a `Float`, the type every other fraction in the DSL has (`opacity(0.5f)`):
`gap(1.5f)` is Tailwind's `1.5`. A text's `size(1.5f)` is a compile error like its `size(14)`.

### M4 · Platform-neutral text pipeline

- [ ] Done · Independent (prerequisite of M5)

**Goal.** Text that a custom renderer can draw: glyph IDs and positions instead of an opaque
platform paragraph. This is the largest single piece of work behind the "GPU pipeline" promise.

**Design.**
- Split `TextSystem` into three layers in `commonMain`:
  - `FontSystem`: font discovery by family/weight/style, fallback chain per script, font IDs.
  - `TextShaper`: string + style → `ShapedLine`s of glyph runs (`fontId`, `glyphIds: IntArray`,
    `positions: FloatArray`, cluster map for caret and hit-testing). Handles BiDi, line breaking
    (UAX #14), `maxLines`, ellipsis.
  - `GlyphRasterizer`: (`fontId`, `glyphId`, size, subpixel x-offset 0–3, scale) → alpha mask
    (or colour bitmap for emoji).
- `TextLayout` becomes a common class built from `ShapedLine`s; `caretX`/`offsetAt` move to
  common code and gain multi-line support (needed for multi-line input).
- New `DrawOp.Glyphs(fontId, size, color, glyphIds, positions)`. `DrawOp.Text` is removed once
  both renderers draw `Glyphs`.
- Implementations:
  - Desktop JVM: Skia (`Shaper`/`TextBlob`/`Font.getPath` or `Font` raster) as the reference
    implementation, so behaviour and screenshots stay comparable.
  - Android: keep `StaticLayout` for shaping via `TextLayout`-compatible adapter, or move to
    `TextRunShaper` (API 31+) behind a version check.
  - Native (prepared for M6): HarfBuzz for shaping, FreeType for rasterisation, fontconfig on
    Linux, CoreText/DirectWrite for discovery on macOS/Windows; ICU or a small UAX #14 table for
    line breaking.
- `TextLayoutCache` keys stay the same; add a shaped-run cache keyed by (text run, font, size).

**Files.** [Text.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Text.kt),
[TextInput.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/TextInput.kt),
[SkiaTextSystem.kt](../kpui-core/src/desktopMain/kotlin/dev/kpui/desktop/SkiaTextSystem.kt),
[AndroidTextSystem.kt](../kpui-core/src/androidMain/kotlin/dev/kpui/android/AndroidTextSystem.kt),
both renderers.

**Acceptance.** Screenshots match the current ones within anti-aliasing noise (pixel diff
threshold documented in the test); Arabic, Hebrew, CJK and emoji samples in the gallery render
correctly; caret and selection work on mixed-direction text.

**Tests.** Common shaping tests with a fake shaper (layout of runs, line breaking, ellipsis);
desktop tests with the Skia implementation for BiDi and fallback.

**Progress.** The milestone is split, as the rules allow. The first part is built:

- [x] The common model: `FontSystem`, `TextShaper`, `GlyphRun`, and `ShapedTextSystem`, which
  makes a `ShapedTextLayout` of them. A shaped text is kept and laid out again at any width.
- [x] `DrawOp.Glyphs` in the scene, the view cache and the desktop renderer.
- [x] Desktop: `SkiaFonts` and `SkiaTextShaper`; the paragraph module is no longer used.
- [x] The comparison with the old renderer (`SkiaTextTest`), and a Text card in the gallery
  with Hebrew, Arabic, CJK, Greek, Cyrillic and emoji (`gallery-text.png`).
- [x] Android from version 12 (API 31): `AndroidFonts`, `AndroidTextShaper` on
  `TextRunShaper`, and `AndroidSceneRenderer.glyphs` on `Canvas.drawGlyphs`.
- [ ] Android before version 12 keeps `StaticLayout`, because it has no way to ask for glyphs.
  `DrawOp.Text` and the `TextLayout` interface stay for as long as it does: until `minSdk` is
  31, or until those versions get runs that are drawn as strings (`Canvas.drawTextRun`) and
  measured with `Paint.getTextRunAdvances`. That would need a device of such a version to
  test on. ([#19](https://github.com/EST2374/kpui/issues/19))
- [x] `GlyphRasterizer`, with M5's first part: in `kpui-gpu`, drawn by Skia on the desktop
  (`SkiaGlyphRasterizer`). It takes the brightness of the text as well, see M5.
- [x] `TextInput` on mixed-direction text: `TextLayout.selectionBoxes` gives one box per
  stretch of one direction and line, and the field draws each (`gallery-selection.png`). A
  layout of `StaticLayout` (Android before 12) keeps one box from caret to caret.
- [x] The arrow keys move the caret by what is on screen, also through a word that reads right
  to left (`TextLayout.moveCaret`). A `Caret` knows on which side of a change of direction it
  stands (`upstream`), so a click next to a word, typing and Home leave it where it was put.
  Ctrl with an arrow still moves by words through the text; selections stay ranges of the text.

**As built (first part).** See "Text" and "Scene and renderers" in
[ARCHITECTURE.md](ARCHITECTURE.md). What the design left open or what came out differently:

- **The shaper does not make lines.** The design had it handle line breaking, `maxLines` and
  the ellipsis. It shapes a paragraph into runs and names the places where a line may break;
  fitting lines, the order of right-to-left runs (rule L2), alignment, ellipsis and carets are
  common code. So is the choice of fonts: the font system says whether a font has a character
  and which other one does, and common code decides which run comes from which. A platform is
  left with two small interfaces, and the common tests cover the rest with a fake shaper.
- **There is no `ShapedLine` type from the shaper**; a layout has `TextLine`s of `GlyphRun`s.
- **`DrawOp.Glyphs` carries the run**, not five loose fields, and a glyphs operation keeps the
  corner of its text apart from the offset of the run (see ARCHITECTURE.md for why).
- **Lines are made as Skia's paragraphs made them**, so that nothing moves: the gallery
  screenshots are the same pixels as before except for the line through struck-out text,
  which differs by 1 of 255 in its edge pixels (a filled box now, a stroked line before).
  `SkiaTextTest` compares line breaks, sizes, carets and pixels (at most 3 of 255, at scales
  1, 1.5 and 2) for 12 texts in 9 styles.
- Deliberately not the same: an empty text is as tall as a line of its font (a paragraph
  measured some default font, 16 px instead of 19 at 14 px); a word that fits on no line is
  always broken where the line is full (a paragraph measured it without its last character
  and so sometimes moved it down whole, leaving that character on a line of its own); the
  narrowest width of a text is that of its longest word at any width; an underline is a plain
  line and no longer leaves gaps at descenders; an emoji comes from the colour emoji font
  even if a text font has an outline of it.
- `SkiaTextLayout` is gone from the public API; `SkiaTextSystem` still is the desktop's text
  system. `ComponentsTest.emptyTextTakesNoWidth` looks for `DrawOp.Glyphs` now, and an empty
  text draws nothing at all. No other test changed.

Benchmarks, same machine, runs of `main` and the branch alternating (two each):

| Measurement | main | first part of M4 |
| --- | --- | --- |
| `bigList / firstFrame` | 883–903 ms, 55.0 MB | 404–406 ms, 89.9 MB |
| `bigList / steady` | 6.8–8.8 ms, 2088 B | 5.4–7.0 ms, 2120 B |
| `smallChange / frame` | 3.6–3.7 ms, 4376 B | 5.7–6.6 ms, 4376 B |
| `textHeavy / scroll` | 39.3–40.1 ms, 44 kB | 38.3–38.4 ms, 44 kB |

Shaping 20 000 texts takes less than half the time it took to build 20 000 paragraphs. The
first frame allocates more on the JVM's heap: glyph ids, positions and clusters are Kotlin
arrays now where a paragraph kept them in native memory, and Skiko's shaper hands every run
over as an array of point objects. That is also the reason for the one number that got worse.
`smallChange` does nothing with text that it did not do before (a profile shows the time in
the walk over the 10 000 rows, in `layoutContainer` and `ViewElement.paint`). But 90 MB in the
first frame make the collector run during it, where 55 MB did not, and it copies the rows to
new places in another order, after which walking them misses the cache more often. With a
young generation large enough for the first frame (`-Xmn1200m`) the scenario takes the same
time on both: 6.0–6.5 ms on the branch, 6.4–6.5 ms on `main`, run alone. The benchmark's
README already says that these two scenarios depend on where the rows lie.

**As built (Android).** Checked on an emulator (Pixel 8, API 37) against the build before it:
the gallery has the same layout and the same line breaks as with `StaticLayout`, down to where
every box is; text pixels differ at glyph edges. Typing into a field puts the caret where the
glyphs are, inside a ligature too.

- **Fonts are not chosen in common code on Android.** A `Typeface` already stands for the
  font and all its fallbacks, and the system's choice (by locale, for emoji) is better than
  one made from outside. `TextShaper.shape` therefore may return runs in other fonts than it
  was given, and `AndroidFonts.covers` is always true.
- **Clusters are worked out from positions**, since `PositionedGlyphs` has none
  (`clustersFromAdvances`). They are grapheme clusters: an accent belongs to its letter.
- **A line with characters from a fallback font can be taller than its neighbours**, as on
  the desktop: the line takes the tallest of its fonts. `StaticLayout` kept every line at the
  height of the first font. In the gallery this shows in the Text card, which is about 12 px taller.
- Roboto reports an underline without a thickness; the thickness of the strikethrough is used
  for both lines then. Before Android 13 the system does not say when it emboldens or slants
  a font that has no such file; such text is drawn plain there.
- Not tested: Android 12 to 16 (only the API 37 image was at hand), and versions before 12,
  whose code did not change.

**Stretches of a text in their own look (2026-12-19).** The example apps asked for it
(their `FEEDBACK.md`, 84: a reading view made a row of texts for every bold word, and such a
row wraps between its texts, not as a sentence). `Text.span(start, end) { }` and
`text { append("Read "); span("the guide") { bold() } }` give a part of a text its own colour,
weight, slant, family, underline, strikethrough or background; to a text system that is a list
of `StyleRun`s (`TextSystem.layout(text, style, runs, ...)`, with a default that ignores them).
The paragraph is shaped once with the font of every stretch, so it wraps, reorders and cuts off
as one text; `SkiaTextTest` holds widths, lines and pixels against Skia paragraphs with the
same styles. A stretch with `onClick { }` is a link: it takes clicks on its characters on every
line it is on, shows a hand, is a stop for Tab and clicked by Enter, with a focus ring the text
draws, and a screen reader finds it as a button after its text (a `Div` that is only a hitbox
stands for it, ARCHITECTURE.md, "Text"). `TextSpan.hover { }` and `active { }` give a link a
look of its own while the pointer is over it or presses it (2026-12-20): the element that stands
for it asks the window for a layout when that changes, and the text lays itself out again with
the stretch's other look, without its view rendering again. Not done: a `Role.Link` (every
platform's roles would need it); a size or line height per stretch; the text system before Android 12 draws one look (its links take clicks); an
accessibility tree hears the text without its looks. Checked on the JVM with Skia and in the
browser's tests; `AndroidTextShaper` now shapes font by font and was only compiled, and
Kotlin/Native was not compiled here.

**Paragraphs that run right to left (2026-12-20).** A paragraph always started at the left,
whatever it held. `TextStyle.direction` (`textDirection(TextDirection.Rtl)` on any element,
inherited) is the paragraph's own direction: `Rtl` starts lines at the right edge, takes
`textStart()` as the right side, hangs a wrapped line's spaces over the left edge, cuts a line
off at its left end and puts the full stop of a Hebrew sentence where it belongs; `Auto` goes
by the first letter of each paragraph. `TextShaper.shape` got a variant with `rtl`, which the
four shapers pass on to their bidi (ICU, `java.text.Bidi`, bidi-js); lines, carets, selections
and the ellipsis are common code. The spaces a line ends in now take the paragraph's direction
(Unicode's L1) in paragraphs from the left as well, where a line that ended in a Hebrew word
had them on the wrong side of it. `SkiaTextTest` holds lines, widths, positions and pixels
against Skia paragraphs of both directions. A one-line text field keeps such a text at its
right edge. `Rtl` mirrors the boxes as well (2026-12-20): a row fills from the right, start
and end of `justify` and `items` swap sides, a grid's first column is the rightmost, and left
and right swap in paddings, margins, borders, corners and the insets of an absolute child
(`MirroredLayoutTest`; ARCHITECTURE.md, "Layout"; screenshot `gallery-rtl`). Not done: an
event does not say which way its element runs, so the slider, which looks mirrored, still takes
the pointer and the arrow keys from the left; a box that scrolls sideways starts at its left end; a shadow's sideways offset and `translate` are not mirrored; the system's
language does not set the direction yet; `textAlign` has no "left" and "right" that ignore the
direction; the
text system before Android 12 and a `TextSystem` of one's own ignore the direction. Checked on
the JVM with Skia and in the browser's tests; `AndroidTextShaper` was only compiled, and
`HarfBuzzShaper` (Kotlin/Native) could not be compiled here. This settles the first of the
open points below.

Still open, besides the unchecked parts: line breaks and shaping assume no particular
language; and the first frame could allocate less if common simple text took a shorter way
through Skiko than the general one.

**Carets by characters as a reader counts them (2026-12-19).** The caret could stop between a
letter and its combining accent, and inside an emoji wherever the font had no single glyph for
it. `Graphemes` (common code) now says where one character ends: Unicode's extended grapheme
clusters (UAX #29, data of Unicode 17.0 in one table made by
`kpui-core/scripts/grapheme_tables.py`, so no platform's own Unicode version matters). Caret
steps, clicks, selections, Delete, word steps and double clicks, a line broken inside a word
and the ellipsis go by it; Backspace takes a whole emoji but only the last mark of a letter.
Unicode's own test list (GraphemeBreakTest.txt of 16.0, 1,093 lines) was run against it once,
from a copy outside the repository: all agree but one, a joiner between two scissors, which
17.0 no longer counts as pictographs. Not done: the editor of track E steps by its own model
(code points and CRLF, `Document.kt`), the terminal by cells; a screen reader's characters are
still code points (M8); an input method's "delete n characters" counts code points, as Android
defines it. Checked on the JVM with the test shaper and with Skia's fonts; not on Android, on
Kotlin/Native or in a browser, where only the shaper differs.

### M5 · GPU scene renderer

- [x] Done on Linux; macOS and Windows moved to M5b · Depends on: M4 (M2 strongly recommended)

**Goal.** A `SceneRenderer` built for UI: few pipelines, instanced draws, a glyph atlas. One
implementation for all desktop platforms.

**Design.**
- Graphics API: **WebGPU via wgpu-native** (Metal, Vulkan, D3D12 behind one C API). Decide in
  the PR between [wgpu4k](https://github.com/wgpu4k/wgpu4k) (KMP bindings, beta, K/N desktop not
  ready yet) and own bindings (Java FFM on JVM 22+, cinterop on K/N). Record the decision in
  ARCHITECTURE.md.
- Batching: walk the scene once, group consecutive ops of the same kind between clip/layer
  boundaries into instance buffers; one draw call per batch.
- Pipelines (shaders in WGSL, stored in `commonMain` resources):
  - Quads: rounded rectangle via signed distance field, per-side border widths, solid and
    gradient fills.
  - Shadows: analytic Gaussian blur of a rounded rectangle (the approach GPUI uses), no
    offscreen pass.
  - Glyphs: textured quads sampling a glyph atlas (R8 for masks, RGBA8 for colour emoji);
    subpixel positioning via the variants from M4.
  - Images: textured quads with rounded-corner mask; textures cached per `Image`.
  - Paths (`DrawOp.Vector`): CPU tessellation to triangles with 4× MSAA or analytic AA;
    cache tessellations per path and scale.
- Atlas: shelf/skyline packer, multiple pages, eviction of glyphs unused for N frames.
- Clips: rectangular clips via scissor; rounded clips via an SDF test in the fragment shaders
  (clip rect + radii passed per instance); nested clips intersected on the CPU.
- Opacity layers: offscreen texture only when the layer contains overlapping content, otherwise
  multiply alpha into the instances.
- Presentation: the window layer supplies a surface (`WindowHost.createSurface()`); vsync via
  the swapchain's present mode.
- Keep the Skia renderer as fallback and as the reference in tests.

**Files.** New `kpui-gpu/` module (KMP, `desktop` target first), `SceneRenderer` contract in
[Scene.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Scene.kt), desktop host to choose the
renderer (`KPUI_RENDERER=gpu|skia`).

**Acceptance.** Gallery screenshots from the GPU renderer match Skia within a documented pixel
threshold in light, dark and phone width; `textHeavy` replay time at least 2× faster than Skia;
no visible regressions in the desktop app on Linux. macOS and Windows moved to M5b.

**Tests.** Offscreen rendering to a texture and pixel comparison with the Skia renderer per
`DrawOp` kind; atlas packer unit tests.

**Progress.** Split into parts, as the rules allow:

- [x] Part 1, without a graphics API: the `kpui-gpu` module with the instance formats, batching
  (`SceneBatcher`), the glyph atlas and its packer, the Skia glyph rasterizer, and
  `CpuRenderer`, which runs the pipelines' math on the CPU and is held against the Skia
  renderer per kind of operation and for the whole gallery.
- [x] Part 2, drawing offscreen: the `kpui-wgpu` module with bindings to wgpu-native through
  Java's FFM, the shaders, `WgpuRenderer` and `OffscreenTarget`. Checked against the CPU
  reference; the text-heavy scene draws 16 times as fast as with Skia.
- [x] Part 3, drawing into a window, on Linux (X11 and XWayland): `DesktopSurface` in the
  desktop host, `KPUI_RENDERER=gpu|skia`, a WebGPU surface on the AWT window, presentation
  in step with the display, resizing. The gallery runs with `KPUI_RENDERER=gpu`.
- macOS and Windows surfaces moved to their own milestone, M5b, deferred by the maintainer
  (2026-11-17). Until then `KPUI_RENDERER=gpu` falls back to Skia there, with a message.
- [x] The benchmarks run on the GPU: `KPUI_RENDERER=gpu ./gradlew :benchmarks:run`, with the
  time spent waiting for the GPU in a column of its own.
- [x] Part 4: paths (the icons) and images, as masks in the atlas and as a fourth kind of
  instance. Nothing in the gallery is left out any more.

**As built (part 1).** See "The GPU renderer" in [ARCHITECTURE.md](ARCHITECTURE.md).

- **Clips travel with each instance** (a box and its corner radii) instead of a scissor per
  draw call, which the design proposed for rectangular clips. A clip then never ends a
  batch, and rounded clips need nothing else. The cost is eight floats per instance.
- **Batching looks back** up to 32 commands instead of joining only consecutive operations of
  one kind: an instance joins the last command of its kind if nothing drawn since overlaps
  it. A command remembers where its instances are as up to eight boxes. With one box the
  gallery took 35 draw calls, with eight it takes 23 for 185 operations.
- **Gradients have up to four stops** in an instance; one with more is sampled at four even
  steps.
- **Glyph tiles depend on the brightness of the text**, in eight steps. Skia corrects a mask
  for how light the text is (light text on dark comes out thinner than dark on light with
  the same coverage); without the steps, grey and white text differed by up to 88 of 255.
- **`CpuRenderer` is in commonMain**, not only in the tests: it is the reference for the
  shaders of part 3 and lets machines without a GPU, CI among them, test the pipelines.
- The threshold of the comparison is in `PipelinesTest`: on average at most 0.3 of 255 per
  channel, more than 8 in at most 1 % of the pixels, nowhere more than 96. Measured: the
  gallery 0.024, 0.06 %, 79; single kinds at most 0.24, 0.65 %, 75. The largest differences
  are at small rounded corners, where Skia rasterises an arc as straight pieces.
- Batching the editor of the benchmarks (19 000 glyphs) takes 2 ms and allocates nothing in
  a frame like the one before (`BatchingCostTest`): two draw calls.
- Found on the way: `Scene.pushLayer` read the array of floats before making room in it, so a
  scene whose first operation was a layer threw, and a layer at the moment the array grew
  lost its opacity. Fixed in `kpui-core`, with a test.

**As built (part 2).** See "kpui-wgpu" in [ARCHITECTURE.md](ARCHITECTURE.md).

- **Own bindings through Java's FFM**, decided for this part over wgpu4k: the only new
  dependency is wgpu-native itself, and the same C header serves Kotlin/Native in M6. The
  bindings cover the 45 functions kpui uses. wgpu-native is fetched from its GitHub release
  for the machine the build runs on, pinned to v29.0.1.1 and checked against the checksum
  GitHub lists; the archives for Linux x86-64, macOS on Apple silicon and Windows x86-64 are
  known to the build.
- **A module of its own on Java 22 or later**: the FFM API is final from 22 on, and kpui's
  other modules, the Android ones among them, stay on 17. `kpui-wgpu` is built with JDK 25
  (`jvmToolchain(25)`, bytecode for 22); CI installs JDK 25 next to 21.
- **Instances in storage buffers**, read by index in the vertex and fragment shaders, rather
  than vertex buffers with attributes: a layout of 13 `vec4`s per quad does not fit the
  attribute limits, and the format stays the one `kpui-gpu` writes, untouched.
- **The shaders are the CPU reference, translated**, and live next to it in `kpui-gpu`
  (`Shaders.WGSL`). The GPU and the CPU agree within 2 of 255 on the test scenes and the
  gallery, and most pixels are the same to the bit.
- **Opacity layers** that overlap are drawn into a texture as large as the frame, one per depth,
  and drawn onto what is below them with their opacity: a pass ends and another begins.
- Measured, the acceptance's 2×: the scene of `textHeavy` at a scale of 2 (2080 × 6400 device
  pixels, 19 281 glyphs) takes 7.6 ms with batching and waiting for the GPU, against 118.7 ms
  for Skia's CPU rasteriser (`ReplayCostTest`, Intel Arc integrated GPU on Vulkan, Linux).
- Not checked yet: macOS and Windows (the code is the same, the binaries are fetched), and CI,
  where the runners have no GPU and Mesa's software Vulkan is installed to stand in for one.
  Where no adapter opens, the tests of `kpui-wgpu` say so and pass.

**As built (part 3).** See "Windows" in [ARCHITECTURE.md](ARCHITECTURE.md).

- **The switch is a service, not a dependency.** `kpui-core` defines `DesktopSurface` and
  `DesktopSurfaceFactory`; `kpui-wgpu` registers its factory in `META-INF/services`. The core
  stays on Java 17 and knows nothing of WebGPU, and an application opts in by putting
  `kpui-wgpu` on its class path. Without `KPUI_RENDERER`, or where the GPU surface cannot
  start, windows draw with Skia.
- **wgpu-native goes into `kpui-wgpu`'s jar** and is unpacked into a temporary directory when
  the first device opens, as Skiko does with Skia. The property `kpui.wgpu.library` still
  overrides it.
- **The desktop example runs on Java 22 or later** (built with JDK 25) and has `kpui-wgpu` on
  its class path, with the JVM options it needs set in `applicationDefaultJvmArgs`.
- **The X11 window is reached through AWT's internals** (`Component.peer`,
  `XBaseWindow.getWindow`), as there is no public API, and drawn into through an X11 connection
  of the surface's own, so that Vulkan never shares AWT's.
- **Frames are drawn on the UI thread**, and presenting in step with the display can hold it
  for up to a frame. A thread of its own for rendering is left for when it shows.
- Checked on Linux with Hyprland (XWayland, Vulkan on an integrated Intel GPU): the gallery in
  a window with `KPUI_RENDERER=gpu` matches the same window drawn with Skia, but for the icons
  (paths, part 4), on average within 0.016 of 255 per channel. One difference is unexplained:
  underlines in the window lie 0.09 pixels apart from Skia's, although offscreen the GPU, the
  CPU reference and Skia draw such lines alike (`linesThinnerThanAPixel`). Shrinking the
  window sets the surface up anew and the gallery reflows to one column.
- **Lines thinner than a pixel** came out too heavy: coverage was the distance to the nearest
  edge, which counts only one of the two edges an underline has inside a pixel. It is now at
  most the area of the pixel inside the box, on the CPU and in the shader; offscreen it is
  Skia's to the bit.

**As built (part 4).** See "Paths are masks in the atlas" and "Images" in
[ARCHITECTURE.md](ARCHITECTURE.md).

- **Paths are drawn into the atlas as masks, not tessellated**, against the design. A UI's
  paths are icons and small drawings, a few dozen pixels across, drawn again and again at the
  same size: a mask is made once and then costs what a glyph costs, it comes out as Skia
  draws the path (same rasteriser, same round caps and joins), and it needs no new pipeline,
  no MSAA target and no triangulation that would have to handle self-intersections and both
  fill rules. Masks are kept per path, scale, quarter pixel and stroke width. Tessellation
  remains the way for large paths that change in every frame, should a canvas need it.
- **A path knows when it changed**: `Path.revision`, counted up by every call that adds to
  it, so the atlas can key masks by the path object without hashing its points.
- **Mask pages of their own**, emptied after three frames without use (glyph pages after 60),
  so that an animating canvas does not push the text out of the atlas. The price is a draw
  call more where an icon sits next to its label: the gallery, now with its icons, takes 26
  draw calls for 192 operations (23 for 185 without them).
- **Masks larger than a page** (1024 pixels a side) are cut into tiles; a line 1200 pixels
  long is drawn without a seam (`PipelinesTest.paths`).
- **Images are bilinear by hand**: four `textureLoad`s and the weights in the shader, without
  a sampler, so that every GPU samples as the CPU reference does, and only inside the part of
  the image shown, as Skia's strict drawing does. Pixels are read once into an `ImageStore`,
  premultiplied, and an image is a texture from the first frame that draws it on.
- Measured against Skia (`PipelinesTest`): paths on average within 0.043 of 255 per channel,
  images within 0.14, the gallery with its icons within 0.024; the GPU is the CPU reference's
  within 1 on the paths and images scene (`WgpuRendererTest.pathsAndImages`) and within 2 on
  the gallery. In a window with `KPUI_RENDERER=gpu` the gallery is the Skia window's within
  0.0046 on average, icons included (0.016 before, with the icons missing).
- Found on the way: Skiko's `Surface` was read after `close()` when the glyph rasteriser's
  scratch surface grew, which reads freed memory; the path rasteriser crashed the JVM with
  the same pattern. Both read the size first now.
- Not done: images stay in the store and on the GPU for as long as the renderer lives. Letting
  go of images a window no longer shows needs a notion of their lifetime that `Image` does
  not have yet.

**As built (benchmarks on the GPU).** See [benchmarks/README.md](../benchmarks/README.md).

- **The `benchmarks` module moved to Java 22** (built with JDK 25), as `kpui-wgpu` is, and
  `KPUI_RENDERER=gpu` replays its scenes with `GpuBenchmarkHost`: the same views and the same
  text shaping, batched and drawn with WebGPU into a texture, then waited for. One device,
  atlas and renderer serve all windows of a run, as Skia's glyph cache does for Skia's.
- **Waiting for the GPU is a column of its own** (`gpu wait`), apart from `replay`, which is
  now the renderer's work on the calling thread. A window does not wait, it presents and goes
  on; the frame column includes the wait all the same.
- `BatchingCostTest` and `ReplayCostTest` moved into the module, out of `kpui-gpu` and
  `kpui-wgpu`, so that no library module depends on one on Java 22, not even in its tests.
- Moving from JDK 21 to 25 leaves Skia's numbers where they were: on `main` with JDK 21 the
  `textHeavy` frame took 40.1 ms and its replay 38.1, against 40.2 and 38.2 here.
- Measured, medians of three runs each, taken in turn with `JAVA_TOOL_OPTIONS=-Xmn1200m`
  (Intel Arc integrated GPU on Vulkan, Linux, JDK 25), in milliseconds:

  | Scenario | Skia replay | GPU replay | GPU wait | Skia frame | GPU frame |
  | --- | ---: | ---: | ---: | ---: | ---: |
  | `bigList / firstFrame` | 31.5 | 6.1 | 0.64 | 382 | 350 |
  | `bigList / steady` | 1.28 | 1.27 | 0.73 | 4.62 | 5.60 |
  | `smallChange / frame` | 1.13 | 0.93 | 0.75 | 4.36 | 5.24 |
  | `textHeavy / scroll` | 38.2 | 3.9 | 1.62 | 40.2 | 7.0 |

  The acceptance's 2× for `textHeavy` holds in the benchmark itself: its replay takes 5.5 ms
  with the wait instead of 38.2, and the whole frame 7.0 ms instead of 40.2.
- **Small frames are not faster on the GPU.** The list's frames, some 70 operations, cost the
  UI thread about what Skia's take, and then wait 0.75 ms for the GPU. Their layout also takes
  0.3 to 0.5 ms longer than with Skia, though it does the same; my reading is that the thread
  sleeps while it waits and the next frame starts on a cooled-down core. Recording and
  submitting a frame takes 0.2 ms when frames follow each other directly, but 0.9 ms with 6 ms
  of other work between them: wgpu-native and the driver run with cold caches. Fewer uploads
  per frame and a thread of its own for rendering are the levers; both are left for when a
  real window shows the cost.
- Found on the way: batching looked up every glyph of every text run in the atlas, and drew it
  there, before it asked whether the glyph showed. The first frame of the list, 30 000 runs of
  which a few dozen show, took 21 ms to batch; runs, paths and images outside the frame or
  their clip are now left out whole first, and it takes 1.0 ms. Glyphs that never show no
  longer fill the atlas either.

**As built (closing M5).** The gallery is compared in the three forms the screenshots show,
light and dark at 1100 × 760 and light at the width of a phone (390 × 800), all at a scale of 2:
the CPU reference against Skia (`PipelinesTest.theGallery`) and the GPU against the CPU
reference (`WgpuRendererTest.theGallery`). On average, per channel of 255:

| Gallery | CPU reference against Skia | GPU against the CPU reference |
| --- | --- | --- |
| light | 0.024 (79 at most, 0.06 % over 8) | 0.005 (2 at most) |
| dark | 0.040 (67 at most, 0.06 % over 8) | 0.019 (2 at most) |
| phone | 0.040 (79 at most, 0.09 % over 8) | 0.010 (2 at most) |

With that every acceptance criterion holds on Linux: the gallery within the threshold of
`PipelinesTest` in light, dark and at phone width; `textHeavy` replayed 7 times as fast as with
Skia in the benchmarks; and the gallery in a window with `KPUI_RENDERER=gpu` the Skia window's
within 0.0046 on average. macOS and Windows are M5b's.

### M5b · GPU renderer on macOS and Windows

- [ ] Done · Depends on: M5 · Windows done, macOS deferred ([#13](https://github.com/EST2374/kpui/issues/13))

**Goal.** `KPUI_RENDERER=gpu` draws windows on macOS and Windows as it does on Linux.

**Why deferred.** Moved out of M5 by the maintainer on 2026-11-17: it needs a Mac and a Windows
machine to build on and look at, and nothing else waits for it. It fits well next to M6, which
needs the same machines. Briefly brought forward into P2, deferred again on 2026-12-04 with
M6 part 6; until then the Windows and macOS targets are built only with
`-Pkpui.allNativeTargets`.

**Design.**
- A `DesktopSurface` per OS in `kpui-wgpu`, as Linux has: on macOS a `CAMetalLayer` under the
  AWT canvas's view, on Windows the canvas's `HWND` (`WGPUSurfaceSourceMetalLayer`,
  `WGPUSurfaceSourceWindowsHWND`). AWT publishes neither; both are reached in AWT's internals,
  as the X11 window is on Linux, with the `--add-opens`/`--add-exports` they need documented.
- The bindings take the two surface sources from the pinned `webgpu.h`; the release archives
  for both OSes are already known to the build.
- Noted from A2, while the Mac is at hand: a `menuBar` on macOS belongs in the system's menu
  bar (`NSMenu` through the host), with its entries' actions and keys (`Keystroke.label(mac =
  true)`); kpui's own menu bar stays for Linux, Windows and Android.

**Acceptance.** The gallery with `KPUI_RENDERER=gpu` in a window on macOS and on Windows matches
the same window drawn with Skia within what Linux measures (on average within 0.005 of 255 per
channel); `./gradlew :kpui-wgpu:test` passes on both with a hardware adapter; resizing and
moving between screens of different scales keep working.

**Progress.**
- [x] Windows (2026-12-18): `KPUI_RENDERER=gpu` draws the JVM desktop's windows with WebGPU.
- [ ] macOS: `CAMetalLayer` under the canvas's view, and the menu bar in `NSMenu`.

**As built (Windows).** See "Windows" in [ARCHITECTURE.md](ARCHITECTURE.md).

- **The canvas's `HWND`** comes from AWT's internals, `WComponentPeer.getHWnd()` on the
  component's peer, which takes `--add-exports=java.desktop/sun.awt.windows=ALL-UNNAMED`
  besides the `--add-opens` of `java.awt` that Linux needs too. The `HINSTANCE` is the
  program's (`GetModuleHandleW(NULL)`, `java.exe`): Vulkan's `vkCreateWin32SurfaceKHR` takes
  one, D3D12 does not. Both go into `WGPUSurfaceSourceWindowsHWND`. The surface draws into the
  canvas's child window, which AWT's toolkit thread owns, from the UI thread; nothing more was
  needed, also not while Windows' modal loop runs as a border is dragged.
- **The JVM warns about an export of a package its OS lacks** (`sun.awt.X11` on Windows), so
  the examples' builds pass only the one of the OS they run on.
- **`BindingsTest` reads the pinned `webgpu.h`** and compares every struct of `Ffi.kt`, field by
  field and in order, and every enum value with it. The surface sources of the other OSes are
  never drawn with where the tests run, so this is what checks them.
- **`WindowSurfaceTest`** shows the gallery in a window drawn with WebGPU and in one drawn with
  Skia, reads both off the screen, resizes them and reads them again. It also compares the
  WebGPU window with the same frame drawn offscreen. It needs a display and an uncovered screen,
  so it runs only with `-Pkpui.windowTest` (`=2` draws at a scale of 2).
- Measured on Windows 11 with an NVIDIA RTX 3070 Ti (wgpu-native picks Vulkan), two screens at
  100 %, the gallery in light mode, on average per channel of 255:

  | Window | WebGPU window against Skia's | against the same frame offscreen |
  | --- | --- | --- |
  | 900 × 480 at a scale of 2 | 0.0017 | 0.0000 |
  | 560 × 440 at a scale of 2, after a resize | 0.0025 | 0.0000 |
  | 900 × 480 at a scale of 1 | 0.0038 | 0.0000 |
  | 560 × 440 at a scale of 1, after a resize | 0.0059 | 0.0000 |
  | 1100 × 760 at a scale of 1 | 0.0084 | 0.0000 |

  The window shows the renderer's frame to the bit, so the surface adds nothing. At a scale of
  2, as `PipelinesTest` compares, the gallery is within the 0.005 of the acceptance. At 1 it is
  not always: the edges of small circles (radio buttons, slider thumbs, the accent swatches)
  and lines thinner than a pixel (struck-out to-dos) take a larger share of the picture there,
  and the two renderers cover them slightly differently; the test allows 0.01 at that scale.
  Skia's window on Windows is drawn by Skiko's Direct3D backend, not by the raster backend of
  the offscreen pictures. The scale at which Linux measured its 0.0046 is not recorded.
- Checked by hand in `:examples:desktop:run` with `KPUI_RENDERER=gpu`: no fallback, dragging a
  border redraws while the button is held (the gallery reflows to one column), maximising and
  restoring, typing into a field, scrolling.
- **D3D12 by name.** wgpu prefers Vulkan where a driver has it, so D3D12, what a Windows
  machine without one draws with, went unseen. `KPUI_WGPU_BACKEND` (or `kpui.wgpu.backend`)
  names the backend, `vulkan`, `dx12`, `metal` or `gl`, through wgpu-native's
  `WGPUInstanceExtras`; wgpu-native itself reads no such variable. With `dx12` every test of
  `kpui-wgpu` passes on D3D12, and the window test measures what Vulkan does, to the last
  digit: the swap chain DXGI makes on the canvas's child window shows the frame as it is.
- Not checked: moving between screens of different scales (both screens here are at 100 %),
  and an application that uses the published `kpui-wgpu` jar: it carries only the library of
  the machine that built it, and releases are built on Linux.

### M6 · Kotlin/Native desktop

- [ ] Done · Depends on: M4, M5

**Goal.** A JVM-free desktop app: fast start, low base memory, single native binary.

**Design.**
- Targets `macosArm64`, `macosX64`, `linuxX64`, `mingwX64` in `kpui-core`, `kpui-components`,
  `kpui-gpu` and a new `examples/native` app. A shared `desktopNativeMain` source set.
- Make `commonMain` native-clean: `Entity.launch` must not depend on `Dispatchers.Main`; add a
  `UiDispatcher` provided by each host (desktop JVM: Swing; Android: Main; native: the host's
  event loop). `kotlin.concurrent.Volatile` and `TimeSource` already work on native.
- Windowing, input, clipboard, cursors, HiDPI: decide between
  - **SDL3 via cinterop** as the first step (one dependency covers all three OSes, including
    IME events and clipboard), or
  - native hosts per OS (Cocoa, Win32, Wayland + X11) as GPUI does.
  Start with SDL3 unless the PR shows a blocker; keep the host behind `WindowHost` so native
  hosts can replace it per OS later.
- Text: the native implementation from M4 (HarfBuzz + FreeType + platform font discovery).
- Images: decoding via stb_image or the platform (ImageIO/WIC) behind `decodeImage`.
- Packaging: Gradle tasks producing a `.app` bundle, a Linux tarball (later AppImage) and a
  Windows zip; document binary sizes.

**Files.** All `build.gradle.kts`, new `kpui-core/src/desktopNativeMain`,
[Entity.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Entity.kt) (dispatcher),
`gradle/libs.versions.toml`, CI workflow (matrix for the three OSes).

**Acceptance.** The gallery runs natively on all three OSes with the same screenshots as the JVM
build (within the M5 threshold); cold start to first frame and resident memory measured and
compared with the JVM build in the PR; `./gradlew verify` builds the native targets on the CI
host.

**Progress.** Split into parts, as the rules allow:

- [x] Part 1, native-clean common code: the four targets in `kpui-core`, `kpui-components` and
  `kpui-gpu`, a `desktopNativeMain` source set for what they share, and `Kpui.uiDispatcher`
  in place of `Dispatchers.Main` (the JVM desktop and Android keep `Dispatchers.Main` as their
  default; a native host sets its event loop's dispatcher). The common tests of `kpui-core` and
  `kpui-gpu` run on `linuxX64`; the Windows and macOS libraries are cross-compiled on Linux,
  and `verify` does both (since 2026-12-04 only with `-Pkpui.allNativeTargets`). `decodeImage` throws on native until part 3.
- [x] Part 2, text, drawn offscreen (done before the host, which needs text to show anything):
  a `kpui-native` module (Linux) with bindings to FreeType, HarfBuzz, fontconfig, ICU and
  libpng through cinterop. `FreeTypeFonts` finds fonts as Skia does, `HarfBuzzShaper` shapes
  with ICU's directions and line breaks, FreeType rasterises glyphs (colour emoji included) and
  icon paths for the glyph atlas, and a native `HeadlessWindow` draws with the CPU run of
  `kpui-gpu`'s pipelines. The gallery drawn that way matches the JVM's screenshots (light,
  dark, phone width, the text card, a bidirectional selection, focus) within M5's threshold on
  average; the worst pixel, on a glyph edge, may differ by 112 instead of 96, because Skia
  corrects its glyph masks for the text's brightness and FreeType's coverage is used as it is.
- [x] Part 3, the host, on Linux: SDL3 through cinterop behind `WindowHost`. `application { }`
  and `SdlWindow` mirror the JVM's `application { }` and `DesktopWindow`: one event loop owns
  SDL and runs `Kpui.uiDispatcher` (work dispatched from other threads wakes it), and the
  windows take mouse, wheel, keys and text, the clipboard, system cursors, the display's scale
  (Wayland's pixel density as X11's content scale) and the system's dark theme. `decodeImage`
  reads PNG through libpng (`NativeImageDecoder`; other formats are open). `examples/native` is
  the gallery as a 2.8 MB native program. Tests drive the host through SDL's offscreen driver,
  in CI too, which builds SDL 3.4.18 from source without a display backend. Frames are
  drawn with `kpui-gpu`'s CPU reference until part 4: a gallery frame at twice the resolution
  takes 367 ms, so the window works but lags; that is part 4's to fix, not this part's.
- [x] Part 4, drawing with the GPU, on Linux: wgpu-native through cinterop
  (`wgpu.def`, with small C functions that wait for wgpu's callbacks, which pass structs by
  value and so cannot be Kotlin/Native callbacks), and `WgpuRenderer` ported from kpui-wgpu
  with the same shaders. `SdlWindow` draws with it into a surface on the window's Wayland
  surface or X11 window; without an adapter, with SDL's offscreen driver or with
  `KPUI_RENDERER=cpu` it keeps the CPU path of part 3. The GPU's pixels are the CPU
  reference's within 2 of 255, the gallery in light and dark included (`WgpuRendererTest`). A
  gallery frame at twice the resolution takes 3.0 ms (layout, paint, batching and waiting for
  the GPU, an integrated Intel Arc with Vulkan), against 367 to 608 ms on the CPU. wgpu-native
  is fetched once for the build by the root project (`gradle/wgpu-native.gradle.kts`) for
  kpui-wgpu and kpui-native; programs find its library next to them or where the build put it.
  The gallery program is 3.0 MB, plus wgpu-native's 9.3 MB library.
- [x] Part 5, packaging and start-up on Linux. `./gradlew :examples:native:linuxTarball` packs
  the gallery (stripped: 2.4 MB, and without the symbols that name the build machine's paths)
  and wgpu-native's library into a 4.2 MB tarball; release programs look for the library next
  to themselves only. The rest comes from the system in the versions it was linked against
  (ICU by its major version), so the tarball runs on the distribution it was built on; an
  AppImage or bundled libraries would lift that. With `--startup` the native and the JVM
  gallery end after their first frame (`FirstFrameProbe`). Warm starts, median of five, on the
  machine of the numbers above:

  | Gallery | Start to first frame | Peak resident memory |
  | --- | --- | --- |
  | Native, WebGPU | 198 ms | 97 MB |
  | JVM, Skia | 1123 ms | 211 MB |
  | JVM, WebGPU (`KPUI_RENDERER=gpu`) | 1409 ms | 232 MB |

- [ ] Part 6, macOS and Windows: font discovery there (DirectWrite, CoreText) or fontconfig
  shipped along, SDL3 and wgpu-native's surfaces there, running there, packaging (`.app`,
  zip), and the CI matrix. It needs a Mac and a Windows machine, as M5b does. Deferred with
  M5b on 2026-12-04; it starts by building with `-Pkpui.allNativeTargets` again. ([#16](https://github.com/EST2374/kpui/issues/16))

  Windows, started on 2026-12-18 on a Windows 11 machine. The common tests of `kpui-core` and
  `kpui-gpu` pass as Windows programs (364 and 23). `kpui-native` builds `mingwX64` on Windows
  with fontconfig shipped along, the first of the two ways above: FreeType, HarfBuzz,
  fontconfig, ICU, libpng and SDL3 are MSYS2's mingw64 packages, which link against msvcrt as
  Kotlin/Native's toolchain does, and wgpu-native's MSVC release is linked through its import
  library. The code all systems share is in `nativeMain`; `Platform.kt` holds what differs: the
  WebGPU surface (the window's `HWND` there), the screen reader adapter (none on Windows yet),
  and how a weight a family lacks is chosen (on Windows the nearest on the OpenType scale, ties
  going heavier, as DirectWrite and so the JVM's Skia choose it: Segoe UI's Medium is its
  Semibold). All 26 tests of `kpui-native` pass there; the gallery matches the JVM's screenshots
  with the same glyphs in the same places, on average within 0.34 to 0.50 per channel rather
  than 0.3, since the JVM's glyphs are DirectWrite's there, hinted another way than FreeType's.
  `examples/native` builds `kpui-gallery.exe` (3.8 MB) and opens an SDL window drawn with
  WebGPU (Vulkan on an RTX 3070 Ti: 0.55 ms a gallery frame at twice the resolution). Its first
  frame comes after about 1.3 s and a 166 MB working set, against 198 ms on Linux: fontconfig
  reads the whole of `C:\Windows\Fonts` (the very first start builds its cache, 53 s), which
  DirectWrite would not. Open on Windows: DirectWrite font discovery, IME with a real input
  method (M7), AccessKit's Windows adapter (M8), the zip with its DLLs and fontconfig's
  configuration, and the CI job.

### M7 · IME

- [ ] Done · JVM and Android parts independent; native part depends on M6

**Goal.** Correct composition for CJK and other IME-driven input on every platform.

**Design.**
- Common API in [TextInput.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/TextInput.kt):
  `setComposition(text, cursor)`, `commitComposition(text)`, `cancelComposition()`; the
  composing range is drawn underlined; the window exposes the caret rectangle of the focused
  input (`Window.imeCursorRect`) so hosts can place the candidate window.
- Desktop JVM: `InputMethodRequests` and `InputMethodListener` on the AWT component.
- Android: replace the backspace emulation in `KpuiView` with real `setComposingText` /
  `finishComposingText` handling and `CursorAnchorInfo`.
- Native: SDL3 `SDL_EVENT_TEXT_EDITING` and `SDL_SetTextInputArea` (or TSF, `NSTextInputClient`,
  `text-input-v3` with native hosts).
- Multi-line input (a known gap) should land first or together, since it shares caret logic.

**Acceptance.** Japanese (Mozc/Kotoeri/MS-IME) and Chinese Pinyin input work in the gallery on
every target, with the candidate window next to the caret; documented manual test steps.

**Tests.** `WindowTest`: composition events update the field and the underline range, commit
and cancel behave as specified.

**Progress.**
- [x] Part 1, the common API and the desktop hosts. `Window.setComposition`,
  `commitComposition`, `cancelComposition` and `imeCursorRect` as designed, delivered to
  elements as `CompositionEvent` (`onComposition`, `caretBounds`). `TextInput` shows the
  composition underlined in place of the selection and keeps it out of its value until it is
  committed. When focus moves or a click lands in the composing field, the window inserts the
  composition itself and has the host's input method forget it (`endComposition`,
  `WindowHost.resetInputMethod`), dropping the copy some input methods commit anyway. On the
  JVM, `AwtInputMethod` makes the window's component an on-the-spot client of AWT's input
  methods, with Skia and with WebGPU; natively, the SDL host takes `SDL_EVENT_TEXT_EDITING` and
  sets `SDL_SetTextInputArea` after each frame. Tests: `WindowTest`, `AwtInputMethodTest`
  (AWT's events), `SdlWindowTest` (SDL's), and `gallery-composition.png`, also drawn natively in
  `GalleryTest`. Manual steps are in [ARCHITECTURE.md](ARCHITECTURE.md) ("Input methods"); they
  have not been run with a real Japanese or Chinese input method yet, which the acceptance
  needs.
- [x] Part 2, Android. `KpuiInputConnection` replaces the backspace emulation:
  `setComposingText`, `commitText` and `finishComposingText` go to the composition calls,
  `setComposingRegion`, `setSelection`, `deleteSurroundingText` and `replaceText` to new ones
  (`setCompositionRange`, `setImeSelection`, `deleteSurroundingText`, `finishComposition`), and
  the text around the caret comes from `Window.imeText`, which `TextInput` (one line or a text
  area) fills. The field is a normal text field, a text area with capitals at the start of
  sentences; keyboards hear of every change (`updateSelection`) and start over when the app
  replaced the text; `CursorAnchorInfo` comes from `imeCursorRect`. A press on an element that
  keeps focus inserts the composition first, since soft keyboards compose every word: a send
  button finds it in the value. On the JVM, `getCommittedText` and `getSelectedText` answer from
  the same text, for reconversion. Tests: `WindowTest`, `AwtInputMethodTest`,
  `TouchSelectionTest`. Checked by hand (steps in [ARCHITECTURE.md](ARCHITECTURE.md), "Input
  methods") on a Galaxy S24 with Samsung Keyboard in the gallery and in Notes: composing,
  suggestions, autocorrection and taking it back, gesture typing in a field and a text area
  with another suggestion picked afterwards, capitals in a text area, a word left composed when
  a checklist item is ticked; and on the emulator with Gboard: suggestions, gesture typing, a
  text area, Japanese (にほんご to 日本語). Elements other than `TextInput` (the
  editor's code view) get compositions but do not say what text they hold yet. ([#17](https://github.com/EST2374/kpui/issues/17))
- [ ] Native on macOS and Windows, with M6's part 6: SDL3 speaks TSF and `NSTextInputClient`
  there, so the SDL host should need no more than checking. ([#18](https://github.com/EST2374/kpui/issues/18))
- Multi-line input did not come first. The composition is per element and knows no lines; a
  multi-line field will take part through `onComposition` and `caretBounds` as `TextInput`
  does.

### M8 · Accessibility

- [ ] Done · Android part independent; native part depends on M6 ([#14](https://github.com/EST2374/kpui/issues/14)) · part 1 (common, Android), part 2a (native Linux), part 2b (text fields), part 2c (the JVM window) and part 2d (the browser) done

**Goal.** Screen readers and keyboard users can use kpui apps.

**Design.**
- Semantics on `Styled`: `role(Role.Button)`, `label("...")`, `value("...")`,
  `checked(...)`, `disabled`, `onAction(AccessibilityAction.Default) { }`. Components set them by
  default (button, checkbox, slider, text input, list).
- During paint, the window builds a semantics tree keyed by `ElementId` (stable across frames)
  with bounds; it is diffed against the previous frame and only changes are sent to the host.
- Hosts:
  - Android: `AccessibilityNodeProvider` on `KpuiView`.
  - Native: [AccessKit](https://github.com/AccessKit/accesskit) via its C API (UIA, NSAccessibility,
    AT-SPI).
  - Desktop JVM: `AccessibleContext` on the AWT component, or AccessKit through JNI if the
    Java Access Bridge proves too limited.
- Focus traversal (Tab / Shift+Tab) follows the semantics tree order.

**Acceptance.** TalkBack (Android), VoiceOver (macOS), NVDA (Windows) and Orca (Linux) announce
and operate every gallery component; documented manual test steps.

**Tests.** Semantics tree snapshot tests in `ComponentsTest`.

**Part 1 done: common semantics and Android** (ARCHITECTURE.md, "Semantics"; manual steps in
[ACCESSIBILITY.md](ACCESSIBILITY.md)). The tree is built from the hitboxes of the last frame and
the elements' texts, only when a host asks, so it needed no cache of its own next to V1's and
costs nothing without a screen reader. TalkBack was checked on the emulator: exploring by touch,
double tap, swiping forward and back through the gallery, scrolling. Decisions beyond the
design: the semantics functions are on `Div` (and `role` on `Text`), not on `Styled`, since a
theme rule should not change what an element is; the roadmap's `value(...)` is `valueText`,
since `TextInput` has a `value`, and `onAction(...)` is `onAccessibilityAction`, since A1 took
`onAction` for typed actions; a role read as one thing takes its texts as its label. Left for
part 2: AccessKit on the native hosts and the JVM window (VoiceOver, NVDA, Orca), and focus
order following the tree (Tab still follows paint order, which is the same for the components).

**Part 2a done: the native window on Linux** (ARCHITECTURE.md, "Semantics"; steps in
[ACCESSIBILITY.md](ACCESSIBILITY.md)). `SdlWindow` hands its semantics to AccessKit's Unix
adapter (accesskit-c 0.23.2), so Orca sees kpui windows through AT-SPI. Decisions: the library
is loaded with `dlopen` instead of being linked, so that a program without it still runs and
the libraries that build on `kpui-native` need no linker flags; it is fetched from AccessKit's
release on GitHub (an archive of 66 MB with every platform, of which the header and the Linux
library are kept; 2 MB stripped, which `linuxTarball` packs). Loaded, it adds 1.6 MB to the
gallery's memory at its first frame (103.5 MB against 101.9 MB, offscreen, three runs each),
with no screen reader listening. AccessKit's thread never reaches
Kotlin: C queues its requests and wakes the event loop. Sliders and progress bars needed a
number for AT-SPI's Value interface, so semantics gained `rangeValue` (`RangeValue`); a value
set through it moves a slider one step towards the number. Checked with AT-SPI on a bus of its
own (`kpui-native/scripts/check-atspi.sh`), not yet with Orca itself. Left for the following
parts: text fields through AT-SPI's Text interface (caret, selection, echo of typed text, which
needs AccessKit's text runs), the JVM window, the native hosts on macOS and Windows with M6's
part 6, Android reading `rangeValue`, and Tab following the tree.

**Part 2b done: text fields** (ARCHITECTURE.md, "Semantics"; steps in
[ACCESSIBILITY.md](ACCESSIBILITY.md)). A text field's semantics gained its selection and the
place of each character (`SemanticsText`), and the window takes a selection from a screen
reader (`setTextSelectionFromAccessibility`). On Linux the field becomes AccessKit's text runs,
so AT-SPI's Text interface reads characters, words and their boxes, follows the caret and the
selection, and Orca hears typed text as the runs change; checked with
`check-atspi.sh --text/--select/--type`, not yet with Orca itself. Decisions: a character is a
code point, not a grapheme cluster (the caret has stepped by those since 2026-12-19); runs hold at most 255 characters, as
AccessKit stores word starts in bytes; runs are laid out left to right, since a field is one
line measured from the left. Android got the selection, `ACTION_SET_SELECTION` and
`rangeValue` as `RangeInfo`. Left: TalkBack's movement by character and word in a field, loose
texts through the Text interface, the JVM window, macOS and Windows, and Tab following the tree.

**Part 2c done: the JVM window** (ARCHITECTURE.md, "Semantics"; steps in
[ACCESSIBILITY.md](ACCESSIBILITY.md)). The design's first choice held: AWT's `AccessibleContext`
on the surface component, with no new dependency and nothing native of kpui's, so the Java
Access Bridge (NVDA), macOS (VoiceOver) and Java's ATK wrapper (Orca) read the same objects.
`AwtAccessibility` makes each node a context with AWT's interfaces for components, actions,
values and editable text, and turns a frame's changes into AWT's property-change events.
Decisions: `DesktopSurface` gained `accessibleContext`, as it has `inputMethodRequests`, so the
WebGPU surface takes part too; Skiko's layer takes it through its `accessibleContextProvider`;
the tree is built only once a bridge asks for the window's children; a value in words goes into
the description, since AWT's value is a number; edits are told by the offset where they begin,
as Swing does, the only form the ATK wrapper reads; on Linux surrogates become U+FFFD, since
the ATK wrapper hands Java's modified UTF-8 to D-Bus, which aborted the gallery on its emoji.
Checked on Linux with AT-SPI through the ATK wrapper (`kpui-core/scripts/check-atspi-jvm.sh`),
not yet with Orca itself; the wrapper sets no slider value through AT-SPI's Value interface,
which is its own limit. Left: NVDA and VoiceOver on the JVM window (unchecked, no such machine
here), TalkBack's movement by character and word, loose texts through the Text interface,
macOS and Windows native, and Tab following the tree.

**Part 2d done: the browser** (ARCHITECTURE.md, "Semantics"; steps in
[ACCESSIBILITY.md](ACCESSIBILITY.md)). `BrowserWindow` lays its semantics over the canvas as
ARIA elements (`BrowserSemantics`), placed where each node is drawn, so a page's screen reader
reads and operates the gallery as it does a page of HTML. Decisions: the layer is built only
after a screen reader presses a hidden button the page holds for it (or the page sets
`BrowserWindow.screenReader`), since a page cannot tell whether one runs, as Flutter's web
pages do; the elements take no pointer events; a press is a `click` on an element, focus a
`focus`, and keys go to the window; the page's focus follows the window's, and a focused text
field is the hidden textarea, named after it. Checked in Chromium's accessibility tree (roles,
names, states, values, levels; Tab moves the page's focus with the window's; the mouse still
reaches the canvas) and in `BrowserWindowTest.screenReadersFindTheWindowsElements`, not yet with
a screen reader itself (NVDA, VoiceOver, TalkBack in Chrome). Live announcements came later
(`Div.liveRegion`, on every platform but the JVM's window). Left: a field's caret and selection
for the screen reader beyond what the textarea mirrors.

### M9 · Kotlin/Native performance

- [x] Done · Depends on: M0, M2, M6

**Goal.** Verify the native build is not slower than the JVM build per frame, and tune it if it is.

**Design.**
- Run all M0 scenarios on native and JVM on the same machine; publish the table in
  `docs/PERFORMANCE.md`.
- Compare the native GC modes (default concurrent mark & sweep vs `kotlin.native.binary.gc=pmcs`)
  and allocator settings; record GC pause times from the runtime's GC logging.
- If per-frame allocation still dominates, move further hot structures to primitive arrays or
  manual reuse (M2 patterns) rather than tuning the GC.

**Acceptance.** Native steady-state frame time within 1.2× of the JVM build for every scenario,
or a documented explanation and follow-up issue.

**Result** (Linux, details in [PERFORMANCE.md](PERFORMANCE.md)). `./gradlew :benchmarks:runNative`
runs the M0 scenarios as a native program that draws with WebGPU, and the report has a column
for the collector's pauses on both runtimes. Against the JVM with the same renderer, a native
frame takes 0.65× (`bigList` scrolling) to 1.12× (`smallChange`) as long, and a first frame
0.89×. The UI work of `smallChange`, laying out and painting a list of 10 000 kept rows, is
1.3× the JVM's: the JIT inlines the small calls of that walk, Kotlin/Native leaves many of them
calls. The ones the profile pointed at were removed (`smallChange` 6.6 → 5.9 ms natively);
what remains is spread over the walk, and the follow-up is to stop walking kept children that
did not change. The default collector is the right one: its pauses are about 10 µs, `pmcs` and
`stwms` stop the program for about 6 ms per collection, and steady frames collect with none of
them. `malloc` as the allocator makes frames 3 to 4 times slower, a higher LLVM inline
threshold a third slower. On laptops with efficiency cores, measurements are pinned to the
performance cores, or they jump between two results.

### M10 · Web target (Kotlin/Wasm)

- [x] Done · Depends on: M4, M5, M6 part 1 ([#41](https://github.com/EST2374/kpui/issues/41)) · Edge and Safari not checked (see the last paragraph)

**Goal.** kpui apps run in the browser, drawn with the browser's WebGPU, from the same views as
on the desktop and Android. The first app is the gallery, live on the project's site, where
today it is a screenshot.

**Why it fits.** Most of the work is done: layout, text layout, the scene and the GPU
renderer's batching are common code, and the shaders are WGSL in `Shaders.kt`, the language
the browser's WebGPU takes as it is. What is missing is the same thin platform layer that
M6 added for Kotlin/Native: fonts and shaping, a host, a renderer backend and images.

**Design.**
- A `wasmJs` target in `kpui-core`, `kpui-components` and `kpui-gpu`, with `browser()`.
  `currentThread()` and `platformUiDispatcher()` get browser versions (one thread;
  `Dispatchers.Main` exists there). `decodeImage` is synchronous and the browser's decoders
  are not, so a page decodes its images before it shows them (PNG in Kotlin, or
  `createImageBitmap` and a cache that `decodeImage` reads), with the choice made in the PR.
- A new module `kpui-web`, as `kpui-native` is for Linux, with what only the browser has:
  - **Text.** Decide between
    - HarfBuzz and FreeType compiled to WebAssembly (as `harfbuzzjs` does), reached through
      JS interop, behind `FontSystem` and `TextShaper`, with FreeType rasterising the glyph
      atlas as in `kpui-native`; small, and the same shaping as the native desktop, or
    - Skiko's WebAssembly build, which would let the desktop's Skia text code be shared, at
      the cost of a download of several megabytes for a renderer kpui does not use.
    Start with the first unless the PR shows a blocker. A browser cannot list the system's
    fonts, so a page ships its fonts (a Latin text face and a fallback, emoji on request) and
    registers them by name; the download size is measured.
  - **Renderer.** `WgpuRenderer` ported to the browser's WebGPU API (`navigator.gpu`,
    `GPUCanvasContext`) with the same batches, atlas uploads and shaders. In a browser without
    WebGPU the page says so; a WebGL 2 backend is a later decision,
    not part of this milestone.
  - **Host.** `BrowserWindow` behind `WindowHost` on a `<canvas>`: frames from
    `requestAnimationFrame`, size from a `ResizeObserver` and `devicePixelRatio`, pointer
    events (mouse, and touch through I4's common gestures as on Android), wheel, keys mapped to
    kpui's key names, CSS cursors, `prefers-color-scheme` for the system theme, and for screen
    readers the semantics as ARIA elements over the canvas (M8 part 2d). Text input and
    composition go through a hidden `<textarea>` placed at the caret, which also opens the soft
    keyboard on phones. `clipboardText` is synchronous and the browser's clipboard is not:
    copying writes through `navigator.clipboard`, pasting answers the `paste` event.
- `examples/web`: the gallery as a page, built by a Gradle task into a folder that the Pages
  workflow publishes next to the site (`/gallery/`).

**Acceptance.** The gallery runs in Chrome, Edge and Firefox with WebGPU, and in Safari where
it has WebGPU; drawn in a headless Chrome with WebGPU, it matches the JVM's screenshots within
M5's threshold in light, dark and at phone width. Typing with an input method and pasting
work in a text field. The common tests run on `wasmJs` in CI. The PR reports the download
(compressed, with and without fonts), the time to the first frame and a gallery frame's cost,
against the native desktop's.

**Tests.** The common tests on `wasmJs` (`wasmJsBrowserTest` in a headless Chrome); a test in
`kpui-web` that draws the gallery offscreen and compares it with the JVM's screenshots, as
`kpui-native`'s `GalleryTest` does.

**Parts.** Split as M6 was:
- [x] Part 1, common code on `wasmJs`: the targets, the browser's dispatcher, the common tests
  running in CI.
- [x] Part 2, text: the decision above, the gallery drawn offscreen with `kpui-gpu`'s CPU
  reference and compared with the JVM's screenshots.
- [x] Part 3, the host and WebGPU: the gallery in a browser tab, input, IME and clipboard.
- [x] Part 4, on the site: `examples/web` published by the Pages workflow, sizes and timings
  in PERFORMANCE.md.

**Part 1 done: common code on `wasmJs`.** `kpui-core`, `kpui-components`, `kpui-gpu` and the
gallery compile for the browser without changes to common code; the common tests of
`kpui-core` and `kpui-gpu` (206) pass in a headless Chrome and are part of `verify`. The page
has one thread, so `currentThread()` is one token, and `Dispatchers.Main` runs on the
browser's event loop, so a page needs no `Kpui.uiDispatcher` of its own. Images are decoded
by a hook, `WebImageDecoder`, as on the native desktop: whether `kpui-web` fills it with a PNG
decoder in Kotlin or with a cache of `createImageBitmap` results is left to part 3, where the
first page needs images. The build fetches Node.js, Yarn and Binaryen through repositories in
`settings.gradle.kts`, because it refuses repositories that plugins add.

**Part 2 done: text.** `kpui-web` shapes with HarfBuzz from `harfbuzzjs`, Skia's and
`kpui-native`'s shaper, and takes the bidirectional algorithm and line breaking from `bidi-js`
and `linebreak`. A page registers its fonts with `WebFonts` (`register`, `load`); fallbacks,
synthetic bold and italic and colour emoji follow the JVM's rules. FreeType was not compiled
in: `harfbuzzjs` does not ship it, and the browser's canvas draws different pixels in every
browser and mode (headless or not, GPU or not). So glyphs are drawn in Kotlin, from
HarfBuzz's outlines:
- coverage by exact area, as FreeType's and Skia's rasterisers compute it (`Coverage.kt`);
- hinted as FreeType hints them in light mode, which Skia asks for on Linux, in the same
  fixed-point numbers: a port of the auto-hinter's Latin writing system (Latin, Greek,
  Cyrillic, Hebrew, Arabic) and of its CJK one, the fallback for every other glyph
  (`LightHinting.kt`, `CjkHinting.kt`). CFF fonts such as Noto Sans CJK are not auto-hinted by
  FreeType but hinted by its Adobe CFF engine from the hints in the font, so that engine is
  ported as well (`CffHinting.kt`);
- colour emoji from the font's PNGs (CBDT), decoded in Kotlin (`Png.kt`) and scaled with a box
  filter, as `kpui-native` does.

The gallery drawn offscreen with the CPU reference (`GalleryTest`, pictures in
`kpui-web/build/web-gallery/`) against the JVM's screenshots, M5's threshold being a mean of
0.3, 1% over 8 and a worst pixel of 112:

| Picture | Worst | Over 8 | Mean |
| --- | --- | --- | --- |
| light | 79 | 0.65% | 0.207 |
| dark | 67 | 0.68% | 0.277 |
| phone | 79 | 0.83% | 0.270 |
| text | 105 | 0.91% | 0.290 |
| selection | 79 | 0.67% | 0.216 |
| composition | 79 | 0.68% | 0.218 |
| interaction | 79 | 0.65% | 0.209 |

With only the fonts CI installs (Noto's TTFs, no CJK, no emoji) all seven pass as well. The
worst text pixel is on a colour emoji, scaled slightly differently from Skia. Left out:
horizontal moves of the CJK auto-hinter (under a 64th of a pixel), CFF2 and variable fonts,
Type 1, `seac` accents and COLR emoji. The text code that a page downloads besides kpui:
HarfBuzz 444 KB (179 KB compressed with gzip), its JavaScript 32 KB (7 KB), `bidi-js` 12 KB
(6 KB) and `linebreak` 34 KB (12 KB); fonts come on top.

**Part 3 done: the host and WebGPU.** `BrowserWindow.open("canvas-id", fonts) { View() }`
puts a window on a `<canvas>`; `examples/web` is the gallery as a page
(`./gradlew :examples:web:wasmJsBrowserDevelopmentRun`). Decisions and findings:
- **The renderer is `WgpuRenderer` once more**, now against `navigator.gpu` (`WebGpuRenderer`,
  `WebGpu.kt`), with the same shaders, batches and atlas uploads. Instances, atlas pages and
  images reach the GPU through the module's linear memory: Kotlin/Wasm's arrays live in the GC
  heap, which JavaScript cannot read, so they are copied into scoped memory with stores in
  WebAssembly and handed to `writeBuffer`/`writeTexture` from `kotlin.wasm.unsafe.wasmMemory`
  in one call each. A call per number would cost more than the frame.
- **In a headless Chrome without a GPU, WebGPU runs on SwiftShader** behind
  `--enable-unsafe-webgpu`, which `kpui-web`'s Karma launcher now passes. The gallery drawn
  with WebGPU there (`GalleryTest.theGalleryWithWebGpu`, read back from an offscreen texture)
  matches the JVM's screenshots with the numbers of the CPU reference above: light 79 /
  0.65 % / 0.207, dark 67 / 0.68 % / 0.274, phone 79 / 0.83 % / 0.270.
- **Without WebGPU the page draws on the CPU** with the pipelines' reference into a 2D canvas,
  rather than only saying so: slow, but every browser shows the gallery (`?cpu` forces it).
- **Input.** Pointer events, the mouse as on the desktop (click counts from time and distance,
  since pointer events carry none; the back button goes back) and touches as on Android:
  every finger, by its `pointerId`, goes to I4's `Window.touchDown/Move/Up`, so a tap clicks
  and moves focus on release, a drag past the slop scrolls what is under the finger if it can
  and flings on, a finger that stays is a long press (also what selects text, I5), two quick
  taps are a double tap and two fingers pinch. The wheel in pixels, lines or pages. Keys get
  the desktop's names: letters as the layout types them, so shortcuts follow the letter, and
  digits by their key, so Shift+1 is "1".
- **Text and input methods** go through a hidden `<textarea>` kept at the caret (inside the
  canvas, so the browser never scrolls the page to it): `input` events type,
  `compositionupdate`/`compositionend` compose in place and commit. The textarea has focus only
  while a field takes text, which is what opens a phone's keyboard; the canvas has it otherwise.
- **The clipboard.** Copying writes through `navigator.clipboard`. A page may not read the
  clipboard when it likes, so Ctrl+V waits for the `paste` event and its text, then runs the
  window's paste as on the desktop; a paste from the browser's menu is typed.
- **Images** are decoded by the PNG decoder of part 2, which `BrowserWindow.open` installs as
  `WebImageDecoder`; `createImageBitmap` would answer too late for `decodeImage`.
- `BrowserWindowTest` drives the gallery in a canvas of the test page with the events a browser
  sends: clicks, typing, composition, Backspace, Ctrl+V and its paste event, the wheel, a touch
  drag and a tap.

The page's code: kpui and the gallery 530 KB of WebAssembly (199 KB with gzip), HarfBuzz 444 KB
(179 KB), JavaScript 107 KB (38 KB). The example takes this machine's fonts for now
(`collectFonts`, 38 MB with CJK and emoji); which fonts the site ships, the time to the first
frame and a frame's cost are part 4.

**Part 4 done: the gallery on the site.** The Pages workflow builds `examples/web` with
`-Pkpui.webFonts=site` and publishes it at `/gallery/`; the site's front page links to it.
The site's fonts are Noto Sans in the weights the gallery uses (regular, italic, medium,
bold) and Noto Sans Hebrew and Arabic for its right-to-left examples, taken from Ubuntu's
`fonts-noto-core` on the runner: 2.8 MB (1.4 MB with gzip), against 38 MB with CJK and colour
emoji, which the site leaves out (the gallery's one line that shows them draws boxes there).
The code is 1.1 MB (422 KB with gzip). On this machine's Intel GPU the first frame is drawn
160 to 260 ms after the page starts loading from the cache, beside the native program's
198 ms; numbers and the harness are in [PERFORMANCE.md](PERFORMANCE.md#the-web-gallery).

**A gallery frame in the browser, and Firefox.** `./gradlew :kpui-web:bench`
(`GalleryBenchTest`) draws the gallery frame after frame as the native program's `--bench`
does, in a browser window, since a headless Chrome for Testing draws WebGPU on SwiftShader.
On this machine's Intel GPU, with a hundred frames submitted per wait as a page submits them,
a frame costs 0.83 ms in Chrome, 1 to 2 ms in Firefox and 0.85 to 0.90 ms natively; waiting
for each frame adds Chrome's round trip to its GPU process (4.2 to 4.5 ms against the native
2.1 to 3.0 ms), and Firefox answers such a wait only every 100 ms. The CPU reference costs
about 1.3 times the native one. Numbers in [PERFORMANCE.md](PERFORMANCE.md#the-web-gallery).

`-Pkpui.webBrowser=firefox` runs `kpui-web`'s tests in the Firefox that `FIREFOX_BIN` names.
On Linux Firefox has WebGPU in Nightly; in Firefox Nightly 164, headless, all of them pass:
the gallery drawn with Firefox's WebGPU matches the JVM's screenshots as Chrome's does
(light 79 / 0.65 % / 0.210, dark 67 / 0.68 % / 0.278, phone 79 / 0.83 % / 0.270), and the
gallery in a page takes clicks, typing, composition, pasting, the wheel and touches. Firefox
throws where Chrome does not when a page captures a pointer that is no longer down, so the
host now goes on without the capture then.

Not checked: Edge, which is Chrome's engine, and Safari, which needs a Mac (left out with
M5b). CI runs the tests in Chrome only; Firefox and the frame costs are measured by hand.

**WebGL 2 where there is no WebGPU (2026-12-19).** A browser without WebGPU (Safari before 26,
Firefox on Linux outside Nightly, Chrome on Linux without its flag, older phones) no longer
draws on the CPU: `BrowserWindow` takes the first of WebGPU, WebGL 2 and the CPU that
the browser has, and says which (`renderer`, a `BrowserRenderer`). `?webgl` and `?cpu` in a
page's address, or `open(renderer = ...)`, start further down that order. Decisions and
findings:
- **The same renderer a third time.** `WebGlRenderer` takes the same `GpuFrame`s, uploads the
  same atlas rectangles and makes one instanced draw call per draw command, as `WebGpuRenderer`
  does. Its shaders are the WGSL ones written again in GLSL ES 3.00, function for function
  (`GlslShaders.kt`, since M11 part 4 in `kpui-gpu` with the renderer itself, `GlRenderer`).
- **What WebGL 2 lacks.** No storage buffers: the instances go into textures of four floats a
  texel, 1024 texels wide, which the shaders read with `texelFetch`, as GPUI's WebGL shaders do
  ([GPUI-REFERENCE.md](GPUI-REFERENCE.md)); float textures need no extension to be read this
  way, only to be filtered or drawn into. No first instance: it comes as a uniform. Rows count
  from the bottom: clip space is the same, so the picture is the right way up, and the shaders
  turn `gl_FragCoord` into the position WGSL gives them. Triangles are drawn with three
  vertices an instance.
- **A lost context.** A browser takes a WebGL context away when a page holds too many (sixteen
  in Chrome on the desktop), the driver restarts or a phone needs the memory. The window goes on
  taking input meanwhile, and the first frame after the context is back builds the programs
  and uploads the atlas and the images again (`BrowserWindowTest` loses and restores one).
- **Checked against the CPU reference, pixel by pixel.** `RenderersTest` draws `WgpuRendererTest`'s
  scenes (every kind of instance, plain, under a rounded clip, in a layer and in a layer's
  layer) with WebGL 2 and with WebGPU and holds both against `CpuRenderer`: at most 1 of 255
  apart in every pixel, at scales 1, 1.5 and 2, but for six to eleven pixels on the edges of
  triangles, the same ones with both (SwiftShader decides a pixel centre on an edge apart
  from the reference). The gallery drawn with WebGL 2 meets the JVM's screenshots as WebGPU's
  does (`GalleryTest.theGalleryWithWebGl`: light 79 / 0.74 % / 0.233, dark 73 / 0.75 % / 0.278,
  phone 79 / 0.82 % / 0.262, and scrolled to the 3D and text sections 229 / 0.81 % / 0.263
  with 25 edge pixels of 64 allowed).
- **Cost.** 33 KB more WebAssembly and 3 KB more JavaScript for the gallery's page (6 KB with
  gzip). `./gradlew :kpui-web:bench` now measures WebGL 2 too. So far only without a GPU (four
  cores in a container, Chrome 158 headless, both APIs on SwiftShader): a gallery frame at
  1100 × 760 and scale 2 takes 207 ms with WebGL 2 waiting for each frame and 156 ms at a
  hundred frames per wait, against 314 ms with the CPU reference and 423 ms with WebGPU; of it
  batching, uploads and the draw calls are 0.7 ms with either API. So even a browser that
  draws WebGL in software is ahead of the reference. On a real GPU it is still to be measured
  ([PERFORMANCE.md](PERFORMANCE.md#the-web-gallery)).

Not checked: WebGL 2 in Firefox and in Safari (CI runs Chrome), and on a phone.

**The text around the caret for phone keyboards (2026-12-19).** Part 3's textarea was kept
empty: every `input` was taken out of it as typed text. A phone's keyboard reads the field it
types into, so in a kpui page it had no words before the caret to correct, suggest or
capitalise from, could not take a word up again, and its backspace deleted nothing unless it
fell back to a key. Now the textarea holds the focused field's text around the selection, and
`TextMirror` (`kpui-web`) keeps the two the same, as `KpuiInputConnection` does for Android's
keyboards (M7) and GPUI's `ime_mirror.rs` does in the browser
([GPUI-REFERENCE.md](GPUI-REFERENCE.md)). Decisions and findings:
- **From the field to the textarea, rarely.** A write to a textarea makes the input method
  start over, so one happens only when the field's text is not the textarea's: after a key
  kpui handled itself (Backspace on the desktop), a paste, or when the app changed the value.
  A caret that moved is only selected. While the browser composes nothing is written; if the
  app replaces the text then (a message sent in the middle of a word), the composition is
  dropped and the input method restarted, as on Android. The mirror runs after every event
  the window got and after every frame.
- **From the textarea to the field, by what it holds.** Browsers report a correction, a swiped
  word, a deletion and a suggestion each in their own way (`insertText`, `insertReplacementText`,
  `deleteContentBackward`, compositions that end before or after their `input`), so the
  events only say that something happened. What happened is the difference between the text
  the textarea held and the text it holds: one stretch replaced, found from both ends, with
  the caret deciding where the text alone cannot ("aa" to "aaa"). It becomes typed text, a
  deletion around the caret (`Window.deleteSurroundingText`) or a replaced selection.
- **Compositions in place.** While the input method composes, its text is shown as the field's
  composition, where it is in the textarea. A word that is already there and composed again
  (Android's `setComposingRegion`; Chrome's `compositionstart` then carries the word, as it
  did when the DevTools protocol composed over a range) becomes the composition without
  changing (`Window.setCompositionRange`); a browser that does not name it is followed from
  the first step. Chrome says `input` before
  `compositionend` and Firefox after: both end with the same text.
- **Only a part of a long text.** 512 characters before and after the selection are written,
  and that part is kept while the caret moves and the keyboard types in it, until less than
  128 are left on a side. An editor gives only blocks of its text (`ImeText.offset`); the part
  lies well inside them.
- **What the keyboard is told.** The textarea's attributes follow the field's `TextKind`, as
  the editor info does on Android: a line and prose are corrected, prose starts sentences with
  a capital and gets a line break key, code is left alone. `autocomplete="off"`, which the
  textarea always had, is what Chrome on Android turns into "no suggestions", so only a
  password keeps it. A password is not mirrored either: its textarea stays empty, as every
  field's was.
- **Checked.** `TextMirrorTest` runs the mirror between a field that behaves as a textarea and
  real text fields, with the steps of Android's keyboards in Chrome's order and in Firefox's;
  `BrowserWindowTest` does the same to the page's textarea with the events a browser
  dispatches. The built gallery was driven through Chromium's own input method interface
  (`Input.imeSetComposition` and `Input.insertText` of the DevTools protocol): a word composed,
  corrected, composed again over itself and committed, with not one write to the textarea.

Not checked: a real keyboard on a phone (Gboard in Chrome, Safari on iOS, Firefox on
Android), which no test here can stand in for. A password field still uses the textarea, so
a keyboard may learn what is typed into it; an `<input type="password">` of its own would
tell it, and bring the browser's password manager with it.

**What no font of the page has (2026-12-20).** A page brings its own fonts, and on the site
they are cut down to the characters the gallery shows. With the text mirror, people type into
a kpui page what they like: an emoji newer than the page's emoji font, a name in another
script, a symbol. Each was drawn as the box of the page's font. Now a character that no
registered face has comes from the browser's own fonts (`BrowserFonts` in `kpui-web`,
GPUI's canvas fallback in [GPUI-REFERENCE.md](GPUI-REFERENCE.md)). Decisions and findings:
- **A grapheme cluster is a glyph.** `WebFonts.fallback` answers with a face of the browser's
  for the style asked for (family, weight, slant), whose glyphs are the clusters met so far
  (`Intl.Segmenter`, or the joining rules of `ShapedText` where it is missing). The shaper
  gives each the width a 2D canvas measures; the rasterizer has the canvas draw it in black
  and keeps the alpha as coverage, or the colours, premultiplied, where the browser drew
  colour (an emoji). Glyph ids are shared by the browser's faces and number at most 65,535.
- **What it gives up.** No kerning or joining between clusters (an Arabic word stands in
  isolated letters; Devanagari conjuncts inside a cluster are joined), no hinting to the
  desktop's pixels, and no answer to whether the browser has the character at all: a canvas
  draws a missing one as the browser does, usually a box. A page that shows a script should
  bring a font for it. `WebFonts.browserFallback = false` turns it off, for pages and tests
  that want exactly their own fonts.
- **Lines.** The browser's face reports the ascent and descent of the canvas's font box, so a
  line with such a character is tall enough for it; underlines stay those of the page's font.
- **Checked.** `BrowserFontsTest` gives a page Inter alone and shows an emoji, Devanagari,
  Hebrew and Chinese next to Latin text, through the shaper, the atlas and the CPU renderer
  (the pictures `browser-fonts.png` and, turned off, `browser-fonts-off.png`), with an emoji
  sequence of four people, a flag and a skin tone as one glyph each and right-to-left clusters
  in visual order. The gallery's pictures do not change: the machine's fonts have all its
  characters.

Not checked: Firefox and Safari, whose canvases measure ink a little differently (the glyph
keeps a margin and is cut to its ink afterwards), and a phone's browser.

### M11 · Linux on ARM64 (phones and small boards)

- [ ] Done · Depends on: M6 parts 1 to 5 (landed); I4 for part 3

**Goal.** The native kpui (no JVM, no Android) runs on 64-bit ARM Linux: phones with a
mainline Linux (postmarketOS, Mobian, PureOS on the Librem 5, the PinePhone Pro, Android phones
that postmarketOS supports), single-board computers such as the Raspberry Pi 4 and 5, and ARM
laptops. The gallery is the first program; the launcher, the messenger and the editor's phone
lane follow from the same views.

**Why.** kpui wants to be usable without depending on one large company. Android forks without
Google's services (GrapheneOS, LineageOS, /e/OS, CalyxOS) need nothing from this milestone:
kpui on Android uses only `android.graphics` and AOSP's APIs, no Play services. What is missing
is the step off Android itself. Today the native build exists only for `linuxX64`, and the JVM
route on a phone costs the second of start-up and the hundred megabytes that M6 part 5 measured
on a laptop. The code is ready for it: common code is architecture-neutral, and the native
platform layer (FreeType, HarfBuzz, fontconfig, ICU, libpng, SDL3, wgpu-native) exists for
ARM64 in every distribution named above.

**Design.**
- **Targets.** `linuxArm64` next to `linuxX64` in `kpui-core`, `kpui-components`, `kpui-gpu`,
  `kpui-native`, `examples/gallery`, `examples/native` and the native benchmarks. The two share
  their code in a `linuxMain` source set (Kotlin's default hierarchy already makes one), so
  `kpui-native`'s `linuxX64Main` moves there; no file should need to know the CPU.
- **cinterop.** The `.def` files name `x86_64-linux-gnu` in their linker paths; they get
  per-target options (`linkerOpts.linux_arm64 = ... -L/usr/lib/aarch64-linux-gnu`), and the
  build calls `pkg-config` with the target's directory (`PKG_CONFIG_LIBDIR`) instead of the
  host's. Bindings are generated from the target's headers; the FreeType rule in AGENTS.md
  (assign with `convert()`) already covers differences between versions.
- **Where it is built.** Decide in the PR between
  - cross-compiling on an x86-64 host against the distribution's `arm64` multiarch packages
    (`libfreetype-dev:arm64` and the rest, SDL3 built for `aarch64`), running the tests under
    `qemu-aarch64` or on an ARM machine, or
  - building on an ARM64 host directly (GitHub's `ubuntu-24.04-arm` runners are free for
    public repositories), if the Kotlin/Native compiler of the pinned Kotlin runs there.
  Start with whichever makes `./gradlew :kpui-native:linuxArm64Test` pass in CI with the least
  machinery; the other stays a documented way for contributors.
- **wgpu-native.** `gradle/wgpu-native.gradle.kts` picks the archive for the machine the build
  runs on. It must pick it for the target instead, and know `linux-aarch64` (released by
  wgpu-native for the pinned version; its checksum goes next to the others).
- **GPUs.** wgpu reaches the GPU through Vulkan, or through OpenGL ES 3 where there is no
  Vulkan. On the devices above that means Mesa's drivers: `v3dv` (Raspberry Pi), `turnip`
  (Qualcomm Adreno), `panvk`/`panfrost` (Mali), `etnaviv` (Librem 5). A device whose GPU has
  neither, such as the original PinePhone's Mali-400, uses the CPU reference
  (`KPUI_RENDERER=cpu` chosen automatically, as without an adapter today). Which devices get
  which path is measured and listed, not assumed.
  Found on 2026-12-27: OpenGL ES through wgpu is no way out on Mali. kpui's shaders read their
  instances from a storage buffer in the vertex stage, which
  [Arm's OpenGL ES drivers do not offer](https://community.arm.com/support-forums/f/graphics-gaming-and-vr-forum/52064/do-you-have-a-plan-to-support-ssbo-at-vertex-shader-on-opengl-es),
  while Vulkan does. And the CPU is for emergencies only: a gallery page takes it 390 to 710 ms
  in the browser (PERFORMANCE.md). Hence part 4, which draws there with OpenGL ES 3.0.
- **Phones with Android's drivers.** FuriOS, Ubuntu Touch and Sailfish OS run on the vendor's
  Android kernel and reach its GPU driver through libhybris, not through Mesa. What such a
  driver offers a Wayland window has to be measured on each phone.
- **Phones (part 3).** A phone's Linux is a Wayland session (Phosh, Plasma Mobile, Sxmo) and
  needs from the SDL host what Android's host already does: touch through I4's common
  `Window.touchDown/Move/Up` (SDL's `SDL_EVENT_FINGER_*`; SDL's synthesised mouse events give
  taps but no drag scrolling or fling), the on-screen keyboard when a text field has focus
  (SDL's text input on Wayland's `text-input-v3`, which Phosh's squeekboard and Plasma's
  Maliit answer), the keyboard's height as an inset so the field stays visible (I2), rotation,
  and the display's fractional scale. Battery matters there: the host draws no frames while
  nothing changes, checked by measuring idle power and wake-ups on a phone.
- **Packaging.** `linuxTarball` for `aarch64`. Flatpak (Flathub builds `aarch64`) or a
  postmarketOS/Alpine package is the way to users and is decided at the end, with the
  maintainer; Alpine uses musl, which Kotlin/Native does not target, so there the program runs
  through `gcompat` or Flatpak.

**Files.** The library modules' and examples' `build.gradle.kts`,
`kpui-native/src/nativeInterop/cinterop/*.def`, `kpui-native/src/linuxX64Main` (moved to
`linuxMain`), `gradle/wgpu-native.gradle.kts`, the root project's `verify`, the CI workflow,
[SdlWindow.kt](../kpui-native/src/nativeMain/kotlin/dev/kpui/native/SdlWindow.kt) (part 3),
AGENTS.md (commands and toolchain facts).

**Acceptance.** `./gradlew :kpui-native:linuxArm64Test` passes in CI, gallery screenshots
included, within the same thresholds as on x86-64. The gallery runs in a window on at least
one ARM64 board and one Linux phone, drawn with WebGPU where the GPU allows; start-up, memory
and a gallery frame are measured there with `--startup` and `--bench` and recorded in
PERFORMANCE.md beside the x86-64 numbers. On the phone, scrolling by touch and typing with the
on-screen keyboard work in the gallery's text field.

**Progress.**

- [x] Part 1, the target: `linuxArm64` in every native module, the `linuxMain` move, per-target
  cinterop and pkg-config, wgpu-native for `aarch64`, and CI building and testing it (the
  choice of cross-compiling or an ARM host made and written into AGENTS.md).
  **Done.** Cross-compiling, because the pinned Kotlin has no compiler for ARM64 hosts (no
  `kotlin-native-prebuilt-linux-aarch64` exists), so an ARM runner could only run what x86-64
  built. `kpui-core`, `kpui-components`, `kpui-gpu`, the gallery, `kpui-native`,
  `examples/native` and the native benchmarks have the target; `kpui-native`'s code moved to
  `linuxMain` and `linuxTest` unchanged, and `examples/native` and the benchmarks moved theirs
  too. The C libraries come from a sysroot of 59 Debian arm64 packages (FreeType, HarfBuzz,
  fontconfig, ICU, libpng, SDL3 3.4 and what they link), pinned by path and checksum on
  snapshot.debian.org (`gradle/linux-arm64-sysroot.txt`, written by
  `kpui-native/scripts/linux-arm64-sysroot-packages.sh`) and fetched by the build into Gradle's
  user home, about 37 MB. That needs no root, container or multiarch package manager, and gives
  the same sysroot on every machine. pkg-config is not used for it: the include directories
  are known from Debian's layout, and the sysroot only exists once a task has fetched it. The
  `.def` files keep their x86-64 library paths under `linkerOpts.linux_x64`. wgpu-native's
  `linux-aarch64` archive is fetched next to the host's; AccessKit has no aarch64 build, so ARM64
  programs run without a screen reader for now and its tests are left out there.
  `linuxArm64Test` (`gradle/linux-arm64-test.gradle.kts`) runs the test program under
  `qemu-aarch64` in the sysroot: `kpui-core` (226 tests) and `kpui-gpu` in seconds, `kpui-native`
  from a release test binary, since its gallery takes 51 s in a debug build on x86-64 and more
  than ten minutes emulated: all 27 tests in under four minutes, the gallery's pictures within
  the x86-64 thresholds (0.65 to 0.91 % of pixels over 8). Under qemu wgpu finds no adapter, so
  the WebGPU pictures are skipped there, as on a machine without a GPU; they wait for part 2's
  hardware.
  `./gradlew verifyLinuxArm64` gathers it, and CI runs it in a job of its own beside `verify`,
  with the sysroot in a cache.
- [ ] Part 2, on hardware: the gallery on a Raspberry Pi (or another ARM64 board) and on a
  phone with mainline Linux, GPU path per device, numbers in PERFORMANCE.md, an `aarch64`
  tarball. The JVM gallery on the same board as a side check (Skiko ships a `linux-arm64`
  runtime, which `gradle/skiko-runtime.gradle.kts` already picks; `kpui-wgpu` needs the
  `aarch64` archive from part 1).
  - First, without a phone (small): a Wayland window on a machine without Vulkan. `WgpuContext`
    asks for its instance and adapter without naming the window, gets an OpenGL ES adapter that
    cannot draw into it, and `WgpuWindowSurface` configures the surface although it lists no
    format. A C program with the same calls and the same wgpu-native aborts there (2026-12-27,
    Mesa's software drivers; kpui itself was not run). To do: create the surface first, give
    the instance the Wayland display and the adapter request the surface, and take a surface
    without formats or a refused device as "no GPU", so that the CPU draws. `kpui-wgpu`'s
    `WgpuDesktopSurface` assumes a format in the same way and is checked with it.
  - The measurement that decides the order of parts 4 and 5: does wgpu-native open a window on
    a FuriLabs FLX1s (Mali-G68)? A project on its sister model reports
    [Vulkan 1.1 without a render node](https://github.com/x-vlad-x/sorrel). If it does, part 5
    comes first; if not, part 4.
  - An easier first phone is one with an Adreno GPU, a mainline kernel and Mesa, such as a
    Fairphone 5: touch, keyboard and window can be checked there before Mali is solved.
- [ ] Part 3, phone input: touch, on-screen keyboard, insets and rotation in the SDL host, after
  I4 has moved touch handling into common code. Then a package (Flatpak or the distribution's),
  decided with the maintainer.
  - Touch, landed (2026-12-10): `SdlWindow` turns `SDL_EVENT_FINGER_*` into
    `Window.touchDown/Move/Up/Cancel`, so taps, drags, scrolling with fling, long presses and
    pinches are I4's common gestures; the mouse events SDL makes of a finger
    (`SDL_TOUCH_MOUSEID`) are left out, and a finger whose event names no window goes to the
    only one. `SdlTouchTest` drives it with SDL events under the offscreen driver.
    Checked on a laptop's touchscreen (Goodix, Wayland): taps, scrolling, long presses and
    pinches arrive as kpui's gestures, and a tap is one click.
  - What a machine without a phone can pin, in `SdlWindowTest` under SDL's offscreen driver
    (2026-12-15): a focused field turns SDL's text input on, the cue an on-screen keyboard waits
    for, and off when the field loses the focus; a smaller window (resized by the program, as
    a keyboard's exclusive zone would by the compositor) is laid out again, and
    `SDL_SetTextInputArea` follows the layout; a change of the pixel size or of the display's
    scale asks for a frame.
  - Left for a phone (checked on hardware with part 2): whether Phosh's squeekboard and Plasma's
    Maliit answer the `SDL_StartTextInput` a focused field sends (`text-input-v3`); the
    keyboard's exclusive zone as the compositor's resize; rotation and fractional scale drawing
    at the new size and scale, and whether the screen reader's tree needs its scale again after
    a change of the display's scale; the platform's touch slop and long-press time.
  - Left in the host (added 2026-12-27): the kind of field for the on-screen keyboard is told
    since 2026-12-29: `TextKind` through `SDL_StartTextInputWithProperties` (`TextInputKind.kt`,
    as Android's `KpuiInputConnection` chooses), started again when the focus goes to a field of
    another kind, since SDL's Wayland driver sends the content type only when text input comes
    on; a number or an e-mail kind waits for `TextKind` to have one. Whether squeekboard and
    Maliit follow it is checked on a phone, as above. `SystemAppearance.safeArea`
    and `keyboardHeight`, which `SdlWindow` does not set. Settings that are kept (K7)
    and notifications (K6) landed on 2026-12-27 and 2026-12-29.
  - The package: the program links Debian sid's libraries, with ICU 78 in the name of the file it
    looks for. FuriOS (Debian forky) is close to that; other systems need Flatpak or the
    libraries packed along.
- [x] Part 4, a renderer for OpenGL ES 3.0 (added 2026-12-27, landed 2026-12-29): for GPUs without
  a usable Vulkan.
  - **One renderer for both OpenGLs.** WebGL 2 is OpenGL ES 3.0 with other words, so not only the
    shaders (`GlslShaders`) moved from `kpui-web` to `kpui-gpu` but the whole renderer
    (`GlRenderer`). A `GlDevice` gives it the API's calls: `WebGlDevice` in the browser,
    `GlesDevice` on Kotlin/Native, whose functions `gles.def` looks up through SDL at run time.
  - **The order at start-up** (`openDrawnWindow`): a GPU through Vulkan; else OpenGL ES; else
    Vulkan in software (lavapipe, which phones have installed beside a GPU it does not know);
    else the CPU. wgpu's own way through OpenGL ES is not taken any more. `KPUI_RENDERER=gles`
    asks for OpenGL ES. A machine with neither API got no window at all: wgpu ends a program that
    asks it for a surface then, so it is asked for its adapters first.
  - **A context comes with the first frame.** Mesa takes a window's buffer when its context is
    made, and a Wayland layer is one pixel large until the compositor gave it a size: the
    shell's wallpaper made before that stayed black until its screen changed size.
  - **Checked** on an Intel GPU with Mesa: every scene of the WebGPU renderer's test against the
    CPU (a row more pixels differs on the edges of triangles, OpenGL counting rows from the
    bottom), again with Mesa held to 3.0 and on the CPU; the gallery and the shell's layers in a
    nested sway and under Xwayland, resized, pixel for pixel as Vulkan draws them. The gallery at
    2200 × 1520 costs 2.3 to 2.7 ms a frame, with Vulkan 2.9 to 3.5, on the CPU 780 to 970 (a busy
    machine). Not checked: a Mali, an Adreno, a Raspberry Pi and vendor drivers through libhybris;
    that is part 3's check on a phone. On Windows windows without Vulkan and D3D12 stay with wgpu.
- [ ] Part 5, the example apps as native programs (added 2026-12-27; medium per group of apps):
  `examples/apps` builds for the JVM and Android only, and over fifty files of its `commonMain` use
  `java.*`. `examples/isle-web` and `examples/shell` therefore compile the same files again with
  stand-ins for Java's classes, each with its own.
  - A module `examples/platform` with small interfaces for what the apps need from a system
    (files, time and time zones, HTTP, location, notifications, secrets) and one adapter per
    system. Until an app has moved, the stand-ins live in one place.
  - `examples/apps` and `examples/keyboard` get `linuxX64` and `linuxArm64`, later `wasmJs`, so
    that the compiler keeps `java.*` out of common code.
  - App by app: notes and weather first (one and two files), then the calculator and the clock;
    the calendar and maps last (12 and 14 files).
  - Code asks what a system can do (layer shell, Vulkan, ModemManager), not what it is called;
    what belongs to one desktop, such as Hyprland's sockets, stays in `examples/shell`.
  - Done 2026-12-30: `examples/platform` with files, work in the background, the wall clock with
    its offset from UTC, and the feedback form's request (on the JVM only so far), for the JVM,
    Android, Linux and the browser. The notes use it and nothing of Java's any more: they are in
    `movedApps` of `examples/apps`, which builds those for `linuxX64` and `linuxArm64` too, and
    `examples/apps-native` makes the program `kpui-notes` of them. Their sync stays with the JVM
    until `examples/backend-client` moves.
  - Done 2026-12-31: the weather, as the program `kpui-weather`: forecast, warnings, the search
    for places and the scenes. `examples/platform` got requests over https, on Linux through the
    system's libcurl, which is loaded when the first one is made, and the system's language.
  - Done 2026-12-31: the weather's rain radar, and with it the first of the maps: their vector
    tiles, the store that keeps them and the look they are drawn in (`movedFiles` in
    `examples/apps`). `TilePainter` draws a tile in Kotlin alone, close to what Skia draws, but
    not the streets' names, which the radar never comes near enough for.
  - Done 2027-01-01: the calculator and the clock, as the programs `kpui-calculator` and
    `kpui-clock`. `examples/platform` got what they took from Java: decimal numbers that stay
    exact (`Decimal`), named time zones with their summer time (`Zone`,
    [#576](https://github.com/EST2374/kpui/issues/576)) and the signs numbers are written with.
    On the JVM and on Android the two are Java's own `BigDecimal` and `TimeZone` under another
    name, so nothing changes on a phone and the apps that have not moved hand theirs over as they
    are. On Linux and in a browser the decimals are written in Kotlin and give Java's digits and
    scales (300,000 operations against `BigDecimal` on the JVM; a recorded list of them on Linux
    and in Chrome). The zones on Linux are kotlinx-datetime's, which reads `/usr/share/zoneinfo`
    (every zone of the system against the C library), and in a browser they are asked of the
    browser, whose own are up to date and cost the page nothing, where the library would have it
    carry a copy of the database.
    `examples/isle-web` lost its own decimals and zones for these. The clock's model is tested on Linux and in the browser
    too. Not done: the formatting of dates by locale that #576 also names, and the native clock
    rings only while its program runs, with the desktop's sound player, which nobody has heard yet.
  - Done 2027-01-01: the apps that needed little: the phone with its contacts, the messages, the
    camera, the PDF reader, the settings, the database client and the status bar, which imported
    nothing of Java's, and the health app with its step counter, which took only its zones from
    there. They are in `movedApps`, so the compiler keeps Java's classes out of them, and
    `examples/apps-native` opens each on Linux on what it makes up and uses it a little
    (`MovedAppsTest`); the step counter's log and the screen time are tested on Linux and in the
    browser too. They have no programs: nothing on Linux gives them calls, messages, a camera, a
    PDF's pages, a phone's settings or steps yet, and calls and SMS through ModemManager are a
    project of their own (below). The contacts' own store (`contacts/stored`) stays with the JVM
    until the calendar's files and `examples/backend-client` move. Left where they are: Isle and
    the toolbox, which start every other app, and the music player, which is left out for now.
  - Done 2027-01-01: the calendar, as the program `kpui-calendar`, with the store of the
    contacts' cards, whose birthdays it shows. Months, weeks and days, series and their
    exceptions, tasks, holidays, and the calendars as folders of iCalendar files
    (`StoredCalendars`, `StoredContacts` and the `FolderStore` under both) are common code now:
    they read and write through `examples/platform`'s `Folder` and count with its `Zone`. The
    ids of new events and cards are the standard library's (`Uuid`, version 7), a card's picture
    is read with its `Base64`, and the number a contact is known by is a SHA-1 from okio on Linux
    and in a browser, the same one Java gives. The desktop shell, which compiles the calendar's
    files for its clock, takes its zones from `examples/platform` as well and lost its stand-ins
    for Java's classes, and `examples/isle-web` lost those it had for the calendar. With the JVM
    stay, behind two interfaces the views name (`CalendarAccount`, `CalendarSubscriptions`): the
    sync with kpui-backend, until `examples/backend-client` moves, the calendars fetched from the
    web, and what Android's own calendars and contacts are read with. The native program has no
    reminders yet and opens no calendar file (since 2027-01-02 it does both, below).
  - Done 2027-01-02: the log viewer, as the program `kpui-logs`, and what reads the page behind a
    link. `examples/platform` got a file that is held open and read at any place (`OpenFile`, from
    `Folder.open`; `pread` on Linux, a channel on the JVM), so a log of gigabytes is read where it
    lies and followed as it grows on Linux too, what is left of memory (`memoryLeft`), and text
    in the encodings the web names (`textIn`: Java's on the JVM, the C library's `iconv` on Linux,
    the browser's `TextDecoder` in a page). The log viewer hands Java's channels and streams over
    in `src/jvmMain` (`logFile`). Of the links, the pages and where they send on to are common
    code; the client that fetches them stays with the JVM (`UrlLinkHttp`), since it is also what
    keeps a message from making the phone talk to the user's own network, and Linux has no
    messages to show a preview in yet.
  - Done 2027-01-02: the files, as the program `kpui-files`. The app's views, its model and what
    it asks of a storage (`FileSource`) are common code; the storage on a folder of the disk is
    written once per system, since that is where the systems differ: `DiskFiles` on Java's files
    for the JVM, Android and, over stand-ins, the browser, and `LinuxFiles` in
    `examples/apps-native` on [Okio](https://square.github.io/okio/)'s file system, with the
    room on the disk and a copy's date from the C library. Both lay a folder out alike, trash
    included, so the two programs can have the same folder open; both refuse a path or a link
    that leads out of it and a zip that would fill the disk, and neither writes a zip's file
    outside its folder. A tapped
    file is shown by the desktop's program for it (`xdg-open`), and never one the desktop would
    start. The native program unpacked zip files and made none then, and showed no previews of
    pictures (both since 2027-01-02, below).
  - Done 2027-01-02: the calendars fetched from the web (`SubscribedCalendars`), which the entry
    of the calendar above left with the JVM. They are common code, and `kpui-calendar` shows
    them when it has a folder: kept through `Folder`, each in the folder and under the name the
    JVM's app gave it (the start of a SHA-256 of its address, Java's on the JVM and okio's
    elsewhere), so the two programs show the same subscriptions of a folder. Without a JVM they
    are fetched by `examples/platform`'s `httpGet` (`WebCalendarFetch`): at protected addresses
    only, and with a new limit on what an answer may weigh, a calendar's ten million bytes,
    counted as they arrive and once more unpacked. The JVM's desktop app and Android keep their
    own client (`UrlCalendarFetch`), which also follows an old `http:` link. What an address is
    the app decides itself now, as strictly as `java.net.URI` did, which a test holds it to. The
    native program reminds of none of their events yet and opens no `webcal:` link (it does
    since the same day, below).
  - Done 2027-01-02: zip files and the pictures' previews in `kpui-files`. Okio brings the
    packing (zlib's deflate) and no more: it writes no zip, and its reader checks no check sums,
    names no password and takes the names in a zip for paths of its own. So
    `examples/apps-native/src/zip` writes and reads the file around it, with the wider numbers
    that more than four gigabytes or 65,535 files need, and the tests of `examples/apps` compile
    that folder for the JVM and hold it against Java's zip files both ways. What is wrong with a
    zip that cannot be unpacked is said in the JVM's words (`ZipTrouble`); what a link leads to
    outside the storage is not packed. On the way a gap closed: Okio takes a name such as
    `B: bills` for a path on another drive, so a folder of that name was made where the program
    had been started. A preview is the picture itself at the size of its row. For that
    `decodeImage` can be told the size (kpui-core), and kpui's JPEG reader then makes one pixel of
    each block of eight by eight: twelve photos of 12 megapixels take 0.8 s and 54 MB together,
    where one took 0.39 s and 283 MB (x86-64, release build, two at a time). A large WebP is still
    read whole (0.7 s, some 150 MB).
  - Done 2027-01-02: one storage under the files of the JVM, Android, the browser and Linux, in
    place of the two that were kept alike. `DiskFiles` is common code now and stands on
    `examples/platform`'s `Disk`: a `Folder` that also tells a link, renames, copies and knows the
    room that is left, with Java's files under it or the C library's. It does not stand on Okio's
    file system, as `LinuxFiles` did: Okio has no path for a name with a `\` in it and takes
    `B: bills` for a drive, and both are names a folder on Linux may hold. Only the zip files still
    come twice (`Zips`), from Java's classes and from `examples/apps-native/src/zip`. The same
    seventeen tests run on both and as a program for Linux (`DiskFilesTest`). Putting the two side
    by side showed four faults, the second on Linux too: deleting a folder for good went through
    the links in it and deleted what they led to; renaming `a.txt` to `A.txt` replaced another file
    of that name; a search went round a link that leads back; and a zip could be written outside the
    storage through a link that leads nowhere. Looking through 60,000 files for a search takes
    0.08 s on a computer where it took 0.2 s, since the system is asked about each file once.
  - Done 2027-01-02: `kpui-calendar` reminds of events, also while it is closed, and opens the
    calendar files and `webcal:` links it is given. What did that for the JVM's calendar is common
    code now (`FolderReminders`): a timer of the user's systemd starts the program for a moment
    when something is due, which shows it through `notify-send` and sets the next one. A whole
    such start takes 0.1 s, with a JVM 0.8 s. `examples/platform` got what it needs of a system: other
    programs to run (`Programs`) and a file that programs take turns with (`HeldFile`). The
    two calendars can have the same folder: they hold one lock, so nothing comes twice, and a second
    start, of either, tells the window that is open. Only a program that is installed can be started
    by a timer, so there is `:examples:apps-native:installCalendar`; without systemd, or run from
    the build, the calendar reminds while it is open. Not there yet: the sync with kpui-backend.
- [ ] Part 6, Ubuntu Touch and Sailfish OS (added 2026-12-27; large): after FuriOS.
  Sailfish has `xdg_shell`, without which SDL3 opens no window, only since
  [5.1](https://forum.sailfishos.org/t/release-notes-pispala-5-1-0-11/29751), and the Jolla
  Phone's Mali needs part 4 unless its Vulkan works; until then the APK can be tried in its
  Android support. On Ubuntu Touch
  [Wayland is still limited](https://forums.ubports.com/topic/12474/changes-in-ubuntu-touch-24.04-2.0-for-app-developers)
  and Ubuntu 24.04 has no SDL3 package, so the package brings its libraries.
- Later, each a project of its own (large) and started only when the maintainer decides: kpui's
  keyboard as a Wayland input method (`input-method-v2`), phone calls and SMS through
  ModemManager or oFono, and the launcher on Phosh. On these systems kpui offers single apps
  first and does not replace the system's own shell.

### Layout track (independent)

- [x] L1 Grid layout (`display: grid` with fixed, `fr`, `auto` tracks, gaps, spans). ([#20](https://github.com/EST2374/kpui/issues/20))
- [x] L2 Baseline alignment (`alignItems(Align.Baseline)`), needs first-baseline from `TextLayout`. ([#21](https://github.com/EST2374/kpui/issues/21))
- [x] L3 `margin: auto` in flex containers. ([#22](https://github.com/EST2374/kpui/issues/22))

Each in [Layout.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Layout.kt) with `LayoutTest` cases.

**L3, done.** `mAuto()`, `mxAuto()`, `myAuto()` and `mtAuto()`/`mrAuto()`/`mbAuto()`/`mlAuto()`
make margins `auto`, kept as NaN in `Style.margin`, so that a later `ml(8.px)` replaces one. In
a flex line they take the free space before `justify` sees any, shared equally, and are 0 when
there is none: `mlAuto()` puts a toolbar's actions at its end without a `spacer()`, `mtAuto()`
a footer at the bottom of a column. Across a line they place the item in place of
`items*`/`self*`, which keeps its own size instead of stretching. A block centres a child with
`mxAuto()` as CSS does, after letting it fill the width up to its `maxW`, the usual way to
centre a page's column; vertically a block acts as a column here too. The same margins centre
a child in its grid cell (L1), and an absolute box of a fixed size between its insets
(`inset(0.px); size(…); mAuto()`). Nine cases in `LayoutTest`.

**L2, done.** `itemsBaseline()` and `selfBaseline()` (`Align.Baseline`) line up first baselines
in a row, per line when it wraps; in a column or a block they act as start, as CSS does without
vertical text. `TextLayout.firstBaseline` gives a text's (Skia-style layouts and Android's
`StaticLayout`), and a leaf node says where its content has one through
`LayoutNode.baseline` (`BaselineFunction`): `text` and `textInput` do. A box takes the baseline
of its first child; a row inside takes that of its first child that has one, so a field with an
icon in front still stands on its text. An item without a baseline stands on its bottom edge.
Baselines are rounded to device pixels, so the text of a field centred at half a pixel ends up
on the same pixel row as its label; at a scale of 1.5 a text's whole-pixel baseline can still be
half a device pixel off. A kept row whose replaced child keeps its size is laid out again when
baselines align it, since equal sizes say nothing about baselines. Ten cases in `LayoutTest`, one
in `WindowTest` and one in `ComponentsTest` with real fonts at three scales.
**L1, done.** `grid()`, `gridCols(…)` and `gridRows(…)` lay children out in columns and rows
as CSS grid does: tracks of fixed lengths, percentages, `auto`, shares of the rest (`1.fr`) and
`minmax(…)`; `gridCols(3)` gives equal columns (`minmax(0.px, 1.fr)`, as Tailwind's
`grid-cols-3`). Children fill the cells row by row, `colSpan`/`rowSpan`/`colSpanFull` cover
several, `colStart`/`rowStart` put one in a cell of its own, and rows beyond `gridRows` take
`gridAutoRows`. `items*`/`self*` place children vertically in their cells, the new
`justifyItems*`/`justifySelf*` horizontally, and `justify*` places columns that do not fill
the grid. Taffy, the engine GPUI uses, was weighed and left out: binding it needs a native
library on every target, the browser and Android included, and porting it would replace the
engine the layout caches are built around; the grid is written into `LayoutEngine` instead,
on kept arrays, so a frame allocates nothing for it. Where it differs from CSS, and why, is in
ARCHITECTURE.md ("Layout"): most visibly, `auto` rows keep their content's height in a tall
grid. Eighteen cases in `LayoutTest`, and the layout guide's address form in
`GuideSamplesTest` with real fonts.

### Input track (independent)

- [x] I1 Multi-line text input ([#23](https://github.com/EST2374/kpui/issues/23))
- [x] I2 Scrolling into view and scrollbar dragging
- [x] I3 Popovers and an overlay layer ([#3](https://github.com/EST2374/kpui/issues/3))
- [x] I3b Popovers that move in and out · Depends on: I3
- [x] I4 Touch gestures in common code ([#24](https://github.com/EST2374/kpui/issues/24))
- [x] I5 Touch text selection · Depends on: I3, I4 ([#25](https://github.com/EST2374/kpui/issues/25))

What lies between today's single-line inputs and an editor, on the desktop and on phones. Each
item is a branch of its own; none of them depends on the editor, and every kpui app gains from
them.

**I1 · Multi-line text input.**
- `textArea(value, onChange)` next to `textInput` in
  [TextInput.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/TextInput.kt), with lines from
  [ShapedText.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/ShapedText.kt), wrapped or not.
  Enter inserts a line break; Up and Down keep the caret's x position (the goal column); Page Up
  and Page Down move by the visible height; Home and End act on the visual line.
- It shares caret, selection and composition with the single-line input, so it lands with M7's
  common API or after it instead of duplicating it.
- Tests: `WindowTest` (moving between lines, selections across lines, wrapping), `ComponentsTest`
  for the styled component.
- **Done.** `textArea` makes a `TextInput` with `isMultiLine`: the same caret, selection,
  composition, touch handles and toolbar as a single line, so nothing is duplicated. Its text
  is laid out at the area's width (or unbounded with `wrap(false)`) and is as tall as its lines,
  `minLines` at least; the area is a scroll container like any other, so a height or maximum
  height makes it scroll by wheel, finger and scrollbar, and the caret is kept in view through
  I2's `scrollIntoView`. `TextLayout` gained `lineAt`, `lineStart`, `lineEnd`, `lineTop` and
  `lineHeight` (common code in `ShapedTextLayout`, `StaticLayout` on old Androids). Enter breaks
  the line and Ctrl+Enter submits; on Android the keyboard shows a line-break key. The goal
  column is kept until something other than Up and Down moves the caret. The magnifier shows
  the caret's line only. In `kpui-components`, `textArea` shares `textField`'s look and style
  rules, then applies `textarea`'s. Tests: `TextAreaTest` (twelve cases, on the test shaper's
  real lines) and `TextAreaComponentTest`.

**I2 · Scrolling into view and scrollbar dragging.**
- An element can ask its scroll containers to bring a rectangle into view. The window does so after
  layout when focus moves, when the caret of the focused input leaves the visible area, and when
  the safe area grows: the soft keyboard opening must not cover the caret.
- The scrollbars that scroll containers paint ([Element.kt](../kpui-core/src/commonMain/kotlin/dev/kpui/Element.kt),
  `paintScrollbars`) get hitboxes: dragging the thumb scrolls in proportion, a press on the track
  pages.
- Tests: `WindowTest`, including a caret below the fold and a safe area that shrinks the window.
- **Done.** `Window.scrollIntoView(id, rect)` runs after paint with that frame's positions and
  draws the frame again, so the old position never shows; it keeps a margin of 8 logical
  pixels where there is room. Focus moved by Tab or `Window.focus` scrolls into view, a press
  does not (the element would move from under the pointer before the release). `TextInput` asks
  for its caret whenever an edit, a selection or a composition moves it, once it has focus. A
  smaller window or a larger `SystemAppearance.safeArea` shows the focused element again
  (`revealFocused`), in common code, so no host has to: on a Galaxy S24 Ultra a field in the
  lower half stays above the soft keyboard. Thumbs drag, the track pages, and only a scrollbar
  that was painted takes a press, so touches on a list's edge are unchanged. It takes up what
  the phone fixes of #31 started (focus on a touch's release, `revealFocused` called by
  `KpuiView`) and replaces its scrolling with this one. Eleven cases in `WindowTest`.

**I3 · Popovers and an overlay layer.**
- Deferred painting: an element can paint into an overlay that the window draws after the tree,
  above everything else; the overlay's hitboxes get input first.
- `popover { }` is placed against an anchor's bounds and flips or shifts at the window's edges. It
  closes on Escape and on a press outside, and focus returns to the anchor.
- Built on it in `kpui-components`: menu and context menu, tooltip, dialog, and a bottom sheet for
  phones. The editor's completion popup and I5's text toolbar are popovers too.
- Tests: `WindowTest` (hit order, closing, placement at the edges); screenshots of a menu and a
  sheet in light, dark and phone width.
- **Done** (ARCHITECTURE.md, "Popovers"). The overlay is a pass after the tree that lays out
  and paints the popovers the tree deferred; a reused view defers its popovers again from its
  cache. Pointer events stop at a popover, focus and actions go on to its anchor. Beyond the
  design: back closes the topmost popover too (a sheet on Android), `onContextMenu` takes a
  right press or Shift+F10, and handlers reach their window through `event.window`
  (`focusNext`/`focusPrevious` move between a menu's entries). Menus here take lambdas; A2 makes
  their entries actions with bindings from the keymap. Opening and closing animations came
  with I3b.

**I3b · Popovers that move in and out (added 2026-12-19).**
- The maintainer's rule, in [LOOK.md](LOOK.md) ("Motion: nothing just pops up"): no dialog,
  menu, tooltip, sheet or other popup simply appears or vanishes; each comes in and goes out
  with motion, and the motion feels natural (short, eased, calm, interruptible, never in the
  way of input). The table of durations and movements there is the starting point.
- Coming in: the window knows when a popover opens (it compares the open popovers with the
  frame before, for focus), so it can drive an entry value from 0 to 1 per popover, keyed by
  the popover's id, as `sheetEntering` does for sheets today. The overlay pass applies it as
  opacity and an offset away from the anchor's side (from the placement it chose, so a menu that
  flipped above its button moves up); a modal popover's scrim fades with it.
- Going out: a closed popover builds nothing, so the window keeps what it painted last (the
  popover's box from the frame before, whose elements live on until they are dropped) and keeps
  painting it for the exit, in the same place, without hitboxes, without catching presses on
  the scrim, without a focus trap and without calling `onClose` again. Focus goes back at
  once, as it does now. Opening it again during the exit turns the same value back towards 1.
  The exit ends early, without motion, when the anchor's view goes away with it (a screen
  popped from under its menu).
- Components pick their motion (`dialog`, `menu`, `contextMenu`, `tooltip`, `sheet`, `drawer`,
  the command palette), so a component can say how it moves. The durations come from the theme
  (a `Motion` part of `Theme`, next to `Metrics`), so an app or a test can make them slower,
  quicker or zero.
- Reduced motion: the hosts read the system's setting (Android's animator duration scale,
  `prefers-reduced-motion` in the browser, the desktop's animation setting where there is one)
  and the window offers it, so that popups only fade or appear at once.
- `Easing` gains an ease-in curve for leaving.
- Tests: `WindowTest` with a `VirtualClock` (a popover is half visible half way in, still
  painted but not hit half way out, focus back at once, reopened during the exit turns back,
  zero durations show and hide at once); a test that a frame in the middle of the motion
  allocates nothing; screenshots of a menu and a dialog half way in; a look on the phone at
  dialogs, menus and the sheet of an example app.
- Done (2026-12-19). `PopoverMotion` (`fade`, `shift`, `slide`, `None`) is how one popover
  moves, set with `Popover.motion(...)`; the window keeps a `PopoverTransition` per popover:
  one number from 0 to 1 that moves evenly with time and is eased for what shows, which is
  what lets either way turn into the other where it stands. It differs from the design above
  in three places. What fades and travels a few pixels is painted in place and only its
  picture is moved, so its hitboxes are where a press is meant for them from the first frame
  (a sheet, which travels its own size, moves with its hitboxes as before). The way out paints
  a copy of the draw operations of the popover's last frame instead of its elements, which
  may be gone: nothing in it can take input, and `Window.find` leaves it out, so a test sees
  a closed popup as closed. And a popover is a frame's time on its way in the frame it opens
  in, not blank. `Theme.motion` (`Motion`) holds the components' motions, `scaled` and
  `Motion.None` change all of them; `SystemAppearance.motion` is the system's wish, set on
  Android, in the browser and on the JVM desktop (GNOME, macOS). `PopoverMotionTest` has the
  frames, `PopoverMotionAllocationTest` the bytes, `gallery-menu-entering.png`,
  `gallery-dialog-entering.png` and `gallery-dialog-leaving.png` the pictures. Left: the
  setting on the native desktop host and on Windows, a look on a phone (the work was done
  where there is none) and a sheet that keeps the finger's exact speed. The `scale` style
  came on 2026-12-20: `PopoverMotion.grow` fades and grows a popover from a part of its size
  out of the side that faces its anchor (around its middle when it has none), and menus and
  dialogs grow by default (95 % and 96 %). `Scene.pushLayer` takes a scale and the point that
  stays put; `PipelinesTest.grownLayers` holds the GPU path against Skia.

**I4 · Touch gestures in common code.**
- Today [KpuiView.kt](../kpui-core/src/androidMain/kotlin/dev/kpui/android/KpuiView.kt) turns
  touches into mouse input and decides itself between a press and a scroll. Long press, double tap
  and two fingers are missing, and a touchscreen on another host would need the same logic again.
  It moves to `commonMain`: hosts call `Window.touchDown/touchMove/touchUp/touchCancel(pointerId,
  x, y, timeMillis)`, and the window recognises tap, double tap, long press, drag against scroll
  (touch slop and the dominant direction, as now), fling with a decay in common code, and pinch.
- `MouseEvent` gains the pointer's kind (mouse, touch, pen), so that an element can react to each:
  a text field places the caret on a tap and selects on a mouse drag. New handlers for long press,
  double tap and pinch on `Element`; their names are decided in the PR.
- A long press needs a timer: the window asks its host for a frame after the delay
  (`requestFrameAfter`), without a thread of its own.
- `KpuiView` keeps only the translation of `MotionEvent`s and the system's slop and fling
  velocities. SDL's finger events can feed the same API on the native host.
- Tests: `WindowTest` drives every gesture with synthetic times.
- **Done** (ARCHITECTURE.md, "Input"). `Window.touchDown/touchMove/touchUp/touchCancel` with
  `TouchSettings`; `MouseEvent.pointer` (`PointerKind`); `Div.onLongPress`, `onDoubleTap` and
  `onPinch` (`PinchEvent` with a `GesturePhase`); `Window.isTouchScrolling` and `isFlinging`.
  The fling is an exponential decay in common code, so `KpuiView` lost its `OverScroller` and
  `VelocityTracker`. `HeadlessWindow` now gives the window its simulated time, so a long press
  comes with `advance`. Tests are in `TouchTest`. Checked on the S24 (release build): home
  pages and the drawer's pages turn as before (drawer p50 5 ms, p99 22 ms), a tap focuses a
  text field and opens the keyboard, and a fling through the phone app's contacts runs on
  (274 frames, p50 5 ms, p99 14 ms). Fingers from the native SDL host followed with M11, part 3. Not yet: the
  launcher's own long-press timers moving to `onLongPress` (LAUNCHER-ROADMAP.md, H4).
  The browser host joined later (2026-12-21): `BrowserWindow` used to tell taps from scrolls
  itself, with one finger only; it now gives every touch pointer to these calls as Android and
  the SDL host do, and `BrowserWindowTest.touchesMakeTheWindowsGestures` dispatches the
  pointer events of a long press, a double tap, a two-finger pinch and a fling to a page.

**I5 · Touch text selection.**
- For every text input and selectable text: a tap places the caret, a long press or a double tap
  selects a word, handles drag either end of the selection, a magnifier shows the text under the
  finger while dragging, and a floating toolbar (cut, copy, paste, select all) appears as an I3
  popover.
- Handles, magnifier and toolbar take their look from the theme and its style rules, like the
  components.
- Tests: `WindowTest` (dragging a handle moves that end of the selection, toolbar actions);
  screenshots at phone width.
- **Part 1 done: text inputs** (ARCHITECTURE.md, "Touch gestures"). A tap places the caret when
  the finger lifts and shows the caret's handle; a tap on the caret offers the toolbar (paste);
  a long press or double tap selects the word, and a drag after the long press extends it by
  whole words. The handles, the magnifier and the toolbar are popovers of the field, anchored
  where it painted its caret. `TextInput.selectionHandle`, `magnifier`, `selectionToolbar` and
  `actionLabels` restyle them; `textField` gives them the palette and the style rules
  `textfield.handle`, `textfield.magnifier`, `textfield.toolbar` and `textfield.toolbar.item`.
  Tests in `TouchSelectionTest` and `ComponentsTest`; screenshots
  `gallery-touch-selection-phone(-dark)` and `gallery-touch-magnifier-phone`; checked on a
  Galaxy S24. A mouse and the keys keep working as before; typing hides the handles.
- **Part 2 done: text that only shows, and text areas.** `selectableText` (components) and
  `readOnlyText` (core) are a `TextInput` with `isReadOnly`: selected and copied by mouse,
  keys and finger as a field is, with the handles, magnifier and a toolbar of copy and select
  all, but no caret, no soft keyboard, no stop for Tab, and read as text by screen readers.
  Text areas (I1) had the finger's selection from the start, line by line. Tests in
  `ReadOnlyTextTest` and `ComponentsTest`; screenshot `gallery-selectable-text-phone`.
- Still open, without an item: handles in text that changes direction (bidi) hang at the
  logical start and end, not at the visual edges; and a selection across several texts, as
  Compose's `SelectionContainer` makes, which kpui leaves to one `selectableText` per block.

### Framework items from the example apps (K)

The launcher's roadmap ([LAUNCHER-ROADMAP.md](LAUNCHER-ROADMAP.md)) lists framework items K1
to K4 that its items need, [MESSENGER-ROADMAP.md](MESSENGER-ROADMAP.md) K5 to K7 and
[APPS-ROADMAP.md](APPS-ROADMAP.md) K8 to K13 and K15 to K17. Most moved here when they started;
K3 (text shadows) is described in the launcher's roadmap, and K12, K13, K16 (3D scenes) and K17
(models and animations from artists' tools) in the apps'.

- [x] K2 Platform views
- [x] K4 Haptics (Android; the desktop, the browser and the native desktop feel nothing)
- [x] K5 Picking and sharing files (the browser open) ([#223](https://github.com/EST2374/kpui/issues/223))
- [x] K6 System notifications (Windows, macOS and the browser open) ([#224](https://github.com/EST2374/kpui/issues/224))
- [x] K7 Secrets and a key-value store for settings (the keyrings of Windows and macOS open) ([#225](https://github.com/EST2374/kpui/issues/225))
- [x] K8 Loading images
- [x] K9 Zoom and pan ([#226](https://github.com/EST2374/kpui/issues/226))
- [x] K10 Asking the platform and waiting for its answer
- [x] K11 A pager ([#227](https://github.com/EST2374/kpui/issues/227))
- [x] K14 Terminal grid ([#222](https://github.com/EST2374/kpui/issues/222))
- [x] K15 A view in an input method's window
- [x] K18 Focus and text fields from code (for the editor's panels and dialogs)
- [x] K19 A sheet that stays open over what it lies on
- [x] K20 The room for what floats ([#573](https://github.com/EST2374/kpui/issues/573))

**K18 · Focus and text fields from code** (for the editor; `examples/editor/FEEDBACK.md` 14,
27 and 56 to 58).
- The editor's panels and dialogs want what IntelliJ's do: the focus goes into the code when
  a row of a tool window is opened, a field that is asked for again has the focus again, a
  field opens with its text selected, and a field keeps its own keys when the view adds one.
  None of them could be said from a view: `Window.focus` takes an `ElementId`, which a view
  does not know.
- **Focus handles, done** (2026-12-22). `FocusHandle`, kept in a view and given to an element
  with `trackFocus(handle)`, as a `ScrollHandle` is: `focus()`, `blur()`, `isFocused`,
  `containsFocus`. A request for an element that is not shown waits for the frame that paints
  it and is dropped when focus went elsewhere before; focus follows a handle's element to
  another id, as GPUI's focus belongs to the handle. On the way: a popover that opens on an
  `autoFocus()` element lost the place focus returns to. `FocusHandleTest`, `SelectTest`, the
  guide's "Focus and keys". The editor: `CodeView.focus`, Enter on a row of Find in Files,
  Usages or Problems, the focus going with the file in front, and Find in Files' field.
- **A field that opens selected, done** (2026-12-22). `TextInput.selectAllOnFocus()` selects
  the text whenever the field takes focus by a key or from code (Tab, a popover that opens,
  `autoFocus()`, a `FocusHandle`), also text a handler put into it in the same breath; a
  press that brings the focus places the caret, a long press keeps its word.
  `SelectAllOnFocusTest`, the guide's "Text entry". The editor's rename field and Go to Line
  open with the old name and the caret's place selected.
- **A field keeps its own keys, done** (2026-12-22). `onKeyDown` and `onFocusChange` on a
  `TextInput` are kept beside the field's own handlers, where they replaced them before: the
  caller gets a key first, what it passes on is the field's, and what the field does not use
  goes on to the elements around. `TextInputHandlersTest`, the guide's "Text entry". The
  editor's Find in Files has its Down into the matches again. Not done: the pointer handlers
  of a field, which a view's `onMouseDown` still replaces.

**K19 · A sheet that stays open over what it lies on** (for the maps; `examples/apps/FEEDBACK.md` 196).
- A popover's `sheet` is a dialog: a scrim, the focus inside, closed by a tap beside it. The
  maps' sheets are not. The list of routes and the card of a place lie over the map and leave
  it usable, rest at more than one height, and are thrown down or kept. The maps followed the
  finger by hand for each of them (`SheetDrag`), four times.
- **Done** (2026-12-27). `standingSheet(stops, stop, onStopChange) { … }` in `kpui-core`, beside
  the pager, whose way of painting its content elsewhere it shares (`pushChildTransform`): a
  drag costs no layout. It lies along the foot of the `relative()` box it is in, as tall as
  what it holds unless it is given a height.
- A stop is how much of the sheet shows where it rests: pixels (a header's height) or a part
  of its own height. The stop is controlled state, as a pager's page is: a release reports the
  one it decided on, the nearest, or after a flick the next one that way, and a caller that
  refuses sees the sheet go back. A stop set from outside takes it there on a `Spring`.
- Past its last stop it gives 20 px at the most. With `onDismiss` it goes on down instead and
  asks to be closed; `open = false` lets it leave below the edge, where nothing of it is
  painted and what it holds keeps its state, and `true` brings it up. It comes up that way
  when it first shows, unless the system asks for less motion.
- A list in it scrolls, but a finger moving up raises the sheet first while it can rise, and
  one moving down lowers it once the list is at its top, as the sheets of map apps do. This
  is the one place where an element around a list comes before it; without it a list in a
  sheet at half its height took every finger (`Window.canScroll`).
- The maps' four sheets are built on it and `SheetDrag` is gone. `StandingSheetTest` has 22
  cases: the stops, coming up, the drag without a jump, the nearest stop and the flick, a
  refused report, the ends that give, the throw and its refusal, closing from outside, a
  button that is not pressed, the list and the sheet taking turns, and the mouse.
- Not done: the keyboard (its caller gives the header an `onClick`), a wheel over the header,
  and a stop named after the header's own height, which the maps do not need since they
  know theirs.

**K20 · The room for what floats** (C2 of the apps' roadmap; `examples/apps/FEEDBACK.md` 87 and 146).
- A snackbar, an undo bar, a paste bar and a notice float over a screen and must stay clear of
  the system's bars, the keyboard and the app's own bars at the foot. Eight apps worked that
  out with numbers, `bottom(BAR + safeArea.bottom + 16)`, or with a `relative()` box without a
  height just before their bar. The numbers were wrong as soon as a bar changed its height or
  the keyboard came, and a picture showed it where a test would not.
- **Done** (2026-12-28). `floating { }` in `kpui-core` adds a box that the window places in its
  room for floating things by the box's own insets, and `Div.keepClear()` (after Android's
  `View.setPreferKeepClear`) makes a bar one of those that the room leaves out. The room is the
  window less the safe area, keyboard included, less the visible bars that keep clear and lie
  along one of its edges; it comes from the frame's hitboxes, so bars in views kept from the
  last frame count, and the box is laid out after the tree, so it follows a bar in the same
  frame ([ARCHITECTURE.md](ARCHITECTURE.md), "The room for floating things").
- It is a popover that is always open (`Placement.Floating`), below every other one: a
  dialog's scrim covers it. It takes no focus, holds no Tab, is closed by nothing but its
  caller, and comes in and goes out with motion.
- `navigationBar` and `topBar` keep clear, and the floating `snackbar` floats in the room. The
  calendar, chat, files, gallery, Isle and notes lost their numbers and their boxes for it; the
  chat's composer, the notes' bar under a note and the photo viewer's bar keep clear.
  `FloatingTest` (ten cases: the bars, the keyboard, sides and tops, a hidden bar, a kept view,
  presses, Tab, a dialog over it, the motion) and `SnackbarTest`.
- Not done: what floats does not move out of the way of another floating box (a snackbar and a
  floating button side by side say `right(96.px)`), and floating boxes inside a page popover
  stay clear of the bars of the tree under the page as well.

**K15 · A view in an input method's window** (for the keyboard W10).
- A keyboard is an `InputMethodService`, not an activity: its view comes from
  `onCreateInputView`, lives in the system's input method window at the bottom of whatever
  app has focus, and stays alive across apps for hours. `KpuiView` must work there: never take
  focus or ask for a keyboard itself, report the height it wants and the part that covers the
  app (`onComputeInsets`), follow the system's light or dark mode and its insets, hold several
  fingers at once without I4's gestures taking them for a pinch, and get a touch to
  `commitText` within the frame it came in, with little memory. Tests drive a window of
  keyboard size with a fake `InputConnection`; the PR measures touch-to-commit.
- **Done** (2026-12-21). `Div.onTouch { }` takes the fingers that come down on an element one
  by one, as `TouchEvent`s (`Down`, `Move`, `Up`, `Cancel`, with the host's pointer id), at the
  moment the host reports them: several at once, each staying with its element wherever it
  moves, none of them a click, a scroll or part of a pinch. A handler that calls `propagate()`
  on `Down` passes the finger on, in the end to the window's gestures. `Div.inputMethodArea()`
  marks the keys, `Window.inputMethodArea()` gives the rectangle around them, and
  `Window.contentHeight(width)` how tall the content wants to be. `KpuiView.isInputMethod`
  makes the view an input method's: not focusable, no keyboard of its own, no input
  connection, measured to its content (a first frame is laid out in `onMeasure`, a change of
  height measures again after the frame), the safe area from the input method's window; and
  `KpuiView.computeInsets` fills `InputMethodService.Insets` from the marked area, so a key's
  preview above it neither pushes the app up nor takes its touches. `InputMethodViewTest`
  drives a keyboard of two rows with a fake connection: a key writes within its touch before
  any frame, overlapping fingers write in order and start no pinch, a finger stays with its
  key, a cancel reaches every finger, a passed-on finger clicks.
  `examples/android`'s `KeyboardService` is the check (letters, space, backspace, a preview
  above the finger), in a process of its own (`:keyboard`) since the safe area is one per
  process. On the emulator (Android 16, kpui's Settings search): touch to `commitText` 1 ms
  (5 to 7 ms for the first and after a pause), 44 MB PSS for the keyboard's process; the app
  stays where it is while a preview shows. Not done: a measurement on the S24, and a light
  look of its own for the navigation bar under the keys (the system draws it over the
  keyboard's padding).

**K4 · Haptics** (for the launcher, the dial pad and the keyboard W10).
- `Window.performHaptic(kind)`, which a host maps to `View.performHapticFeedback` and which
  does nothing on the desktop. A long press, a drop and a page snap should be felt.
- **Done** (2026-12-21). `Haptic` names the kinds the platform knows: `KeyPress`,
  `LongPress`, `Tick`, `Drop`, `Confirm`, `Reject`, `TextHandleMove`; `WindowHost.performHaptic`
  defaults to nothing. `KpuiView` maps them to `HapticFeedbackConstants` (`SEGMENT_TICK`,
  `CONFIRM`, `REJECT`, `GESTURE_END` where the phone has them, an older constant where not),
  and Android leaves them out while touch feedback is off in the settings. The window plays
  `LongPress` when a long press is taken, `pager` plays `Tick` when a release snaps it to
  another page; the launcher's drop and the dial pad's keys call it themselves.
  `HeadlessWindow.haptics` records what a finger would have felt (`TouchTest`, `PagerTest`,
  `LauncherTest`). Not done: the browser's `navigator.vibrate`, and a check on the S24 of
  how each kind feels.

**K14 · Terminal grid** (for the launcher's terminal page H13c, and the editor's terminal).
- An element that draws a grid of monospace cells (character, foreground, background, bold,
  italic, underline, inverse) from a kept buffer, with a scrollback, a cursor, selection, and
  keys and text input turned into bytes for a program. The VT/ANSI parser (cursor moves,
  erase, SGR colours up to 24 bit, the alternate screen, bracketed paste) is common code with
  unit tests, apart from the element. A full screen of 80×40 cells paints without allocating,
  like `Text`.
- **Done.** `Terminal` (an `Entity`) is the model: `write(bytes)` takes what a program prints
  (UTF-8, a character or a sequence cut off at the end of one call is finished by the next),
  `onSend` gets what goes back (keys, typed text, pastes, answers to `CSI 6 n` and `CSI c`),
  `onResize` the new size. The parser is Paul Williams' state machine for DEC's terminals:
  C0 controls, ESC and CSI sequences with private markers, intermediates and colon
  sub-parameters, OSC 0 and 2 (the title, `Terminal.title`), DCS, SOS, PM and APC skipped to
  their end. It does cursor moves and addressing (with origin mode), erasing in line and
  display (with the background colour, as xterm does), inserting and deleting characters and
  lines, scroll regions, scrolling, tab stops, saving the cursor, autowrap with xterm's
  pending wrap, insert mode, SGR with 16, 256 and 24-bit colours and every attribute, the
  alternate screen (47, 1047, 1049), DEC's line drawing set, the cursor's shape (DECSCUSR),
  cursor keys in application mode, bracketed paste, focus reports and the mouse (1000, 1002,
  1003, in the old form and SGR's 1006). Wide characters take two cells and combining marks
  join the cell before, by a small `wcwidth` of its own. Lines are objects that scrolling
  moves, and a line's id changes with its content, so a grid knows what it drew already. The
  scrollback is a ring of lines that are used again. A lower screen moves its top lines into
  the scrollback and a taller one takes them back. Another width wraps the lines anew
  (2026-12-20), the scrollback's too: the lines one line of the program was wrapped over are
  put in a row and broken at the new width, so a narrower screen loses nothing and a wider one
  joins what it broke. The cursor stays on its character (behind a full line it waits to
  wrap, as after printing that line), a wide character goes to the next line whole, a
  background up to the edge makes no line of its own, and what no longer fits on the screen
  goes into the scrollback as with a lower screen. A line that was not wrapped and fits is
  kept as it is, so the cost is that of the lines that change. The alternate screen is cut
  instead, since its program draws it again. A grid drops its selection, whose lines' numbers
  were of the lines before.
  `terminalGrid(terminal) { }` is the element: it makes the terminal as large as its box,
  draws backgrounds as one box per stretch of a colour, shapes a line's text once per stretch
  of a style and puts every glyph into the cell of its character (a font's fallback glyph is
  seldom one cell wide), and draws the cursor (block, underline or bar; hollow without the
  focus, with the character under a block in the background's colour), the selection,
  underlines and strike-throughs. A line it drew before is drawn from what it kept, also after
  it moved to another row, so a frame of a full screen that only moved the cursor allocates
  nothing (`TerminalSkiaTest` measures it with Skia's fonts) and one with a new line shapes that
  line. Keys go through `Terminal.press` (xterm's sequences, with modifiers as `CSI 1 ; m`),
  text through `type`; Alt with a letter is sent once although a desktop host types the
  letter too. Control+Shift+C copies, Control+Shift+V and Shift+Insert paste, Shift+Page
  Up/Down and the wheel scroll the scrollback (on the alternate screen the wheel sends arrows,
  as xterm's `alternateScroll`); a drag selects, a double click a word, a triple click a line,
  and a program that asked for the mouse gets it unless Shift is held. Output while scrolled
  back leaves what is shown in place. `TerminalPalette.Dark` and `Light` in kpui's colours.
  The cursor blinks (2026-12-19) while the grid has the focus: lit for half a second, dark
  for as long, and lit again from the start whenever it moves or its line changes, so it shows
  while a program prints and while one types. A program that asks for a steady one gets it
  (DECSCUSR's even shapes, private mode 12; `Terminal.cursorBlinks`), and `cursorBlink(false)`
  on the grid keeps it steady for everyone.
  The grid draws line-drawing and block characters itself (2026-12-19, `TerminalBoxes.kt`):
  Unicode's Box Drawing block without its three diagonals, and the Block Elements. A font's
  glyphs for them fill a cell only at the line height the font was made for, so frames showed
  hairline gaps between rows, grey lines where an outline lay between pixels, and corners
  that missed their lines. Now a light line is as wide as the underline in whole pixels, a
  heavy one twice that, a double one two light lines with one's width between them, all in
  the middle of the cell and with every edge on a device pixel; a line that goes through a
  cell is one box, and where lines of different kinds meet, each ends at the other's edge
  (a table of the four arms of every character, checked against the characters' Unicode
  names on the JVM). Dashes keep their rhythm across cells, a rounded corner is a quarter of
  a rounded border cut to its cell, halves, eighths and quadrants are boxes, and a shade is
  the cell filled with the colour let through by a quarter, a half or three quarters. In the
  line's text these characters are gaps, they take the cell's colours like any other, and one
  under a block cursor is drawn again in the background's colour. A steady frame still
  allocates nothing.
  64 cases in `TerminalTest`, 21 in `TerminalGridTest`, 11 in `TerminalBoxesTest`, 3 in
  `TerminalBoxNamesTest`, 5 in `TerminalSkiaTest` (glyphs in their cells, pictures in
  `kpui-core/build/terminal/`, allocations). Not done: hyperlinks
  (OSC 8), sixel pictures, an input method's composition shown at the cursor, the sextants and
  other shapes of Symbols for Legacy Computing, Powerline's separators, and a pseudo-terminal:
  the host runs the program (on Android Termux's session, H13c). After another width a grid
  that is scrolled back stays as many lines from the end, not on the same text.

**K2 · Platform views.**
- An element reserves a box for a native view, keyed by an id. After each frame the window tells
  the host which boxes there are, with their bounds and the part the clips leave, and the host
  places the native views there. Desktop and native hosts have none; the element shows what the
  app paints in its place.
- A native view draws above the whole canvas, so a box is hidden while kpui content covers it:
  a drawer, a scrim, a popover, a dragged item.
- On Android `KpuiView` becomes a `ViewGroup` that places and clips its children after each
  layout. Input inside a box goes to the native view.
- Tests: `WindowTest`.
- **Done** (ARCHITECTURE.md, "Platform views"). Covering is found from the paint order: the
  element writes a marker into the scene after its children, and whatever is drawn after the
  marker over the visible part hides the box. Cached views and popovers need nothing extra.
  The window shares a press on a shown box with the elements around it, as Android's
  `onInterceptTouchEvent` does, so the launcher's long press and page swipe keep working over
  a widget; `holdPress()` takes the press from the native view. Beyond the design: the opacity
  of the layers around a box reaches the native view, and TalkBack finds the shown native
  views. Nine cases in `WindowTest`. Not done: rounded clips (a native view is clipped to a
  rectangle), and a native view that is partly covered is hidden as a whole.

**K8 · Loading images.**
- A gallery shows thousands of pictures that arrive late: decoded off the UI thread at the
  size they are drawn at, a placeholder meanwhile, the element drawn again when its picture
  arrives, a cache with a limit in bytes, and the work cancelled for rows that left before
  their picture came. Decoding is platform code; the cache, the placeholder and the cancelling
  are common, so the desktop and the tests have them too.
- **Done.** `ImageRequest` names a picture (`key`) and decodes it to cover a size
  (`load(width, height)`, a suspend function that switches to a background dispatcher itself).
  `img(request)` makes a `LoadedImg`, a `Div` whose background is the placeholder and over which
  the picture is drawn, cut to fill by default (`fit`). It asks `Kpui.images`, an `ImageLoader`
  shared by all windows, for the picture at its box's size in device pixels. The loader runs
  four loads at a time (`parallel`), the ones asked for last first, and starts them after the
  frame that asked, so a fling loads where it stopped. It keeps the pictures up to `maxBytes`
  and drops the ones used longest ago. A picture that came smaller than asked is the whole
  picture and is not asked for again; a box that grew asks for a larger one and shows the small
  one meanwhile. When a picture arrives, the waiting elements are invalidated (`Window.invalidate`),
  so a cached view draws again without `render`. An element that goes away lets go of its load
  through the new `ElementState.onDrop`, which the window calls when it drops the element's
  state; a load nobody waits for any more is cancelled. `dev.kpui.android.ContentImage` decodes
  a `content://` URI with `ImageDecoder` on Android 9 and later (EXIF orientation and HEIF
  included, software bitmaps) and `BitmapFactory` with the EXIF orientation applied before. With
  `thumbnail`, it uses `ContentResolver.loadThumbnail` on Android 10 and later, cancelled
  through a `CancellationSignal`. The first `KpuiView` sets the limit to a quarter of the
  app's memory class (64 MB at most) and clears the cache on `onTrimMemory`.
  `dev.kpui.desktop.FileImage` reads a file and scales it with Skia. Ten cases in
  `ImageLoadingTest`. Not done: other formats than PNG, JPEG, WebP and GIF on the native
  desktop, a fade-in, and tiles of very large pictures (K9).

**K9 · Zoom and pan.**
- A container a pinch zooms and a drag pans, as a photo viewer's picture:
  `zoomPan(maxZoom = 5f) { … }`. It lives in `kpui-core`, beside the pager, whose edge handoff
  it shares (APPS-ROADMAP.md's K9 planned the container; the viewer's tiles of very large
  pictures stay with the viewer, G2).
- A zoom and a pan are paint, not layout: the content keeps its nodes, and the container moves
  and scales what its children paint through a paint transform (`Div.pushChildTransform`), the
  way the pager's drag moves its row of pages. What is painted and what a press grabs stay
  together: hitboxes come from the boxes painted, so a press lands on the picture as it shows.
- The gesture: a pinch zooms about the point between the fingers and stops at 1 and `maxZoom`,
  a double tap zooms one step about the tap and a second goes back, a drag pans and
  rubber-bands past the edges, and a lift glides the picture back to where its content covers
  the box. At a zoom of 1 the drag belongs to the container around it; zoomed in, it is the
  viewer's until the picture's edge, where it hands the press to the pager
  (`Window.handPressOver`), whose drag begins where the finger is and turns the page as any
  other drag of it would.
- Paint transforms compose: a zoom inside a pager's page inside a zoom paints right, and
  `Styled.translate(x, y)` moves a single element's paint the same way, without laying it out
  again (the `translate` FEEDBACK and launcher 10 ask for).
- **Done.** `ZoomPan` with the paint-transform plumbing in `Window` (`pushPaintTransform`,
  `transformedBounds`, `untransformedX`) and `translate` on `Styled`; eight cases in
  `ZoomPanTest` (the pinch, its limits, the double tap, the pan's rubber band and glide, the
  handoff at both zooms, the hitbox, the translate) beside the pager's nine. Not done: the
  tiles a 200 MP picture needs once zoomed in (the viewer's `BitmapRegionDecoder`, with K8's
  cache).
- **With a mouse** (2026-12-26). Ctrl and the wheel zoom about the pointer, a notch by a
  quarter whatever distance the platform gives it, glided to; smaller steps are a touchpad's
  pinch, which browsers send as the wheel with Ctrl, and follow the fingers without a glide. A
  double click does what a double tap does. Zoomed, the wheel alone moves the content to its
  edge, and from there on, as at a zoom of 1, it is for the container around. Four more cases
  in `ZoomPanTest`. Not done: keys for the zoom, and a touchpad's pinch on the JVM and the
  native desktop, where AWT and SDL do not tell of it.

**K6 · System notifications.**
- Notifications in the system's status bar and shade, posted from common code, with buttons,
  a reply that takes text, and a tap that opens the app at the place the notification names.
  Android with channels and `RemoteInput`; the desktop with `org.freedesktop.Notifications`
  on Linux and the tray elsewhere.
- **Done on Android** (ARCHITECTURE.md, "Notifications"). `Kpui.notifications` (`Notifications`)
  posts, replaces and cancels a `Notification` by its id; each has a `NotificationChannel`
  (Android's channels, which the user mutes or changes on their own), `NotificationAction`s
  (with `reply` for a text field) and a `NotificationStyle`: text, a conversation
  (`MessagingStyle`) or a call (`CallStyle` from Android 12, plain buttons before). What the
  user does comes back as a `NotificationResponse` to the handler of its channel
  (`onResponse`); a response that comes before its handler waits, since a reply can start the
  process anew without a window. The host is `NotificationHost` (experimental):
  `AndroidNotifications` in `dev.kpui.android`, which `KpuiView` installs when none is set,
  with `KpuiNotificationReceiver` in kpui-core's manifest for the buttons and the tap as an
  activity's pending intent (Android 12 refuses activities started from a notification's
  receiver; `AndroidNotifications.handleIntent` hands the tap on). Tests set a
  `RecordedNotifications`; six cases in `NotificationsTest`. The phone app's call notification
  (T3) moved onto it: checked on the emulator (Android 17) with incoming calls answered and
  declined from the notification, and hung up from the ongoing one, beside a build of `main`.
  The name of the roadmap's sketch, `Kpui.notify`, became `Kpui.notifications.post`, next to
  `Kpui.images`, since `notify()` already redraws an entity.
- **The Linux desktop followed** (2026-12-29), on the JVM and in native programs from one
  implementation: `FreedesktopNotifications` over a small D-Bus client in common code (`Bus.kt`),
  installed with `DesktopNotifications.install(app, name)` or `NativeNotifications.install`.
  Buttons and clicks come back as responses, a conversation shows its messages and its picture, a
  reply has its field where the desktop offers one (KDE's `inline-reply`). Nine cases in `BusTest`,
  fifteen in `FreedesktopNotificationsTest` with a made-up desktop, and on a real `dbus-daemon` of
  the tests' own three in `DesktopNotificationsTest` and one in `NativeNotificationsTest`. The
  messenger dropped its own host, which started `notify-send` once per notification.
- Not done: Windows, macOS and the browser (the Notifications API), group summaries, and raising
  the window after a click on Wayland, which takes the desktop's activation token
  (`ActivationToken`, not read yet). KDE's field was tried with messages only, not on a KDE desktop. Pictures and conversations came with S5 (2026-12-14):
  `NotificationMessage.senderIcon`, and `NotificationStyle.Conversation`'s `key` and `icon`,
  which make it a conversation of its own in Android's shade and settings (a long-lived
  shortcut); a reply was tried on the emulator there.

**K7 · Secrets and settings.**
- A place to keep a session's access token and a store's key that no other app can read
  (Android's Keystore, the Secret Service on Linux; the Keychain and the Credential Manager once
  those platforms have windows), and its plain half: a small key-value store for settings, so no
  app writes its own text format again (FEEDBACK.md, launcher 7 and apps 50).
- **Done** (ARCHITECTURE.md, "Settings and secrets"). `Kpui.settings` (`SettingsStore`) keeps
  strings by key with typed calls (`int`, `long`, `float`, `double`, `boolean`, `lines` with
  any text in an entry), in stores by name (`Kpui.settings("notes")`), read once and written on
  every change through a `SettingsHost`: one `SharedPreferences` file per store on Android, a
  properties file per store on the JVM desktop, memory elsewhere; `SettingsStore.inMemory` for tests
  and previews. `Entity.saved(key, initial)` is a `state` property kept there (FEEDBACK.md,
  apps 55), for strings, numbers, switches, and any type with `encode` and `decode`.
  `Kpui.secrets` (`Secrets`) reads, writes and deletes secrets in suspend calls:
  `AndroidSecrets` encrypts each with AES-GCM under a key in the Android Keystore, bound to its
  name, and drops what no longer decrypts (a backup on another phone); `SecretServiceSecrets`
  goes through `secret-tool` to GNOME Keyring or KWallet. Without a place, `write` throws
  `SecretsUnavailableException` instead of keeping the secret in plain text. On Android both
  work without setup, also before any window: `KpuiInitProvider` (kpui-core's manifest) hands
  over the application's context at the process's start. A desktop program names itself with
  `DesktopStorage.install(app)`. Eight cases in `SettingsTest` (common), six in
  `DesktopStorageTest`, one of them against a real Secret Service: a GNOME Keyring on a D-Bus of
  the test's own, skipped where the programs are missing. The example apps moved onto it (their
  `SettingsStore`, `PreferencesSettings` and `FileSettings` are gone, the files and so the saved
  values stay), the calculator's degrees and the phone's page are `saved` properties, and the
  editor keeps the computer's token in `Kpui.secrets`, moved there from its preferences on the
  first start. Checked on the Galaxy S24 (release builds, `install -r`): the calculator's history
  from before K7 was there and a new entry survived a reinstall; a build of `main` saved the
  editor's token in its preferences, the K7 build over it moved the token into the Keystore and
  connected, and after the process ended, a fresh editor connected by itself with the token from
  `Kpui.secrets`, again after a force-stop.
- The browser followed: `BrowserStorage.install(app)` keeps the settings in the page's
  `localStorage` (`LocalStorageSettingsHost`); it has no place for secrets.
- The native desktop followed (2026-12-27): `NativeStorage.install(app)` in kpui-native keeps the
  settings in the JVM's files (`FileSettingsHost`; the properties format in common code,
  `PropertiesText`, held against Java's own class with 300 made-up files in each direction) and the
  secrets in the JVM's keyring entries (`SecretServiceSecrets`). It starts `secret-tool` as the JVM
  does instead of linking libsecret, which this item first named: a program then starts where
  the library is missing, and the ARM64 sysroot needs no further packages. Six cases in
  `NativeStorageTest`, four in `SecretServiceSecretsTest`, one of them against a GNOME Keyring on
  a D-Bus of the test's own. Windows gets the files (`%APPDATA%`), compiled there only.
- Not done: the Keychain and the Credential Manager with
  M5b, and the editor server's own token, which stays in a file only its user can read: it runs
  over SSH too, where no keyring is unlocked.

**K10 · Asking the platform and waiting for its answer.**
- Runtime permissions, roles, the system's confirmation dialogs and activities started for a
  result, as one `suspend` call a handler or a model awaits: `window.ask(request)`.
- On Android `KpuiView` (or a small helper in `dev.kpui.android`) receives the callbacks, so
  an activity routes no `onActivityResult` by request codes; the desktop answers at once; the
  tests answer what the test says.
- **Done.** `PlatformRequest<A>` in common code with `PermissionRequest` (an answer per
  permission: granted, denied, or denied for good) and `RoleRequest`; `dev.kpui.android` adds
  `ActivityResultRequest` and `IntentSenderRequest`. Each request has a `fallback`, which hosts
  without it answer (the desktop, the native and web hosts: permissions granted, no roles).
  `Window.ask` asks one question at a time, since Android refuses a second permission dialog
  while one is open, and a cancelled caller drops its answer. On Android, what is known
  without asking is answered at once; the rest goes through `KpuiRequestActivity`, an
  invisible activity in kpui-core's manifest that starts the system's dialog and finishes with
  its answer, so the app's activities need no code at all. "Denied for good" comes only
  from a request that asked: a refusal without the system's rationale. A look without asking
  cannot tell it from a permission never asked for (both have no rationale, and a reset in the
  settings clears it), so it says denied, and the next request finds out without a dialog. `HeadlessWindow.answerRequests` answers
  in tests, or keeps the requests open (`openRequests`, `answer`) to check what the app shows
  meanwhile; five cases in `PlatformRequestTest`. Checked on the Galaxy S24: granting, a first
  refusal (denied), a refusal Android fixed (denied for good, and denied again after a reset in the settings), a role check and the app's page
  in the settings as an activity result, with the app visible under the system's dialog.
  Not done: the launcher's widget binding still routes its results by hand (it moves to
  `ActivityResultRequest` with the next launcher change).

**K5 · Picking and sharing files.**
- `Window.pickFiles(types, multiple)` returns the files' names, sizes and a way to read their
  bytes. Android uses the system's document picker (`ACTION_OPEN_DOCUMENT`), the JVM AWT's or
  the portal's file dialog, and native SDL's dialog. An app also receives files shared to it
  (Android's `ACTION_SEND`) and can share files with other apps.
- **Done** (built on K10's `PlatformRequest`). `PickFilesRequest` and `ShareFilesRequest` ride
  the hosts' existing `ask` plumbing, so no new activity or callback: Android's request goes
  through `KpuiRequestActivity` with `ACTION_OPEN_DOCUMENT`, `CATEGORY_OPENABLE`,
  `EXTRA_MIME_TYPES` and `EXTRA_ALLOW_MULTIPLE`, and keeps the document grants for as long as
  the app runs. The answer's `PickedFile(name, size, type)` reads its bytes in a suspend
  `read()`, which leaves the UI thread for the read (an expect per platform: `Dispatchers.IO`
  on the desktop and Android, the default dispatcher on native, a direct call on the web).
  `Window.pickFiles(types, multiple)` and `Window.shareFiles(files, subject)` are suspend
  `Window` extensions in common code, so the calls look the same everywhere. The desktop's
  dialog is a Swing `JFileChooser` rather than AWT's `FileDialog`, whose GTK peer ignores the
  chosen filters; the mime types translate through a common table (`knownExtensionsOf`,
  `filterNameOf`, public for the hosts), which shows every file for a kind it does not know.
  The native dialog is SDL's `SDL_ShowOpenFileDialog`, dispatched to the loop thread when the
  app asks from another one. Sharing hands a `SharedFile` (from bytes, a `PickedFile` or the
  platforms' own data) to the system's chooser; on Android the bytes are staged into the app's
  cache first and served read-only by `KpuiShareProvider` (`content://<package>.kpui-share/...`,
  in kpui-core's manifest, `exported=false`, grants per share), so the receiving app gets its
  own grant and the staged copy is what it reads. `AndroidFiles.received(intent)` turns an
  `ACTION_SEND` or `ACTION_SEND_MULTIPLE` with `EXTRA_STREAM` into `PickedFile`s, for an app
  that is started from a share. Five cases in `FilesTest` (K10's headless plumbing: the answer
  reaches the model, the fallback, sharing, the one-at-a-time queue, the filter table); the
  dialogs themselves are checked on the platform, not in the headless tests, and the Android
  round-trip was not driven on a phone for this item.
- The browser came later: a file input, which browsers open for some seconds after a press or a
  key, long enough for a handler's `launch`, and `navigator.share`, or a download where the
  browser shares no files of that kind (`BrowserFiles.kt`, `BrowserFilesTest`).
- Not done: a saver (`ACTION_CREATE_DOCUMENT`, SDL's save dialog), and sharing *into* an app on the desktop
  (none has a share sheet).

**K11 · A pager.**
- Pages side by side that a drag follows and a fling turns, as a launcher's home pages or a
  photo viewer's pictures: `pager(count, page, onPageChange) { index -> … }`. It lives in
  `kpui-core`, beside the lists, whose windowing and keyed reuse it shares — the lists are
  there, and only core reaches `children` and the keys a page keeps (APPS-ROADMAP.md's K11
  planned the component for `kpui-components`).
- Only the pages near the shown one are built, as a list's rows are, so tens of thousands of
  pages cost no more than the few in view, and a page is built once while it stays near the
  position.
- The page index is controlled state, as an input's value is: a `page` set from outside jumps
  there at once, and a release reports the page it decided on through `onPageChange`, which a
  caller that keeps its own page takes and one that refuses sees the pages go back.
- A drag follows the finger and stops at the first and last page. On release a flick
  (`TouchSettings.minFlingVelocity` and faster) turns one page in the flick's direction, a slow
  release keeps the page the position is more than half into, and the glide to where it goes
  takes as long as the finger's speed suggests, within 280 ms.
- The pages' layout does not follow the drag: they keep their nodes, and paint moves the row,
  as a scroll container's offset moves its content, through the paint transform `pushChildTransform`
  on `Div` (K9 made it the one way a container paints its children elsewhere).
- **Done.** `Pager` with the snap's rule on its own (`snapTarget`) and nine cases in
  `PagerTest`: what is shown and built, a controlled jump, the drag and the flick, a refused
  report snapping back, the edges, a page built once while it stays near, and the snap's rule.

### Actions track (A)

- [x] A1 Typed actions and key contexts ([#2](https://github.com/EST2374/kpui/issues/2))
- [x] A2 Menus and command palette ([#12](https://github.com/EST2374/kpui/issues/12))

Today a shortcut is a string on a `Div` (`onKey("ctrl-s") { save() }`, matched in
`Window`'s key dispatch). An editor needs what GPUI builds on: commands that exist as values,
key bindings that can be changed, and the same command reachable from a key, a menu and a
palette.

**A1 · Typed actions and key contexts.**
- An `Action` is a value (`object Save : Action`, `data class GoToLine(val line: Int) : Action`)
  with a name for keymaps and the palette.
- Elements declare a key context (`keyContext("Editor")`) and handle actions
  (`onAction<Save> { }`); a handler consumes the action unless it calls `propagate()`, like
  events.
- A `Keymap` binds keystrokes, including sequences (`"ctrl-k ctrl-s"`), to actions, optionally
  only inside a context (`"ctrl-s" to Save in "Editor"`). When a key arrives, the window walks
  the focus path from the focused element to the root, finds the deepest binding whose context
  matches and dispatches its action along the same path. Later keymaps override earlier ones, so
  an app's defaults can be overridden by the user's.
- `Window.dispatch(action)` sends an action without a key: menus, the palette and tests use it.
  `Window.availableActions()` lists what the focus path handles, for the palette and for menus
  to grey out entries.
- `onKey(String)` stays as a shortcut for a one-off binding and is documented as such.
- Files: a new `Actions.kt` in kpui-core, key dispatch in `Window.kt`, `Keystroke` in
  `Events.kt`.
- Tests: `WindowTest` (context matching, deepest binding wins, sequences with a timeout,
  propagation, `dispatch` without focus).

Done as designed, with these decisions (ARCHITECTURE.md, "Actions and key bindings"):
Kotlin's `in` cannot build a binding (it returns a Boolean), so contexts are written
`bind("ctrl-g", GoToLine(1), context = "Editor")` or inside `context("Editor") { }`. Process-wide
bindings live in `Kpui.keymap`, a window's own in `Window.keymap`, which count as later. A
context was one word at first; GPUI's predicates followed on 2026-12-19: `Editor && !ReadOnly`,
`a || b`, parentheses, `mode == insert` and `mode != insert` for a context with a value
(`keyContext("mode", "insert")`), and `Workspace > Editor`, with "not" said of the whole focus
path and `>` meaning anywhere around, as Zed has them since it found the per-element reading
surprising (ARCHITECTURE.md). At each element of the focus path its `onKey`, then the bindings of
its context, then its `onKeyDown` get the key, so an element's own keys beat the bindings
around it, and keys the focused element uses by itself (typing into a text field, Enter or
Space on a button) go to no binding. `Keymap.unbind` removes a default. `Window.isActionAvailable` and
`keyBindingsFor(action)` are there for A2's menus.

**A2 · Menus and command palette.**
- A context menu and a menu bar in `kpui-components`, built on I3, whose entries are actions and
  show their bindings from the keymap.
- A command palette component: fuzzy search over `availableActions()`. That lists action
  types, and an `object` action's instance cannot be found from its class in common code, so
  the palette needs instances from somewhere: the keymap's bound actions, or a registry of
  commands with their names, to be decided in A2.
- Native menu bars (macOS) are out of scope here; note them for M5b.

Done (ARCHITECTURE.md, "Actions and key bindings"): `MenuScope.action(Save)` in `menu`,
`contextMenu` and the new `menuBar`, and `commandPalette` with `ToggleCommandPalette`. The
palette takes its actions from the keymaps' bindings plus a `commands` list for actions without
a key, which settles the registry question without a registry. Decisions beyond the design:
menus send their actions from `Window.focusBehindPopovers`, where focus was before they opened,
since the popover holds focus; a menu bar's titles keep focus where it is (`Div.keepFocus()`);
`Action.label` and `Keystroke.label()` give the words a menu shows; `Placement.Top` places the
palette.

The rest followed on 2026-12-19. `MenuScope.submenu("Move to") { }` hangs a menu from an entry,
to any depth, with entries of every kind; it needs no state from its caller, since it is a
popover that shows by itself (`popoverOnHover`, which learned to linger, to be opened and
closed by a handler with `Popover.show` and `hide`, and to take focus when asked). Entries and
a bar's menus take a `mnemonic`: a letter that chooses the entry while its menu is open, and
with Alt opens a bar's menu from anywhere in the window; F10 opens the first. Both come
through `Div.onAccessKey`, a key for an element that is on screen but not in the focus path.
The palette highlights the letters that matched. Marks in a text (`Text.underline(start,
end)`, `Text.highlight(start, end, color)`) are what the underlined letter and the highlight
are painted with; they leave the glyphs alone, so letters in another colour or weight still
need styled spans. `MenusTest` (kpui-components) and `MenuPlumbingTest` (kpui-core),
`gallery-submenu.png`. Not done: a tap on Alt alone does not focus the bar (a window gets no
key for a modifier by itself), mnemonics are always underlined instead of only while Alt is
held, a submenu has no "safe triangle" beyond the time it lingers, checked and radio entries,
and a screen reader is not told that an entry opens a submenu.

### View cost track (V)

- [x] V1 Skip kept child views that did not change ([#4](https://github.com/EST2374/kpui/issues/4))
- [x] V2 Virtualised list with rows of any height ([#5](https://github.com/EST2374/kpui/issues/5))

**V1 · Skip unchanged child views.** A container that is laid out again visits every child view,
changed or not ([PERFORMANCE.md](PERFORMANCE.md), "Follow-ups"); in `smallChange` one changed
row among 10 000 costs 4 to 6 ms. Mark the path from a changed view to the root, keep the
layout and the scene slice of each untouched subtree as one unit, and visit only views on a
marked path. Hitboxes of a kept subtree are appended as one block (also the second follow-up in
PERFORMANCE.md). Acceptance: `smallChange` costs within twice of a single row's render on the
JVM and natively, other scenarios no worse; report the M0 numbers before and after.

Done (ARCHITECTURE.md, "Visiting only what changed"; numbers in PERFORMANCE.md, "Skipping
unchanged views"): `smallChange` went from 5.2 to 1.1 ms a frame on the JVM and from 6.0 to 0.95
ms natively, 1.2 and 1.3 times one row; scrolling `bigList` got faster too, nothing got slower.
Beyond the design: a child that got another node is checked against every question its container
asked the old one before the container is laid out again, so a row that changed its text but not
its size leaves the list's layout alone; and views out of sight are not recorded for painting
around them. Hitboxes of a kept subtree are still copied rather than appended as one block,
which is the follow-up in PERFORMANCE.md.

**V2 · Variable-height virtualised list.** `uniformList` needs one row height. Chats, wrapped
code and feeds need GPUI's `list`: rows measured when they come into view, heights cached per
item key, an estimate for rows never seen, the scroll position kept on an item and an offset in
it so that rows changing height above the viewport do not move what is shown. Options to start
at the end and to stick to it while new items arrive (a chat), and to scroll to an item from
code. Tests in `WindowTest`; a benchmark scenario with 100 000 rows of mixed heights.
**Done** (ARCHITECTURE.md, "Virtualised lists"): `list(count, key, estimatedHeight, handle)`
with `stickToBottom()` and `startAtEnd()`, and a `ListHandle` that scrolls to an item, reveals
one or goes to the end. The position is an item and an offset in it; rows are measured in
layout as they come into view, and the scroll offset is set from the anchor's row when the
list is painted, so neither wrong estimates nor rows changing above move what is shown. The
benchmark scenario `feed` scrolls and jumps through 100 000 posts of one to five lines; it has
a Compose twin with a `LazyColumn`.

### Developer experience track (D)

- [x] D1 Reactive props and a stale-read check ([#6](https://github.com/EST2374/kpui/issues/6))
- [x] D2 The window's size as state ([#7](https://github.com/EST2374/kpui/issues/7))
- [x] D3 Themes per window or subtree ([#8](https://github.com/EST2374/kpui/issues/8))
- [x] D4 Finding elements in tests, a virtual clock ([#9](https://github.com/EST2374/kpui/issues/9))
- [x] D5 Inspector overlay ([#10](https://github.com/EST2374/kpui/issues/10))
- [x] D6 One import for the DSL, `center()` that makes a flex container ([#11](https://github.com/EST2374/kpui/issues/11))

From [ASSESSMENT.md](ASSESSMENT.md) and the example apps' `FEEDBACK.md`: what Compose developers
take for granted and kpui does not offer yet. Each item is a branch of its own.

**D1 · Reactive props and a stale-read check.** A parent that passes new data to a child view
today has to put it into a `state` property of the child itself; a constructor argument or a
plain field never updates. Design a supported way for a parent to hand inputs to a child view
that re-renders the child when, and only when, they differ (for example a keyed
`child(key) { Row() }` with an `update { }` block that assigns the child's `state` properties).
Add a debug mode (off in release) that renders a clean view a second time and warns, naming the
view, when the two element trees differ: that turns "render read something that is not state"
from a silent bug into a message. Document both in ARCHITECTURE.md ("State").

**D2 · The window's size as state.** `render` may read the window's logical size and a size
class (compact, medium, expanded, breakpoints in the theme's metrics) as tracked state; reading
it subscribes the view, so only views that read it render on resize. Replaces the `compact` flag
the example apps get from their host.
**Done** (ARCHITECTURE.md, "The window's size"): `windowSize()` and `windowSizeClass()`, with
the breakpoints in `Kpui.breakpoints` rather than the theme: they are about room, the same for
a light and a dark theme, and kpui-core needs them without kpui-components. A resize no longer
renders every view, only those that read the size or (at a breakpoint) the class.
`HeadlessWindow.resize` lets tests make a window narrow; the chat and the music player switch
between their layouts by themselves.

**D3 · Themes per window or subtree.** `ThemeManager` is process-wide. Add a theme per window
and `themed(theme) { }` for a subtree, inherited like text style; components read the nearest
one. Several apps in one process (screenshots, Android activities) then need no resets.
**Done** (ARCHITECTURE.md, "Inherited values" and "Components and theming"): kpui-core got a
general mechanism, `Inherited<T>` with `provide(key, value) { }` and `window[key]`, and the theme
is one such value. `Themes` (light, dark, mode as state) is what a window
(`window.themes`) or a subtree (`themed(themes) { }`, `themed(theme) { }`) has; `ThemeManager`
became the process-wide `Themes`, so a theme switch renders the views that read the theme
rather than all of them. The chat and the music player bring their looks along with
`surface(themes) { }`; the Android activities and the screenshots no longer set or reset
anything. The system-bar look is per window now (`reportContentBehindBars`), which two windows
with different themes need.

**D4 · Finding elements in tests, a virtual clock.** `HeadlessWindow` gains a lookup by element
id and by text (`boundsOf(id)`, `click(id)`, `clickText("Send")`, `find { }`) from the hitboxes
and ids that exist. And a test dispatcher for `Kpui.uiDispatcher` that `HeadlessWindow.advance`
drives, so models with `delay` can be tested through the window. Convert `ComponentsTest`'s
fixed coordinates as the first user.
**Done** (ARCHITECTURE.md, "Testing through a window"): the lookups are common code on `Window`
(`find`, `boundsOf`, `click(key)`, `clickText`, `hoverText`, `shows`), so they work in
`WindowTest` and on the native headless window too; `HeadlessWindow`'s draw the frames around
them. Elements come from the hitboxes, texts from the scene, both with what the clips leave
visible; no match or several fail with a list of what is there. `VirtualClock` is the test
dispatcher, given to a headless window as `clock`. `ComponentsTest`, the screenshots and the
native gallery test no longer click coordinates, and the screenshots stayed the same to the
byte. The example apps' models wait with `delay` instead of keeping their own time, and
`AppsTest` runs them on a `VirtualClock` and clicks labels and ids; the screenshots of the apps
stayed the same to the byte as well.

**D5 · Inspector overlay.** A debug overlay any host can toggle (a key, or an API): outlines of
layout boxes with ids and sizes under the pointer, which views rendered, were laid out or reused
in the last frame and why, and a frame timeline from `FrameStats`. It must cost nothing while
off. This is the first piece of tooling; a preview would need compiler integration and comes
later, if at all.
**Done** (ARCHITECTURE.md, "The inspector"): `window.inspecting` and the action
`ToggleInspector`, which the examples bind to Ctrl+Shift+I. The reasons come from where the
window decides to render or lay out a view, the boxes from paint, the timeline from
`FrameStats`. Off, it is a null check in those places; the M0 benchmarks are unchanged, to
the byte in allocation. On, every view paints in every frame, so that its boxes are known. The
screenshots have one more, `gallery-inspector.png`. Left for later: measuring padding and
margins in the outline, and picking a box with a click to keep it.

**D6 · One import, a flex-making `center()`.** Styling functions are top-level extensions, so a
view file imports dozens of them. Offer one package to import with `.*` for the whole DSL
(core and components) and use it in the examples. And let `center()`, `items*()` and
`justify*()` turn a block into a flex container instead of doing nothing (the most common mistake
in the example apps); say so in their KDoc. `LayoutTest` covers the new behaviour.
**Done** (ARCHITECTURE.md, "Components and theming"): kpui-components moved into the package
`dev.kpui`, so `import dev.kpui.*` is the whole DSL; a package can span modules in Kotlin, and
the components' names did not clash with the core's. The examples use it: a view of the apps
went from about 55 imports to three. The second half was done before D6, differently: a block
honours `items*()`, `self*()` and `justify*()` as a column does instead of becoming a flex
container, which would have put stacked children side by side (FEEDBACK.md point 8,
`LayoutTest.aBlockCentersItsStackWhenAskedTo`). Their KDoc says so now, and `gap()`'s that a
block has no gaps.

### Product track (P)

- [x] P1 Compose twin of the benchmarks and input latency · Depends on: M0 ([#1](https://github.com/EST2374/kpui/issues/1))
- [x] P2 Publishing to Maven and API stability ([#15](https://github.com/EST2374/kpui/issues/15))

**P1 · Measure the claim.** "Faster than Compose" is kpui's pitch and is not measured. Build
M0's optional Compose Desktop twin of `bigList`, `smallChange` and `textHeavy` in a separate,
non-default module, add input-to-pixel latency (event time to the presented frame) to the
harness, and publish the comparison in PERFORMANCE.md together with a short "when kpui, when
Compose" in the README. Report it as measured, including where Compose wins.

*As built.* `benchmarks/compose` (Compose Desktop 1.12.2, foundation only, the only module
with Compose, not in `verify`) draws the views in an `ImageComposeScene`, the off-screen twin
of `HeadlessWindow`, and prints its table beside kpui's. Decisions the design left open: both
runners also measure the list virtualised (`uniformList` against `LazyColumn`, measurements
ending in `Lazy`), since the plain column is not what a Compose developer would write;
Compose scrolls through its scroll state, as it animates wheel events over several frames;
latency is input to pixels off-screen (handling the input plus the frame, the `latency`
column of both tables), while latency in a real window, with the display's refresh, is a
follow-up in PERFORMANCE.md. Results and where Compose does better are in
[PERFORMANCE.md](PERFORMANCE.md) ("kpui against Compose") and the README.

**P2 · Publishing.** Publish `kpui-core`, `kpui-components`, `kpui-gpu` and, where they build,
the platform modules to Maven with versions and a changelog. Mark what is stable in `kpui-core`
and keep the rest behind opt-in annotations, as `@InternalKpuiApi` does today. Needs a decision
on the repository and the group id from the maintainer.

Done: Maven Central as `io.github.est2374:kpui-*` (the maintainer's choice, 2026-12-03), for
`kpui-core`, `kpui-components` and `kpui-gpu` on all their targets, `kpui-wgpu` (JVM, with the
Linux wgpu-native inside) and `kpui-native` (linuxX64). A tag `v<version>` runs the release
workflow, which uploads a signed deployment that is published in the Central Portal by hand
(RELEASING.md); `publishAllPublicationsToBuildRepository` writes the same into `build/repo`,
which a separate project was built and run against. The public API of each module is kept in
`api/` by Kotlin's built-in ABI validation, checked by `verify` (STABILITY.md). What hosts and
renderers implement is `@ExperimentalKpuiApi` (opt-in with a warning); the three platform
modules are experimental as a whole. Version 0.1.0 is out, with `linuxArm64` and the browser's
targets too; `kpui-web` is not published yet.

### Capstone · kpui Editor (track E)

Shared stages:

- [x] E0 Core and viewer · Depends on: M1, M4, V2; on Android also I4 ([#30](https://github.com/EST2374/kpui/issues/30))
- [x] E1 Editing core · Depends on: E0, I1, M7 (JVM part) ([#31](https://github.com/EST2374/kpui/issues/31))

Desktop:

- [x] E2 IDE shell · Depends on: E1, I2, I3, A1, A2 (L1 helpful) ([#32](https://github.com/EST2374/kpui/issues/32))
- [x] E3 Language support · Depends on: E2 ([#33](https://github.com/EST2374/kpui/issues/33))
- [x] E4 Native and polish · Depends on: E3, M5, M6, M8 ([#34](https://github.com/EST2374/kpui/issues/34))
- [ ] E5 Closer to IntelliJ · Depends on: E3 (no issue yet; built in parts)

Phone (Android):

- [ ] EM1 Touch editing · Depends on: E1, I2, I4, I5, M7 (Android part) ([#35](https://github.com/EST2374/kpui/issues/35))
- [x] EM2 Phone shell · Depends on: EM1, I3 ([#36](https://github.com/EST2374/kpui/issues/36))
- [x] EM3 Offline language support · Depends on: EM2, E3's choice of highlighting ([#37](https://github.com/EST2374/kpui/issues/37))
- [x] EM4 Remote projects · Depends on: EM2, E3 ([#38](https://github.com/EST2374/kpui/issues/38))

**Goal.** A code editor with the workflow of an IntelliJ-like IDE on the desktop, and its
counterpart for Android phones, built entirely on kpui from one model and one set of views. It
is the acceptance test for the whole roadmap: an editor is the workload kpui's promises are about
(large text, cheap small changes, fast start), and it forces the known gaps closed (the input
track, IME, virtualised trees). GPUI was built for Zed; kpui gets its own Zed.

The phone is a different test of the same code: touch instead of a pointer, a soft keyboard that
covers half the screen and composes text, a slower CPU and `android.graphics` instead of the GPU
renderer. It is where the input track and M7's Android part get their acceptance test.

**Scope.**
- Desktop: the layout of a modern IDE, with tool-window stripes, project tree, editor tabs and
  splits, status bar and a "search everywhere" palette.
- Phone: one file at a time in full screen, the project in a drawer, quick switching between open
  files, editing by touch with the soft keyboard or with a hardware keyboard. Not the desktop IDE
  made smaller: no tool windows and no splits on a phone.
- Its own name, icons and themes; no JetBrains assets, icons or branding. Non-goals:
  build-system integration, VCS beyond read-only gutter markers (stretch), plugins, and running
  builds or language servers on the phone.

**Rules.**
- The editor lives in `examples/editor/`:
  - `shared/`, a KMP module (`desktop`, an Android library, `linuxX64` from E4). Package
    `dev.kpui.editor.model` holds buffer, edits, undo, carets, highlighting, search and the project
    model without importing kpui, so its common tests are fast on the JVM and on `linuxX64`.
    Package `dev.kpui.editor.ui` holds the code view and both shells.
  - `desktop/`, the JVM program (like `examples/desktop`); `android/`, a plain Android app without
    the KMP plugin (like `examples/android`); `native/`, the Kotlin/Native program (E4).
- **The shell follows the window's width, not the platform**: below a breakpoint (about 600
  logical pixels) the phone shell, above it the IDE shell. So both shells are tested and
  screenshotted on the JVM with `HeadlessWindow`, and tablets and unfolded foldables get the IDE
  shell.
- What differs per platform sits behind interfaces in `commonMain` that the host provides:
  `ProjectFs` (list, read, write, watch; `java.nio` on the JVM, POSIX natively, the Storage Access
  Framework on Android, the connection in EM4) and `LspTransport` (a process's stdio on the
  desktop, a socket in EM4).
- Anything reusable (tree, tabs, split pane, drawer, bottom sheet, virtualised list, code text
  area) goes into `kpui-components` or `kpui-core` with tests, not into the example. The editor
  only composes.
- Each stage adds a benchmark scenario from the real editor to `benchmarks/`. The benchmarks run
  on the JVM and natively only, so phone stages also report frame times on a device or emulator,
  from `FrameStats` and `adb shell dumpsys gfxinfo`.

**E0 · Core and viewer.**
- Text buffer as a rope or piece table in `editor.model`; line index for O(log n) line lookup.
- Virtualised line rendering (only visible lines become elements), gutter with line numbers,
  monospace metrics, smooth scrolling.
- Syntax highlighting for Kotlin with a small regex/TextMate-like tokenizer, incremental per line.
- `ProjectFs` with its JVM and Android implementations. The desktop opens files from the command
  line; the phone opens one through the system's file picker, read-only, and scrolls it with
  flings.
- Acceptance: a 100 000-line file opens in under a second and scrolls at display rate, on the
  desktop and on a mid-range phone or an emulator of one; an `editorScroll` benchmark replaces the
  synthetic `textHeavy` as the reference for M2 and M5.
- Progress:
  - [x] Part 1, the core and the desktop: `examples/editor/shared` with the rope, the
    incremental Kotlin tokenizer, `ProjectFs` (and `NioProjectFs`), the virtualised code view
    and its tests; `examples/editor/desktop` opens a file from the command line; the
    `editorScroll` benchmark (a 100 000-line file opens in about 17 ms on the JVM and scrolls in
    under 5 ms a frame). What was hard is in `examples/editor/FEEDBACK.md`.
  - [x] Part 2, the phone: `EditorActivity` ("kpui Editor") in the Android example app, beside
    the other apps, opens a file through the system's picker with `SafProjectFs` (`ProjectFs`
    on the Storage Access Framework) and scrolls it with flings. On a Galaxy S24 (release
    build, 120 Hz) a 100 000-line file is on screen within half a second of picking it, and
    flinging through it takes 6 ms a frame at the median and 10 ms at the 99th percentile, with
    0.3 % of frames late. The Pixel 8 emulator draws with SwiftShader, so its frame times say
    nothing; it opens the file in under a second even in the debug build.

**E1 · Editing core.**
- Carets and selections (mouse, keyboard, word/line selection), multiple carets, undo/redo with
  grouping, clipboard, auto-indent, bracket matching, find/replace in file. All of it as
  operations of the model, which the desktop drives from keyboard and mouse here and the phone
  from touch in EM1.
- IME composition from M7 inside the code text area.
- Tests: buffer and editing operations as common unit tests; caret and selection through
  `HeadlessWindow`.
- Progress:
  - [x] Done: `Document` in `editor.model` holds the rope, sorted selections with a primary
    one, and a history of ropes (the rope is immutable, so undo keeps snapshots that share all
    but the changed paths); typing and deleting group while they go on in one place. Every
    command is an operation there, with common tests on the JVM and natively: moving by
    character, word, line and page with a goal column, smart Home, carets above and below and
    at the next occurrence (Alt+J), word and line selection, IDE-style line copy and paste,
    auto-indent and blocks opened by Enter, Tab and Shift+Tab on lines, pairs of brackets and
    quotes, `Brackets` (skipping strings and comments by the highlighter's tokens), `Search`
    (literal, whole word, case, regular expressions with groups in the replacement), and an
    input method's composition shown in the text and committed as one step. `CodeView` maps
    keys, the mouse (click, Shift, Alt, double and triple click, drag by unit) and the input
    method to it and draws carets, selections, the composition, the bracket pair and the
    find bar's matches on a `Canvas` per line, measured with the new `PaintScope.layout`;
    `EditorView` adds the find and replace bar (Ctrl+F, Ctrl+R), saving with Ctrl+S, and the
    caret's line and column. The `editorType` benchmark types in the middle of the
    100 000-line file in about 4.4 ms a frame on the JVM (median; moving the caret 3.7 ms).
    Touch editing on the phone is EM1.

**E2 · IDE shell.**
- Project tree (virtualised, file watching), editor tabs, resizable splits, tool-window stripes,
  status bar, command palette and go-to-file with fuzzy matching, settings.
- Light and dark theme through `Theme`/`StyleSheet`; screenshots of the shell in both.
- **Part 1 done:** the project tree, editor tabs, the resizable split between them and the
  status bar (`IdeView`; `ProjectTree` and `OpenFiles` in `editor.model`), built from the new
  `splitPane`, `tabBar`/`tab` and `tree` of kpui-components. The desktop program opens a folder.
  Tests in `WorkspaceTest`, `IdeTest` and `PanesTest`; pictures `ide-light` and `ide-dark` in
  `examples/editor/shared/build/editor/`.
- **Part 2 done:** a tool-window stripe (project tree, settings), go-to-file with a fuzzy match
  of paths that marks the matched letters (`FileIndex`, `FileSearch`), the command palette of
  A2 over the IDE's actions with their keys (`IdeActions.kt`, key context `ide`), settings for
  the look, font size and tab size (`EditorSettings`), folders watched through
  `ProjectFs.watch` (`java.nio`'s `WatchService` on the desktop), and the editor split into two
  groups. Benchmark scenario `ideSwitch`. Pictures `ide-split` and `ide-go-to-file`.
  Not done, for later stages: settings kept between runs, a file changed on disk reloaded in its
  open editor, the same file in both groups at once (one `EditorView` per file), and more tool
  windows, which come with E3 (problems, find usages).

**E3 · Language support.**
- LSP client in `commonMain` (JSON-RPC over an `LspTransport`; on the desktop a process the host
  spawns). It must not assume a local process, so that EM4 can reuse it unchanged.
- Diagnostics with gutter markers and squiggles, completion popup, hover, go to definition,
  find usages, rename.
- Highlighting from LSP semantic tokens or tree-sitter; decide in the PR (new dependency, needs a
  reason), keeping in mind that EM3 highlights without a server on the phone. The Kotlin language
  server to use is also decided there.
- Progress:
  - [x] Part 1, the client and what the server tells about a place: `editor.model.lsp` holds
    JSON (a reader and writer of its own, no new dependency), the protocol's framing, JSON-RPC
    with messages sent in order and requests that can be cancelled, `LspClient` and
    `LanguageService`, which starts a server when the first file of its kind opens and sends
    every edit of a `Document` as an incremental change (`Document.onEdit`). `ProcessLspTransport`
    runs a server as a process on the desktop; `examples/editor/desktop` looks for `kotlin-lsp`
    and `clangd` and takes others with `--lsp`. In the IDE, problems are wavy lines and
    coloured line numbers, counted in the status bar with the server's state; hover shows them
    with the server's text; Ctrl+B, F12 and Ctrl+click go to a declaration, in another file
    too; Ctrl+Q shows the card at the caret. Tests against a server in memory (`LspTest`,
    `LanguageTest`) and against clangd where it is installed (`ClangdTest`); pictures
    `ide-problems` and `ide-problems-dark`; benchmark scenario `editorProblems` (2000 problems
    in the 100 000-line file: scrolling 2.9 ms, typing 4.4 ms a frame on the JVM, as without
    them).
  - Decided in part 1: highlighting stays with the editor's own incremental tokenizer, which
    EM3 needs on the phone anyway; semantic tokens from the server may colour on top of it in
    part 2. Tree-sitter would be a native library for every target (JNI on Android, a binding
    on the JVM, cinterop natively, Wasm in the browser) plus a compiled grammar per language.
    The Kotlin server is JetBrains' `kotlin-lsp` (github.com/Kotlin/kotlin-lsp, alpha; the
    older fwcd server is no longer developed); the editor does not ship it, and starts it with
    `--stdio`, which its README does not document, so `--lsp` can change the command.
  - [x] Part 2, what the server does across the project: completion on Ctrl+Space, after
    a trigger character (`.`) and at the first letter of a name outside comments and strings
    (`fu` lists `fun`; Escape keeps it closed for the rest of the name), narrowed down as one
    types, with the server's text edits and the imports that come with a proposal taken as one
    step for undo, and a proposal's command run on the server afterwards (`kotlin-lsp` sends an
    empty edit and makes the real one that way, from the text as it was when the list was
    asked for: what was typed since is taken out first; a call that takes arguments leaves the
    caret between its parentheses); Shift+F6 renames through
    `prepareRename` and `rename` in every file the server names (open files in their editor,
    the others on disk), as does an edit the server asks for itself (`workspace/applyEdit`);
    Alt+F7 lists the usages with their lines in a tool window under the editors, which also
    lists the problems of the whole project (Alt+6, or a click on the counts in the status
    bar), files that are not open included; and the server's semantic tokens are laid over the
    tokenizer's colours (properties and parameters get colours of their own), moved along with
    each edit until the server answers again (`SemanticTokens`). Tests against the server in
    memory (`LspTest`, `LanguageTest`) and against clangd (`ClangdTest`); pictures
    `ide-completion`, `ide-problems-tool`, `ide-usages` and `ide-rename`; benchmark scenario
    `editorSemantic` (200 000 tokens in the 100 000-line file: scrolling 2.8 ms a frame,
    typing 5.2 ms with 6.6 ms from key to frame, against 5.0 and 5.1 ms without them, on the
    JVM). What was hard is in `examples/editor/FEEDBACK.md`, points 26 to 29.
  - [x] C#, for editing small .NET projects: `CSharpTokenizer` colours `.cs` files (verbatim,
    raw and interpolated strings, preprocessor lines), and the editor starts `csharp-ls`
    (`dotnet tool install --global csharp-ls`, found in `~/.dotnet/tools` too) with
    `DOTNET_ROLL_FORWARD=Major`, so that it runs on a newer .NET than it was built for.

**E4 · Native and polish.**
- Runs as a Kotlin/Native binary with the GPU renderer; cold start, resident memory and frame
  time against the JVM build in `docs/PERFORMANCE.md`.
- Editor text, tree and tabs exposed to screen readers (M8).
- Progress:
  - [x] Part 1, the native program: `examples/editor/native` is the IDE as a Kotlin/Native
    binary drawn with WebGPU (`kpui-editor`, 5 MB), with the JVM program's arguments.
    `PosixProjectFs` (POSIX calls, folders watched with inotify) and `PosixLspTransport`
    (a language server started with `posix_spawn`, its pipes read on threads of their own) are
    in the shared module's `linuxMain`, with tests on `linuxX64`; the servers and the `--lsp=`
    argument moved into common code (`ServerCommand`). Checked in a window on Hyprland with
    clangd: problems, the server's colouring, a file added to the folder appearing in the
    tree, and the server ending with the editor. Both programs end with `--startup` once the
    file they were given is painted (`OpenedProbe`): natively that takes 243 ms and 115 MB at
    most for the 100 000-line file, against 1652 ms and 243 MB on the JVM with Skia. A frame
    of the editor's benchmark scenarios costs natively a third to a little over half of what
    it costs on the JVM with Skia, and between two fifths of it and as much with WebGPU there
    (`docs/PERFORMANCE.md`, "The editor, native and on the JVM"). What was hard is in
    `examples/editor/FEEDBACK.md`, points 30 to 33.
  - [x] Part 2, screen readers: the code, the project tree and the tabs exposed through M8's
    semantics. The code view is a multi-line text field named after its file whose text is the
    lines in view and the caret's line (an element that draws its own text gives it with
    `accessibilityText`, line by line with a box per line), so a screen reader reads it by
    line, word and character, moves the caret and selects (`onAccessibilitySelect`) without the
    editor handing over a 100 000-line file each frame. `tree` and `tabBar` say `Tree`,
    `TreeItem` with its level, folded or not and selected, `TabList` and `Tab` selected; a
    focused list passes the screen reader's focus to its selected row, as ARIA's active
    descendant does. Checked with `check-atspi.sh` on the native editor and with
    `check-atspi-jvm.sh` (which now runs other programs too) on the JVM one: the tree, the
    tabs, the code's lines with their boxes, and the caret set through AT-SPI. AccessKit 0.23.2
    keeps a tree item's level and folding but does not pass them on to AT-SPI; the JVM window
    tells folding, not the level. What was hard is in `examples/editor/FEEDBACK.md`, points
    34 to 36.

**EM1 · Touch editing.**
- The code view on a phone: a tap places the caret, a long press selects a word, handles and the
  text toolbar come from I5, pinch changes the font size.
- A real `InputConnection` from M7's Android part (composing text, `getTextBeforeCursor`,
  `setSelection`), with an input type for code: no autocorrection, but swipe typing and composing
  work.
- A row of extra keys above the soft keyboard (Tab, Esc, a sticky Ctrl, arrows, frequent symbols,
  undo and redo), placed by the safe area that includes the keyboard. With I2 the caret stays
  above the keyboard.
- Hardware keyboards: Ctrl shortcuts work as on the desktop; the key map in `KpuiView` grows
  accordingly.
- Acceptance: a file is edited with Gboard and with a Bluetooth keyboard on a phone, Japanese
  input included; documented manual test steps. An `editorTypePhone` scenario reports frame times
  while typing.
- Progress:
  - [x] The editing itself: in `EditorActivity` the code view edits and saves through the
    Storage Access Framework. A tap places the caret with a handle, a long press selects a word
    (moving on extends it by words), a double tap too; the handles are popovers anchored inside
    the code (`Popover.anchorIn`, asked each time it is painted, so they follow scrolling) and
    the toolbar is the components' `textToolbar`. Pinching changes the font between 8 and 40
    px and keeps the line under the fingers. An element tells input methods what it holds with
    `imeEditable(ImeEditable)`; the code view hands over 1024-character slices around the caret
    (`ImeText.offset`) and says `TextKind.Code`, which Android gets as a multi-line field
    without corrections or capitals (`WEB_EDIT_TEXT`, no `AUTO_CORRECT`). The extra keys (Esc,
    Tab, a latched Ctrl, arrows, undo, redo, symbols) show above the keyboard while a finger
    edits; `KpuiView` names every key with a character, and Insert. Checked on the Galaxy S24
    Ultra with Samsung Keyboard: composing with suggestions and no correction, no capital at a
    line's start, the handles and the toolbar, Ctrl from the row with the keyboard's `a`, and
    Ctrl+Z and Ctrl+S sent as a hardware keyboard sends them (the file written back).
    `editorTypePhone` composes at 1.48 ms a frame (95th percentile 1.91 ms) and deletes at
    1.25 ms on the JVM. The manual test steps are in `docs/ARCHITECTURE.md`, "Input methods";
    what was hard in `examples/editor/FEEDBACK.md`, points 37 to 41.
  - [x] The toolbar over a selected name also offers Rename and, in a project, Go to declaration and Find usages, as the
    menu of the right button does, which a finger cannot open; in a second row, since a phone is
    too narrow for one.
  - [x] The keyboard does not cover what a finger chose: when it comes up, the row of the caret or of the selected word
    goes up over it, with the handles and the toolbar, and typing in the last row in view scrolls. Where kpui's own
    keyboard is up, whose row over a field of code has Esc, Tab, Ctrl, the arrows and the brackets, the editor's row leaves
    these out (`EditorView.keyboardHasCodeKeys`; Android says which keyboard is chosen).
  - [ ] By hand, on a real phone: Gboard and Japanese input, swipe typing (`adb` cannot swipe on a
    keyboard), and a real Bluetooth keyboard (steps 2, 6 and 7 of the manual test). Nothing else
    of EM1 is open.

**EM2 · Phone shell.**
- The editor in full screen, the project tree in a drawer that opens with a swipe from the edge,
  open files in a switcher, go-to-file and the command palette as a full-screen search, settings
  in a bottom sheet.
- Folders opened through the Storage Access Framework (a tree URI) and written back; saving when
  the activity pauses; open files, carets and undo history survive the process being killed.
- Screenshots of the phone shell in light and dark at phone width, taken on the JVM like the
  gallery's.
- Progress:
  - [x] The shell: on a compact window `IdeView` shows one file under a bar (the project, the
    file's name, which opens the open files in a sheet, go-to-file and the command palette);
    the project is in a `drawer` (`Placement.Start`) that the bar's button or an `edgeSwipe`
    from the left edge opens, and a finger's tap opens a file or folds a folder. Go-to-file and
    the palette fill the window above the keyboard, the settings are a sheet; the palette
    offers no splits and no tool windows there. With gesture navigation the middle 200 dp of
    the edge open the drawer (`systemGestureExclusion`, the most Android allows) and the rest
    of the edge goes back. Pictures in `examples/editor/shared/build/editor/phone-*.png`.
  - [x] Folders: `EditorActivity` asks for one with `ACTION_OPEN_DOCUMENT_TREE`, keeps a
    persistable permission and opens it again on the next start; on pause it saves every
    changed file and writes the open files with their carets (`IdeSession`), which come back
    after the process was killed.
  - [x] A folder that is gone at the next start is said by its name, with "Open folder" and "Try again",
    where there was an editor without files before. It is kept until another one is chosen, since a
    provider does not say whether a folder was deleted or its memory card is out of the phone. Android 17
    takes the right to a deleted folder back; then there is nothing to try again.
  - [x] Checked on the Galaxy S24 Ultra: a folder opened through the picker, a file opened from
    the drawer by tapping, edited with Samsung Keyboard and saved when the editor went to the
    background; the open files came back in a new activity. With 3 buttons the whole edge
    opens the drawer; with gesture navigation the middle 200 dp do and the rest goes back.
  - [x] Undo history across the process being killed: on pause `EditorActivity` writes every
    open file's history (`Document.encodeHistory`, each step as the one stretch of text it
    changed, before and after, found from the ropes' shared leaves, never the whole text) into
    a file outside the backup, and a restart puts it back where the file is still as it was.
    Checked on the S24: typed, the editor went to the background, the process was stopped, and
    after a new start undo took back what was typed before.

**EM3 · Offline language support.**
- What works without a server: highlighting and an outline (the E0 tokenizer, or tree-sitter if E3
  chooses it), word completion from the open files, bracket navigation. No language server runs on
  the phone.
- Progress:
  - [x] Done in `editor.model` and the IDE's views, so the desktop gets it too where no server
    runs. `Words` proposes the names of the open files (the nearest to the caret first, then
    the other files' most written ones, then the tokenizer's keywords) in the completion list,
    which opens at the first letter of a name as it does with a server, also while a soft
    keyboard composes the word; plain text completes only on Ctrl+Space, and a list that holds
    nothing but what is typed closes, so Enter breaks the line. `Outline` reads the
    declarations of Kotlin and C# from the tokenizer's tokens (classes, interfaces, objects,
    enums, and the functions and properties in them or at the top) for a file structure popup
    (Ctrl+F12, the command palette on a phone, full screen there). `Brackets.jump` takes the
    caret past a bracket's partner and back, or to the bracket that opens the block
    (Ctrl+Shift+M). Checked on the Galaxy S24 Ultra with Samsung Keyboard: the list opens at the
    first composed letter, a tapped proposal replaces the word and the keyboard lets go of it,
    and a declaration picked from the file structure gets the caret. Typing in a file of
    100,000 lines stays under 16 ms a key with the list opening at every name (each look reads
    50,000 characters around the caret; other files' names are kept per text).

**EM4 · Remote projects.**
- The project lives on a desktop or a server; the phone reaches it through a small kpui editor
  server or SSH (decided in the PR; a new dependency needs a reason). `ProjectFs` and
  `LspTransport` go over that connection, so diagnostics, completion and navigation come from the
  desktop's language server, in the same UI as EM2 and E3.
- Progress:
  - [x] A kpui editor server, no SSH, so no new dependency: `kpui-editor --serve` serves a folder
    (`RemoteHost` in common code, `EditorServer` on the JVM), on this machine's loopback address
    by default, reached from a phone through `adb reverse` or an SSH tunnel, or on the network
    with `--listen=`. Each connection carries whole messages with the language server
    protocol's framing (`SocketLspTransport`, shared by the desktop and Android in a
    `jvmShared` source set) and begins with a handshake in which both sides prove with
    HMAC-SHA256 that they know the token, which is never sent. A files connection is JSON-RPC
    (`list`, `read`, `write`, `watch`), refusing paths outside the folder; each language server
    gets a connection of its own whose messages pass through unchanged, so the host's servers
    see the host's paths and URIs. `RemoteProject` gives the IDE a `ProjectFs` and
    `LanguageServerSpec`s; its files' connection comes back by itself after Android dropped
    it. On the phone, "Connect to a computer" (on the start page and in the drawer) asks for
    the address and the token, connects again on the next start, and keeps a session and undo
    of its own beside the folder's.
  - [x] A language server's connection comes back after it was lost, as the files' does: at once
    if it had held for a while, else when the editor is in front again, another file opens or
    someone types, and less often while that fails. The host says when a server stopped
    (`saysEnd`), and such a one is not started again by itself: it would hide why it stopped.
  - [x] A network that goes away says nothing, and TCP waits a quarter of an hour for it: reading
    and saving hung after the phone had left the wireless network. A request that hears nothing
    asks whether anyone is there and connects again after 30 seconds, and the first one after a
    pause does so within 3 (`Patience`). The host ends what the same client still had of a
    language server, since a project's index is for one at a time.
  - [x] Checked on the Galaxy S24 Ultra against this laptop through `adb reverse`: the tree,
    go-to-file and a Kotlin file came from the laptop, kotlin-lsp started there and its
    diagnostics showed on the phone, the file was written back when the editor went to the
    background, and after the process was stopped the editor connected again by itself with
    the file and its undo; one kotlin-lsp ran, the old one ended with its connection. Without a
    server the form says so, and Cancel goes back to the phone's folder.
  - [x] Until the other side has shown that it knows the token it is a stranger: a connection
    takes 64 KB from it in all, a host waits 15 seconds for the proof, and for at most 64
    clients at a time. Before, whoever reached a port opened with `--listen=` could fill the
    computer's memory with one long message.
  - [x] Android 17 guards the home network with the permission "Nearby devices": the phone asks
    for it before it connects to a computer there (not through `adb reverse`), and the form says
    what is missing when it was refused. Asking and refusing were checked on the S24.
  - [ ] Left: encryption (the token keeps strangers out, but the network can read the code;
    TLS needs certificates or a dependency). The phone keeps the token in the framework's secrets
    since K7.
  - [x] The connection is sealed (version 2 of the protocol): after the proofs every message
    is encrypted with ChaCha20-Poly1305 (RFC 8439), one key per direction, and numbered. The
    keys come from the token and from an X25519 exchange (RFC 7748) of two numbers that each
    side makes for one connection and forgets with it; both ciphers are in common code as
    SHA-256 is, checked against the standards' vectors and the JDK's. The network between
    phone and computer could read the code before, and with `--listen=` put itself in between
    and write files in the phone's name; now it can neither read a message nor change, drop,
    repeat or reorder one, the client's proof covers what it asks for, and whoever gets the
    token later cannot open a connection that was recorded before. The host no longer sends a
    proof: that the phone can open its answer is one. An editor from before and a new one
    refuse each other, the new phone with words that say which side to update, so nobody can
    talk a side into the open protocol. Left: a token that a person made up can be guessed by
    a machine that pretends to be the host (no longer from a recording); the token `--serve`
    makes cannot.
  - [x] What `--serve` prints says what the token is worth: whoever has it can change the served
    files and so run programs on that computer. `--new-token` replaces it, with `--serve` or
    alone, `--remote=` takes it from `KPUI_EDITOR_TOKEN` in the environment as well as from
    `--token=`, which other users of the computer can read, and a link in the project does not
    lead out of what is served.
  - The phone keeps the token in the framework's secrets since K7.

**E5 · Closer to IntelliJ.**
- What someone who works in IntelliJ every day reaches for without thinking, with IntelliJ's
  keys (the Linux and Windows keymap): the line commands, navigation through files and places,
  search in the whole project, the name at the caret marked where else it is used, indent
  guides, and folding.
- Each part is its own branch and pull request, with tests in `editor.model` and through
  `HeadlessWindow`; the commands are `Action`s of the IDE, so the command palette lists them.
- Progress:
  - [x] Line and selection commands: Ctrl+D duplicates the line or the selection, Ctrl+Y
    deletes lines, Alt+Shift+Up and Down (and Ctrl+Shift+Up and Down) move them, Ctrl+Shift+J
    joins them, Ctrl+Shift+U toggles case, Ctrl+/ and Ctrl+Shift+/ comment with a line or
    block comment (Ctrl+Shift+7 on a German keyboard, as IntelliJ's national layouts have it),
    and Ctrl+W and Ctrl+Shift+W grow and shrink the selection through words, strings, brackets
    and lines (`ExtendSelection`, from brackets and tokens, so for every language the editor
    colours). As in IntelliJ, redo is Ctrl+Shift+Z alone and a tab closes with Ctrl+F4;
    carets above and below moved to Ctrl+Alt+Shift+Up and Down.
  - [x] Navigation: Ctrl+G goes to a line or a line and column, Ctrl+E lists the files opened
    lately (the one before first, so Enter goes back to it, narrowed by typing), Ctrl+Alt+Left
    and Right go back and forward through the jumps (to a declaration, a line, an entry of the
    file structure, another file or tab) and Ctrl+Shift+Backspace to the last change, in any
    open file (`NavigationHistory`, `RecentFiles`). Pictures `ide-recent-files` and
    `ide-go-to-line`.
  - [x] Find in Files: Ctrl+Shift+F looks for the selection or the word at the caret in every
    file of the project, open files as they are in their editors, as one types, with the find
    bar's options (regular expression, case, words); the matches are listed by file in the tool
    window under the editors, each with its line and the match marked, and Enter opens one
    with the match selected (`ProjectSearch`; binary files are left out, 2000 matches at
    most). Several files are read and searched at a time, a text without a regular expression
    (`TextScan`), and no more than the start of a picture is read (`ProjectFs.readIfText`): this
    repository's 1,900 files take 0.05 s on the JVM and 0.2 s in the native program on 4 cores,
    after 1.4 s and 2.1 s. Picture `ide-find-in-files`.
  - [x] What reads the whole project the first time reads several files at a time (`readAtOnce`):
    Go to Class and Go to Symbol, the names for imports, the hierarchy of types, what follows a
    move, the classes for Generate. Reading a file from top to bottom tokenizes each line once
    (`Highlighter`), not twice. For this repository (1,000 Kotlin files, 4 cores) the symbols
    take 0.2 s on the JVM and 0.5 s in the native program, after 0.9 s and 1.2 s; the imports
    0.25 s and 0.65 s, after 1.7 s and 2.7 s.
  - [x] The JVM program starts faster from its second run on: `bin/kpui-editor`, which the menu
    entry starts, has Java 25 keep the classes that the first window loaded (an AOT cache) and
    hands them to the next ones. 0.65 s instead of 1.12 s until a file is painted and 34 MB less,
    on 4 cores (`docs/PERFORMANCE.md`). Closing that first window takes Java about 2 s more, out
    of sight.
  - [x] Replace in Files: Ctrl+Shift+R opens the same tool window with a field for what
    replaces each match (`$1` and the like for a regular expression's groups); the list shows
    what each match becomes, and Replace all changes the open files in their editors, as one
    step undo takes back, and the others on disk, as IntelliJ does
    (`ProjectSearch.replaceIn`). Picture `ide-replace-in-files`.
  - [x] Usages at the caret and indent guides: with a lone caret in a name, every appearance
    of that name in view is marked, names only, not the same word in strings and comments
    (from the tokens, so in every language the editor colours; a language server's
    `documentHighlight` would tell a local from a field of the same name, later). Thin lines
    join the levels of indentation and go on through blank lines inside a block. Pictures
    `editor-usages-light` and `editor-usages-dark`.
  - [x] Folding: blocks in brackets that span lines, block comments and runs of imports fold
    with Ctrl+Minus (again, the block around), open with Ctrl+Plus or Ctrl+=, all of them
    with Shift, or with the arrows in the gutter and a click on the placeholder
    (`fun add() {...}`). Carets step over a fold and an edit or a caret inside opens it
    (`Folding`, `FoldRows`, folds kept in `Document`). The font size moved to IntelliJ's
    Alt+Shift+Period and Alt+Shift+Comma. Pictures `editor-folding-light` and
    `editor-folding-dark`.
  - [x] Reformat Code: Ctrl+Alt+L formats the file with the language server's
    `textDocument/formatting`, or the lines of a selection with `rangeFormatting`; where the
    server cannot, or there is none, the editor indents each line by the brackets it is in,
    lines that go on with `.`, `?:`, `&&` or `||` one level more, lines up the `*` of block
    comments and drops spaces at line ends, leaving strings over several lines alone
    (`Reformat`). One step for undo either way.
  - [x] Context actions: Alt+Enter lists what the language server offers at the caret or for
    the selection (`textDocument/codeAction`, with the problems there and what the server put
    in them), the preferred fix first, then the other fixes and the refactorings; Enter or a
    click makes the chosen one, its edits in every file it names, asking the server first
    when it fills them in only then (`codeAction/resolve`), and runs its command. Without a
    server a note says there is nothing. Picture `ide-code-actions`.
  - [x] Generate and live templates for C#: Alt+Insert offers, for the class at the caret, a
    constructor from the fields and properties ticked in a list (the key, foreign keys beside
    their navigation property and collections unticked), handing the base class's parameters
    on with `: base(...)` from wherever in the project it is; the protected parameterless
    constructor EF Core needs, between the pragmas `TreatWarningsAsErrors` asks for; Equals
    and GetHashCode; ToString; and in a DbContext the DbSet properties of the project's
    classes (`CSharpCode`, `Generate`). Live templates expand with Tab, or from the completion
    list where they come first, and Tab visits their stops: `prop`, `propg`, `ctor`, `efctor`,
    `class`, `record`, `fact`, `throws`, `foreach`, `try` and the like, and EF Core's `unique`,
    `owns`, `conv` and `disc`; Kotlin has `main`, `fun`, `sout` and a few more (`Templates`).
    Checked on an EF Core exercise with grading tests: the generated code compiles
    with warnings as errors and the tests pass. Picture `ide-generate`.
  - [x] The right mouse button in the code opens a menu, as in IntelliJ: context actions, cut,
    copy, paste, declaration, usages, rename, Generate, reformat, comment and run. What
    Generate makes is now asked in a dialog that ticks the members and shows the code they
    make; C# fields can get properties, with or without a setter. Pictures `ide-code-menu`,
    `ide-generate-dialog`.
  - [x] Java without a language server: colours (`JavaTokenizer`), the structure and Go to
    Class, imports by themselves (the JDK, JUnit, JPA and the project's own classes), live
    templates (`psvm`, `sout`, `fori`), and Generate as in IntelliJ: constructor with
    `super(...)`, getters and setters, equals and hashCode, toString (`JavaCode`). Checked
    with `javac`. Pictures `ide-generate-java`, `ide-generate-java-menu`.
  - [x] Surround with (Ctrl+Alt+T, the right click, the Code menu): `if`, loops, `try`, `using`,
    `lock` and the like around the selected lines, or around the statement that begins at the
    caret's line, in Kotlin, Java, C#, C, C++, JavaScript, TypeScript, Rust, Go and Python
    (`SurroundWith`). Whole lines go in, as many as it takes for the brackets to have their
    partners, in Python for each statement to have its block (`PythonBlocks`); Tab goes through
    the gaps. Not done: a part of a line. Pictures `surround-*`.
  - [x] Unwrap or remove (Ctrl+Shift+Delete, the right click, the Code menu): takes an `if`, a
    loop, a `try` or a plain block away from around the caret and leaves what is in it, or takes
    an `else`, `catch` or `else if` out with it, in the same languages (`Unwrap`). In Kotlin also a
    call with a block, as `run { }`. Not done: a body without braces, or in Python on the line of
    its `if`, and an `if` whose value is used. Pictures `unwrap-*`.
  - [x] Java with a language server: the editor starts Eclipse's `jdtls` where it is installed,
    for problems, completion, usages and renaming, also in a folder without a build file
    (`JdtlsTest`, skipped without it). Its newest builds need Java 25.
  - [x] Bookmarks: F11, or the menu of the code, marks the caret's line with a ribbon in the
    gutter; Shift+F11 lists the marked lines of all files, open or not, by what they say.
    A mark goes along with its line, also when the line is moved or another program changes
    the file, and outlives a restart (`Bookmarks`, `IdeSession`). Pictures
    `ide-bookmarks`, `ide-bookmarks-gutter`.
  - [x] The gutter stays at the left edge while long lines scroll sideways, and what is pressed
    there means the line, not the code under it (`GutterTest`; pictures `gutter-light`,
    `gutter-dark`).
  - [x] Imports without a server, and Generate in every language with classes: a name typed
    that only one import brings gets it once typing pauses (classes in Kotlin and C#, C#'s
    extension methods such as `.Where`, C and C++ headers for `printf` or `std::vector`),
    sorted where IntelliJ, Rider and CLion put it; Alt+Enter offers each import of the name
    at the caret; the completion list proposes the classes of the project and the standard
    libraries with their import; Ctrl+Alt+O sorts the imports and takes out duplicates and
    Kotlin's unused ones (`Imports`, `StandardImports`, `ImportSymbols`, C#'s global and
    implicit usings known). Generate writes Kotlin's secondary constructor, equals and
    hashCode and toString, and C++'s constructor, getters and setters, equality operators and
    `operator<<`, and imports what the generated code uses; C and C++ files are highlighted
    and have live templates. Picture `ide-imports`.
  - [x] Imports, tried as a person types (sprint 4): what the file declares itself is not
    missing (an enum's entries, the name after `enum class` or `record struct`); a C function
    counts where it is called, a C# attribute between its brackets, so `Range r` is System's
    and `[Range(1, 5)]` the annotation; a name two libraries have (`Random`, `Test`, `Timer`)
    is asked about, never given; a Kotlin star import of a package the editor cannot look
    into holds the import back; implicit usings are those of the file's own project file. A
    new import stays out of `#ifdef` blocks, behind a source file's own header, indented in a
    namespace block and before aliases; the line typed on keeps its place on screen when the
    import arrives above it. A C++ raw string no longer ends the tokenizer.
  - [x] Generate and templates, tried on every kind of class (sprint 4): what Generate writes
    was compiled, C# with `dotnet build` and warnings as errors, C++ with g++, Kotlin with
    kotlinc-native. Equals names a generic class in full and compares with `Equals(a, b)`
    what has no `==`; Kotlin checks a generic class with stars (`other !is Box<*>`); a sealed
    class gets a private constructor for EF Core, a struct none, a static class, an object
    and an enum only what they can have; a constructor made after the one for EF Core stays
    out of its pragmas; the DbSet list leaves out structs, static, generic and nested classes
    and ticks a class whose key comes from a generic base. A template is a word of its own in
    code (not in a comment, a string or after a dot), and while one is filled in Tab goes to
    its next stop whatever the completion list proposes, unless a proposal was picked.
  - [x] The popups over the code (sprint 4): a note or a problem's card that closes leaves
    the focus in the code (it took it along, and nothing typed afterwards arrived); every
    popup hangs from its row of the document, so on the last row in view it goes above the
    row instead of over it, follows the text when it scrolls and moves down with it when an
    import arrives above; the completion list is never wider than the code, also at phone
    width; a note goes when typing goes on. Pictures `ide-popup-last-row`, `ide-popup-phone`.
  - [x] Line breaks and folded rows (sprint 4): in a file that ends its lines with `\r\n`,
    Enter, Shift+Enter, Ctrl+Alt+Enter, Ctrl+Enter, duplicating and moving lines and pasting
    end theirs the same way (they wrote a bare `\n` into such files); on a row that shows a
    folded block, Shift+Enter starts its line below the block and Ctrl+Alt+Enter above its
    first line, and the block stays folded.
  - [x] IntelliJ's line keys and problem stepping: Shift+Enter starts a new line below the
    caret's line (one level deeper after an opening bracket), Ctrl+Alt+Enter one above, Ctrl+Enter
    splits the line and leaves the caret; F2 and Shift+F2 go to the next and the previous
    problem of the file, round past the end, and show it.
  - [x] Parameter info: typing `(` or `,` (the server's trigger characters), Ctrl+P, or taking
    a proposal that takes arguments shows the signatures of the call over the line
    (`textDocument/signatureHelp`), every overload, the one that fits first and its parameter
    at the caret in bold, with the first line of its documentation. It follows the caret
    along the call and closes outside it or with Escape. Picture `ide-parameter-info`.
  - [x] Go to Class and Go to Symbol: Ctrl+N finds a class, interface, object or enum of the
    project by its name, Ctrl+Alt+Shift+N any declaration, with the letters typed found in
    order as in Go to File ("KM" finds `KeyboardModel`; `Outer.inner` looks inside a class);
    each with a letter for its kind, the class it is in and its file, and Enter puts the caret
    on the name, as a jump Back returns from. The declarations come from the editor's own
    outline (`ProjectSymbols`), so they are there without a language server:
    read once in the background (the kpui repository's 19,550 in under a second) and again
    after files changed, open files as they are in their editors. A server's
    `workspace/symbol` for the languages without an outline, later. Pictures
    `ide-go-to-class` and `ide-go-to-symbol`.
  - [x] The declarations of C and C++ (`COutline`), for the file structure, Go to Class, Go to
    Symbol, Ctrl+B and Ctrl+Q without `clangd`: classes, structs, unions and enums, functions in
    a header and in a source (`Cart::total` knows its class, and Ctrl+B goes from the one to the
    other), fields and variables, `typedef` and `using` names, macros that stand for something.
    It reads tokens and knows no macro, so it takes a line like `EXPORT_BEGIN(4251)` for one by
    its shape; of an `#if` and its `#else` a half function counts once. Compared with
    `ctags` on Redis, HarfBuzz, GoogleTest and nlohmann/json: what is missing are nearly always
    names inside functions and the macros of tests. Pictures `ide-structure-cpp-*`.
  - [x] The same for JavaScript, TypeScript, Python, Rust and Go (`ScriptOutline`, `PythonOutline`,
    `RustOutline`, `GoOutline`, on `CodeTokens`). What an `impl` or a function with a receiver holds
    knows its type; a constant that holds a function is one; Ctrl+Q reads a Python function's own
    string. A project's packages and what Cargo and Maven build (`.venv`, `target`) are not listed.
    Compared on 2,000 files with `typescript`, `ast`, `go/ast` and rust-analyzer: what is missing
    are second statements on a line in Python, Go fields named like a built-in type, and on
    purpose `mod a;` and an `impl`'s own types. Pictures `ide-structure-ts-light`, `ide-structure-rs-dark`.
  - [x] Search Everywhere: one field for classes, files, symbols and commands, under the
    tabs All, Classes, Files, Symbols and Actions (Tab and Shift+Tab change the tab). All
    lists a few of each kind under its title, a tab of its own thirty; before anything is
    typed it lists the files opened lately. It searches what Go to File and Go to Symbol
    search, and runs a command on what had the focus, as the command palette does. A double
    Shift opens it in the JVM's window, where the program listens to AWT's keys itself
    (`DoublePress`; kpui's windows report no modifier alone, FEEDBACK.md 69), and goes on a
    tab while it is open; everywhere it is in the Navigate menu, behind the magnifier at the
    menu bar's end, in the command palette and in the hints of an empty editor. Pictures
    `ide-search-everywhere*`.
  - [x] Without a language server (none is installed on most machines the editor is tried
    on, and then Ctrl+B, Ctrl+Q and Alt+F7 did nothing): Ctrl+B, F12 and Ctrl+click go to
    the declaration the project's own outline has for the name at the caret (`ProjectSymbols`),
    this file's first, and on to the next of the same name when pressed on
    one; Ctrl+Q and the pointer show the declaration's line and the comment above it
    (`QuickDoc`: KDoc, `//` lines, C#'s `///` without its tags) and where it is; Alt+F7 lists
    every place the name is written as a whole word, in the Usages tool window, but not where
    a comment only has the word in a sentence (`[put]` and `@param put` count). They go by
    the name alone, which a server does better, so a server's answers take their place where
    one runs. Rename needs one for what other files know, since a search by name cannot tell which places
    mean the same thing. Pictures `ide-quick-doc-offline*`, `ide-usages-offline`.
  - [x] Open Folder and Open File on the desktop: the window could only show the folder it
    was started with. Ctrl+Shift+O (also the project's name over the tree, and the command
    palette) puts another project into the window, after asking about unsaved files (save,
    discard, stay); Ctrl+O opens a file from anywhere in a tab, as IntelliJ does. Both ask in
    a prompt of the editor's own (`PathPicker`, after Zed's path prompt): a path that is typed
    or pasted, with `~`, the folder's entries narrowed by it, Tab to go in, Backspace or
    Alt+Up to go up, places and the recent projects beside it; the same in the JVM's window and
    in the native program. Without a path the editor starts on a screen with the recent
    projects (`Workbench`, `RecentProjects` in `~/.config/kpui-editor/`), a project comes back
    with its tabs, and several paths open a folder and files (`StartPlan`). Pictures
    `start-*`, `open-folder-*`, `open-file-light`, `unsaved-dark`.
  - [x] Opening from anywhere in the window, as IntelliJ offers it: Open Folder and Open File
    had keys and a place in the command palette, which nobody finds who does not know them.
    On the desktop a menu bar runs along the top (File, Edit, View, Navigate, Code; F10, Alt
    with a letter) with every command of the IDE and its keys, File | Open recent among them.
    The project's name over the tree opens a menu like the project widget's: Open folder,
    Open file, the projects opened lately (those that are still there, each with its path)
    and Close project; with the tree hidden the tool stripe has a button for it. A recent
    project opens in the window after the question about unsaved files. An editor without a
    file lists what opens one, each line with its keys and a click away. Pictures
    `project-menu-*`, `main-menu-*`, `empty-editor-*`.
  - [x] Dragging in from the file manager: a folder let go anywhere over the window becomes
    its project, after the question about unsaved files; files open in tabs, of the project
    that is open or, on the start screen, of one project of their own. It rests on kpui's
    `onFileDrop` (FEEDBACK.md 64), which the JVM's window and the native program both send;
    while a dialog is open the window takes nothing. Checked with GNOME's Files.
  - [x] Closing the window with unsaved files asks "Save changes?" (save all, discard, or
    stay), as leaving the project does; until now the changes were lost without a word. It
    rests on kpui's `onCloseRequest` (FEEDBACK.md 63), in the JVM's window and in the native
    program alike.
  - [x] Files and folders made, renamed and deleted in the project's tree, on a right click or
    with IntelliJ's keys there (Alt+Insert, Shift+F6, Delete), and from File and the command
    palette. A new file may be named through folders (`ui/Button.kt`), opens and has the
    caret; a renamed file keeps its tab with its unsaved text and its undo history, a renamed
    folder those of every file in it and what is unfolded; deleting asks first and uses
    GNOME's trash where there is one (`gio trash`), else it says that it is for good.
    Ctrl+Shift+C copies the path. In the JVM's and the native program, and from a phone in a
    project on a computer (there with a long press in the drawer's tree; the host says whether
    it can, one from before offers nothing), and in a folder on the phone itself: Android
    gives its files ids that change with their names, `DocumentProjectFs` gives them paths. Pictures
    `tree-menu-*`, `new-file-*`, `delete-file-light`, `ide-phone-tree-menu`.
  - [x] A file or folder goes to another folder of the project with "Move…" in the same menu (F6
    in the tree, as in IntelliJ): the folders by a few letters, or a path for a new one
    (`FileMover`). Or the mouse pulls it there (`TreePull`): the folder under it is marked, a
    folded one opens when the mouse rests on it, and what was let go is asked about first.
    Nothing is replaced on the way. In the phone's own folders it rests on
    `DocumentsContract.moveDocument`, which was not tried on a phone. Pictures `move-*`.
    Not done: the tree does not scroll by itself at its edges.
  - [x] Several files and folders at once (`TreeChoice`): Ctrl and Shift with a click, Shift with
    the arrows, Home and End, Ctrl+A. The mouse pulls all of them, "Move…", "Delete…" and "Copy
    path" are about all of them with one question, and Enter opens the files among them. What is
    in a folder that is chosen as well goes with the folder. A name that two of them have, or
    that is taken where they go, is said before anything moves; where the disk refuses one, the
    question goes on about it and the rest. Packages and imports change once for all. Pictures
    `tree-several-*`. Not done: a finger chooses one, so on a phone it is one at a time.
  - [x] Colours for what else lies in a project (`Tokenizer.forFile`): JavaScript and TypeScript
    with tags, Python, Rust, Go, HTML, XML, CSS, SCSS, JSON, YAML, TOML, settings files, SQL, shells,
    Dockerfiles and Markdown, whose fenced code is read in its own language as a page's script and
    style are. Ctrl+/ writes the comment of the language at the caret, `<!-- -->` where there is
    no other; Enter goes deeper after `if x:`, `key:`, `then` and `<div>`. They are scanners of a
    line with a number as state, so a minified file costs its length. "Reformat code" no longer
    pushes a file to the left whose indentation has a meaning: it says that this needs a language
    server. Pictures `language-*`. Not done: Vue's and Razor's own
    code in a page.
  - [x] Tags close themselves (`Tags`) in HTML, XML, Vue and JSX: `<div>` gets its `</div>` behind the
    caret unless it has one, and `</` gets the name of the element it is in. Undo takes back only
    what was added.
  - [x] The two names of an element stay the same (`TwinTags`): while one is edited the other
    follows, in one step to undo, also when all of the name goes first. Not done: with a soft
    keyboard that composes words, and with several carets.
  - [x] Everything folds, not brackets alone (`Blocks`): elements between tags, with their attributes
    where these take lines of their own, comments between tags, what is below a heading and the code in
    Markdown and AsciiDoc, and in Python, YAML and shell scripts the lines that stand further in.
    "Collapse" once more takes the block around.
  - [x] Language servers for JavaScript, TypeScript, Python, Rust and Go, started where they are
    installed: `tsc` of TypeScript 7 (or `vtsls`, `typescript-language-server`), pyright (or
    `basedpyright`, `pylsp`, `jedi-language-server`), `rust-analyzer`, `gopls`. For them the editor
    asks for a file's problems (`textDocument/diagnostic`) where a server does not tell them by
    itself, asks for the import of a proposal once it is chosen, and tells pyright of the packages
    in the project's `.venv`. A project's own programs are never started (`InstalledServersTest`, each
    skipped without its server).
  - [x] Language servers hear of files that change on the disk, whoever writes them: another branch,
    a build, a package manager (`workspace/didChangeWatchedFiles`, `ProjectWatch`). The project's
    folders are watched from when the first server asks for it, without what a build writes
    (`FileIndex.skipped`) and folders behind links. Not done: a phone in a computer's project.
  - [x] Ctrl+Alt+B goes to what implements a type or a function, several are listed under the editors
    as usages are, and the menus go to the type of a name (`textDocument/implementation`,
    `typeDefinition`), where a language server says so.
  - [x] What a language server adds for the reader stands between the characters, as in IntelliJ: the name
    of a parameter before a literal, and the types that the code leaves out (`textDocument/inlayHint`,
    `InlayHints`, `RowHints`). A setting turns it off. Of a file of more than 5,000 lines only the
    beginning has them.
  - [x] Ctrl+Alt+H shows who calls the function at the caret, who calls those and so on, or what it
    calls, as a tree that asks the language server for each step when it is unfolded (`HierarchyTree`).
  - [x] Ctrl+H shows what extends the type at the caret, or what it extends (`textDocument/prepareTypeHierarchy`;
    clangd, gopls, csharp-ls and Java's answer it). Where no server does, and for the subtypes that
    Kotlin's never names, the headers of the project's types are read (`TypeHeaders`, `ProjectTypes`; by
    name, so without imports; not in Go, and without types inside functions). Ctrl+Alt+B on a type goes by
    them too. Pictures `ide-type-hierarchy`, `ide-type-hierarchy-offline`.
  - [x] Language servers for HTML, CSS, JSON, YAML and shell scripts, those of VS Code, as extras: where
    one is missing the status bar says nothing. Their proposals have places to fill in that Tab goes
    through (`ServerSnippet`), and a `-` belongs to a name in these languages. Not done: the schemas
    VS Code brings for files such as `package.json`.
  - [x] A file keeps its own indentation (`Indentation`): two, four or another number of spaces or
    tabs, taken from its lines, for Enter, Tab, Backspace, templates, "Reformat code" and the
    lines that show the levels. The status bar says which. The tab size of the settings counts
    for files that have none yet, but for YAML, which begins with two.
  - [x] The project's `.editorconfig` files say how its files are written (`EditorConfig`): spaces or
    tabs, how wide a level and a tab are, what ends the first line of a new file, spaces at the ends
    of lines and the line break at the end of the file when it is saved. That comes before what a
    file's lines tell and before the settings. A file that saves itself keeps the spaces of the line
    somebody types in. Not done: turning the line endings of a file that has some already into
    others, `charset`, `max_line_length`, a file changed by another program before a file is opened
    again.
  - [x] Markdown and AsciiDoc files show as pages beside their text: "Text", "Both" and
    "Page" over the file choose, and the choice is kept. The page follows the text as it is typed
    and scrolled, links open files, headings and the web, a task is ticked on the page, and
    pictures of the project show; those of the web stay their description, since nothing is loaded
    unasked. AsciiDoc has its colours. Not done: files that an AsciiDoc file includes, selecting
    text on the page.
  - [x] An SVG file shows as a picture beside its text, with the same buttons, and follows what is
    typed; pages show such pictures too. The editor draws it itself (`VectorPicture`): shapes,
    lines with their ends, corners and dashes, gradients, groups, symbols, style rules, clips,
    arrowheads and text. What it leaves out stands over the picture. Not done: filters, masks that
    fade, patterns, pictures inside a picture, movement.
  - [x] So does one of Android's vector drawables, a `res/drawable` file that begins with `<vector>`
    (`DrawableReader` says the same as an SVG file would). Its colours come from `values/colors.xml`
    beside it; one of a theme is grey, and the line over the picture says so. A picture that would
    not be seen on the editor's ground, such as a white icon, gets the other one. Not done: other
    drawables (`<shape>`, `<layer-list>`), `trimPath`, colours that go around a point.
    Pictures `page-ic_weather.xml-*`.
  - [x] A PDF shows its pages (`PdfView`), sharp in any size, and stays at its page when another
    program makes it anew. poppler's `pdfinfo` and `pdftoppm` draw it on Linux, where they are
    installed, and `PdfRenderer` on Android (`Pdfs`). On Linux its text (`PdfText`, from poppler's
    `pdftotext`) is selected with the mouse over lines and pages, copied and searched (Ctrl+F,
    F3), also where a line's end divides a word, and web addresses in it open. Not done: the
    browser, text on Android, links that only the file knows, locked files.
  - [x] After a move, or a folder's new name, the code follows (`MovedCode`): the package of a
    Kotlin or Java file is the one of its folder, imports, stars, aliases and full names in the
    other files change with it, what was seen without an import gets one, and what is in the
    same package now loses it; `#include`s follow a header. Open files change in their editor
    (one step to undo), the others on disk, and the status bar says how many. A tick turns it
    off. It looks at names, not types. Tried on this repository: with `Color.kt` and
    `Geometry.kt` of kpui-core, `Rope.kt` and three packages in other places it still compiled.
    Not done: C# namespaces, class names in quotes, manifests and build files.
  - [x] The same for languages whose server knows it (`workspace/willRenameFiles`: TypeScript 7's,
    rust-analyzer, Pyright for folders), asked before a file or folder is moved or gets another
    name. A server that takes more than ten seconds or fails holds nothing up; the status bar
    says so. Only a server that runs is asked, so one file of the language must have been open.
  - [x] Files save themselves: a second after the last change, when their project is left and
    when the window closes (which used to drop what was not saved). Ctrl+S still works, and
    the settings turn it off. A save that nobody asked for compares the file with what it held
    when it was read or written last (`FileMark`): one that another program changed, or
    deleted, or that is not UTF-8, is left alone, and the status bar offers "Keep mine" and
    "Load from disk". A word an input method is composing goes on through a save. "Save
    changes?" is asked only with the setting off, or where a file could not be written.
    Pictures `ide-changed-on-disk*`, `ide-settings-autosave`.
  - [x] PNG, JPEG, WebP and GIF files show as pictures instead of code (`PictureView`,
    `PictureFile`), moving ones play: whole at first, then larger and smaller with the buttons over
    them, Ctrl and the wheel, two fingers or the keys `+`, `-`, `0` and `1`. They are only looked
    at, never written, and shown anew when another program changes them. A file is refused by what
    its header says before it is decoded, above 16 MB, 8192 pixels a side or 26 million in all. Not
    done: SVG, which opens as the text it is, and pictures in Git's differences. Pictures `picture-*`.
  - [x] The settings (look, font size, tab size, saving automatically) are kept across projects
    and starts: in `~/.config/kpui-editor/settings` for the JVM's and the native program, one
    `name=value` a line, and in the app's preferences on Android.
  - [x] What another program writes to an open file (git, a formatter, another editor) shows in
    its tab by itself: the folders of the open files are watched, on Android they are read again
    when the editor comes back to the front. Only the lines that differ are replaced, so the
    caret, the folds and the lines in sight stay where they are, and Ctrl+Z brings the old text
    back. A file that has unsaved changes here as well is asked about, as before.
  - [x] What changed since the last commit, asked of the `git` program: a
    strip beside new and changed lines and a wedge where lines are gone, following the typing;
    a click shows the old lines, with Rollback (Ctrl+Alt+Z, for a selection too), Copy, and the
    way to the next and the previous change (Alt+F3, Alt+Shift+F3; IntelliJ's keys add carets
    here). Names in the tree and the tabs are coloured as in IntelliJ, the status bar names the
    branch, and a commit or a checkout made elsewhere shows by itself. In the JVM's and the
    native program, and from a phone in a project on a computer, whose Git answers over the
    remote protocol (the branch stands in the drawer there). Pictures `git-*`.
  - [x] A terminal under the editors (Alt+F12, the stripe's button, View): the user's shell on
    K14's grid, in the project's folder or, from the tree's menu, in the one selected; more
    of them in tabs (Ctrl+Shift+T), which go on while the tool window is hidden and end with
    the project. The terminal takes every key but the few bound for it (`IdeKeys.TERMINAL`),
    so Ctrl+C, Ctrl+D, Ctrl+R and Ctrl+W are the shell's. Linux only: the pseudo-terminal is
    opened through the C library, by Java's FFM in the JVM's program (`LinuxShells`) and
    directly in the native one (`PosixShells`), and one common loop (`PtyShell`) carries the
    bytes, asleep while nothing happens. Pictures in `examples/editor/desktop/build/terminal/`.
    A file that the output names (`File.kt:12:5`, `Cart.cs(12,5)`, a stack trace, `git status`)
    is underlined under the pointer once it is known to be there, and a click opens it at its
    line (`OutputPlaces`, `TerminalGrid.links`). A web address opens in the browser
    (`WebAddresses`), also the one that a stopped language server's last words name. Not done:
    a phone's shell on the computer.
  - [x] Running from the code, where there is a terminal: a green arrow takes the place of the
    line number at a `main`, a test and a class of tests (Kotlin, Java, C#; programs also in
    C, C++, Python and shell scripts; `RunPlaces`), and starts it in a tab of the terminal, so
    that programs that ask for input work and a file named in an error opens with a click.
    Shift+F10 runs again what ran last, Ctrl+Shift+F10 what the caret is in, Ctrl+F2 stops
    it; the same in the Run menu and beside the magnifier. The open files are saved first. The
    command is the one a person would type (`RunCommands`): Gradle's task for the file's
    module and source set, Maven, `dotnet run` and `dotnet test`, CMake's target, or the
    compiler for a file on its own; it starts from the user's shell, whose settings say
    where the tools are. Beside the output of tests stands a tree of how each ended (`TestPane`),
    read from the files that Gradle, Maven and `dotnet test` write (`TestReports`): a failed
    one shows its message and the calls in the project's files, Enter goes to the line, "Rerun
    failed" runs only those, and the arrows in the code get a tick or a cross. While they run
    the count and the tree grow by what the tool prints (`TestOutput`): Gradle names what failed
    and counts the rest, .NET names every test, Maven's files are read class by class.
    Alt+Shift+F10 shows the command to change it, for arguments or variables; the arrow uses the
    changed one from then on. What ran last is kept with the project's open files. Pictures `run-*`.
  - [x] Debugging Kotlin and Java, where there is a terminal: a click on a line's number or
    Ctrl+F8 sets a breakpoint (the next line that does something, `Breakpoints`), which moves
    with the text and is kept with the project. The beetle beside the run arrow and Shift+F9 start
    what ran last so that it stops there, Ctrl+Shift+F9 what the caret is in. The command is
    the one that runs it, told to wait for a debugger (`DebugCommands`: Gradle's `--debug-jvm`,
    Maven's Surefire, `java` itself; port 5005), so it needs nothing installed. The line it is held at is
    coloured, with what the variables are behind the lines (`InlineValues`) and in the card
    under the pointer; the tool window (`DebugTool`) has the calls, the libraries' folded, the
    threads, and the variables with what is in them, those that changed coloured. F8, F7 and
    Shift+F8 step over, into and out, F9 goes on, Alt+F9 runs to the caret, Alt+F10 goes back
    to the line. `JvmDebugger` speaks the JVM's wire protocol (JDWP) itself, in common code
    over a plain socket (`SocketLinks`, `PosixLinks` in the native program), and finds the
    lines of Kotlin's inline functions by their source map (`SourceMap`).
    A right click on the dot, a long press or Ctrl+Shift+F8 asks for a condition, `items.size > 10`;
    Alt+F8 goes to the field over the variables that works out an expression where the program is
    held, or changes something with `=`; what is pinned there is asked again at each stop. It
    understands what Kotlin and Java have in common, with `?.`, `?:`, `is` and `in`, calls the
    program's functions, Kotlin's extensions among them (`Expressions`, `Evaluator`), and knows no
    lambdas. The program always stops at an exception that nothing catches, and with the
    lightning in the tool window at each that comes through its own code. "Attach to a program…"
    in the Run menu (Ctrl+Alt+F5) debugs one that runs already: at a port, with the option it has
    to be started with to copy, or an app on a phone or an emulator, which `adb` finds
    (`AndroidApps`; debug builds only). Stop lets go of it then, and it runs on.
    Pictures `debug-*`.
  - [x] Debugging Python, C and C++, JavaScript and TypeScript with the same keys and the same window
    (`Debugger`): breakpoints with conditions, steps, variables, expressions, exceptions. Python goes through
    debugpy and C and C++ through gdb and `gdbserver`, by the protocol that debug adapters share (DAP,
    `AdapterDebugger`); what is missing is said in the terminal with the command that installs it. Node.js
    needs nothing: `NodeDebugger` speaks its inspector's protocol (`WebSocketLink`). A Python, JavaScript or
    TypeScript file without a `main` runs from the menu too, TypeScript where Node runs it as it is (22.18 on).
    Not done: these languages' tests, attaching to one of them that runs already, C# (its free adapter,
    netcoredbg, is for a later part), source maps. An error while an ES module is loaded never counts as
    uncaught for Node: only "every exception" stops there. Pictures `debug-python-*`.
  - [x] Committing (Ctrl+K, the stripe's "C", the Git menu): the changed and the new files with
    ticks take the place of the tree, over the message and the button; new files are not ticked
    by themselves. The file that is selected shows what changed in it, over the editors: gone
    and new lines one under the other, code coloured, far lines behind a row that opens
    (`FileDiff`, `DiffView`), with Rollback for the whole file. The `git` program commits
    exactly the ticked files as they are on disk (`git commit --only`), whatever else is in the
    index, runs the repository's hooks and shows what they or Git have against it; the last
    commit can be changed instead; a merge goes in as a whole once no file has conflict marks.
    A push (Ctrl+Shift+K, or the button that counts the commits) runs in the terminal, where
    Git can ask for a password. Pictures `commit-*`.
  - [x] Committing a part of a file: each change in the comparison has a tick (on a phone a tap
    anywhere on it), and what stays out is in the file as before, for the next commit. The text
    that goes in is made from the committed one (`FileDiff.part`) and put into an index of its
    own, so that hooks run and what waits in the repository's index stays there; the same from a
    phone in a project on a computer. The choice follows the file while it is edited; where it
    is no longer clear what was left out, the commit asks to look again. A click on the numbers of
    a line does the same for this line alone, with Shift for all from the last one on; on a phone
    a long press. A line that is gone and stays out is in the commit, a new one is not, each in
    its place. Of a new file some lines can go in too. Pictures `commit-lines-*`, `commit-new-file`.
  - [x] Stash: a button beside the commit puts the ticked files away as a whole, new ones too, with
    the message as their name; the list under the files shows what is in each and what was changed
    in it, brings it back or deletes it after a question. What would be written over keeps it
    from coming back before anything is touched, since Git itself would stop half-way; where a
    commit changed the same lines, the files say so and the stash stays. The same from a phone in
    a project on a computer. Not done: putting away single changes or lines. Pictures `stash-*`,
    `git-phone-stash-*`.
  - [x] Branches (a click on the branch in the status bar, Ctrl+Shift+B, the Git menu): those
    here and those that only a remote has, the last committed to first, found by a few letters
    of the name; a name that is not there makes a new branch. The open files are saved before
    and follow to the other branch; where Git refuses, the list says why. Pull (Ctrl+T) and
    Fetch run in the terminal. The dots of a line, or the right arrow key, merge the branch into
    the current one, rename or delete it; where commits are on no other branch, it says how many
    are lost first. A merge that stops at a conflict goes on where the commit is made, or is
    given up there. The current branch can also be rebased onto another one: at a conflict the
    commit's panel says at which commit it stands and goes on or gives up, and mine is what the
    own commit has, though Git writes it as what comes in. Commits that are pushed already are
    asked about first; the push after it replaces what is there, only after a question and only
    where nobody else pushed since (`--force-with-lease --force-if-includes`). A branch on the
    remote can be deleted there, always after a question. Pictures `branches-*`, `rebase-*`,
    `force-push-*`.
  - [x] A changed picture shows as one (PNG, JPEG, WebP, GIF): what it was beside what it is, on a
    phone one over the other, each with its size and the buttons of a picture; in the commit, in a
    stash and in the log, also from a phone. Where Git LFS keeps one, whose place Git fills with a
    text, that side says so. An SVG file still shows the lines that changed. Not done: one over the
    other to slide between, both looked at closer in one go. Pictures `git-pictures-*`.
  - [x] The conflicts of a merge, a pull or a rebase in the text itself (`Conflict`): in a file that
    Git has as one in conflict the lines of the two sides lie on two colours, and a bar over the
    text goes from one place to the next and keeps mine, theirs or both of the one at the caret
    (Alt+Enter there has the same), each as one step to undo. The commit's panel says which files
    are still open and which are solved. "Before" in the bar shows what stood in the place of the
    conflict at the caret before both sides changed it, from the text that Git keeps of it while
    the merge waits, or from the marks where Git was told to write it there (`merge.conflictStyle`).
    "Side by side" shows mine, the result and theirs beside each other in the place of the text
    (`ThreeSides`), each place on the same rows in all three: an arrow at a side's lines takes them,
    and what came of the merge can be compared with both sides until it is committed. Not done:
    typing in the middle there, a phone. Pictures `conflicts-*`, `git-phone-solve-*`,
    `git-phone-before-*`.
  - [x] Git from a phone in a project on a computer: committing, branches, the log and who wrote
    a line go over the remote protocol (`RemoteGit`, `GitHost`), and the computer's `git` does
    them, with its name, keys and hooks. From the drawer, each fills the phone's screen, and back
    leads through it step by step. Push, pull and fetch run there without a terminal: Git may
    ask for nothing then, and where it needs a password the panel says so. A computer with an
    older editor is only read, as before. Not done: the names beside the lines on a phone, whose
    column is too wide for it. Pictures `git-phone-*`.
  - [x] Why a language server is gone: a click on it in the status bar shows the last lines it
    wrote before it stopped (`kotlin-lsp` builds expire some weeks after their release), or how
    to install it, and starts it again, as "Restart language server" does for one that is
    stuck. A server on another computer says it too. Pictures `server-*`.
  - [x] The log (Alt+9, the stripe's "L", the Git menu) in the tool window under the editors: the
    commits with the branches and tags at them, found by a word of their message or by their id;
    the selected one's message and files, and what it changed in a file over the editors. "Git
    history" in the tree's menu and in the Git menu shows one file's commits, through its
    renames. Another branch's commits show too, all of them or only those that the current one
    does not have ("Show its commits" at a branch, or the list in the log). A commit can be taken
    back ("Revert", also a merge) or brought over from another branch ("Cherry-pick"), each in a new
    commit; one that does not fit goes on in the commit's panel, as a merge does. Lines beside the
    commits lead from each to those before it (`CommitLines`), and "All branches" in the list
    shows those of every branch and tag in one. Several commits are selected with Ctrl and Shift as
    files are: they show what they changed together, or how two of them differ, and are taken
    back, brought over or joined in one go. Pictures `log-*`.
  - [x] The texts that a file had before, with Git or without, since the editor saves by itself
    ("Local history" in the File menu and in the tree's; `LocalHistory`, `RecordedFs`): what was
    there before the editor changed the file, at most one in a minute, before another program or
    Git did, and before it was deleted. Each is compared with the file as it is and brought back
    as a change that undo takes back; "Deleted files" lists those. They are kept for thirty days,
    the older the fewer, in `~/.local/state/kpui-editor/history/` or in the app's own folder. Not
    done: the web page; from a phone those of a project on a computer, which the computer keeps.
    Pictures `history-*`.
  - [x] Templates behind a value, IntelliJ's postfix completion (`Postfixes`): `users.for` and Tab
    write a loop over `users`, `a == b.if` an `if`, `load().val` a variable with a name that fits.
    For Kotlin, Java, C#, C and C++, JavaScript and TypeScript, Go, Rust and Python; those that
    make a statement are offered only where the value is one. What stands before the dot is read
    from the tokens, no types are known: `count.for` is offered as well. Picture `postfix-dark`.
  - [x] What is still to be done, IntelliJ's TODO ("TODO" in the View menu; `Todos`, `TodoTool`):
    the comments of the project's files that say `TODO` or `FIXME`, and Kotlin's `TODO()`, file by
    file in the tool window. The list follows the files while it is open, and in the code such a
    comment has a colour of its own from its mark on. Not done: marks of one's own choice.
    Pictures `todo-*`.
  - [x] Two texts of one's own choice beside each other (`OwnComparison`): the clipboard and what
    is selected in the file in front or all of it ("Compare with clipboard" in the Edit menu and
    the code's), two files chosen in the tree, or the one there and the file in front. Not done:
    taking single changes over. Pictures `compare-*`.
  - [x] Columns: dragging with Alt held selects a rectangle over the lines (`Document.selectColumns`),
    each line a selection of its own that the keys work in; straight down it is a caret in each.
    Lines that end before the rectangle stay out. Alt+click still adds a caret, and with Shift as
    well the drag selects from that caret on. Picture `columns-light`.
  - [x] Sticky lines: the lines that begin the class, the function and the other blocks in view stay
    at the top while the code scrolls (`StickyLines`, from the blocks that fold, so in every language
    and for a page's headings). At most five and no more than a quarter of the rows, the outermost
    first; a click goes there, and the caret never hides behind them. A box in the settings turns
    them off. Pictures `sticky-*`.
  - [x] Extract Variable (Ctrl+Alt+V, `ExtractVariable`): the selected expression, or one of those
    around the caret, becomes a variable before its statement, on request in every place of the
    block; a caret in each of its names lets the user name it. For the nine languages with postfix
    templates, from their tokens. Where the variable would need braces first, or a loop works the
    value out each time, it says so. Tried at 2,763 places of real code: the parsers of Kotlin, Go,
    Rust, Python, JavaScript and Java accept what it wrote.
    Pictures `extract-*`, `extracted-*`.
  - [x] Extract Method (Ctrl+Alt+M, `ExtractMethod`): the selected statements, or an expression, become a method
    behind the one around them, and a call stands in their place. It is given the variables that the code uses and gives
    back what the lines below need, up to three values. For Kotlin, Java, C#, JavaScript, TypeScript, Go and Python, from
    their tokens (`CodeShape`, `LocalNames`, `ValueTypes`). Types come from the text, the project's declarations and the
    language server's hints. The caret stands in both names; Tab goes on to each type that nobody knows. Where a `return`,
    a `break` or a value would mean something else, it says so instead. Tried at about 4,500 places of real
    code: the compilers of Go and Python accept 99 % of what it wrote, Kotlin's 97 %. Not done: C, C++ and Rust,
    and calling the method from other places with the same code. Pictures `extract-method-*`.
  - [x] Inline Variable (Ctrl+Alt+N, `InlineVariable`): the way back from Extract Variable, in the same
    languages. The value stands where the variable was, in parentheses where it needs them and in the
    `${ }` of strings too, and the declaration goes; from one of several uses for that one alone as well.
    It refuses where the variable, or something its value is made of, gets another value in between, and
    says so first where a call would be made several times. Pictures `inline-*`.
  - [x] Rename without a language server (Shift+F6, `RenameLocal`): parameters, variables and functions that only a
    function knows, in the languages of Extract Method, by where the brackets and declarations say that a name is known.
    It changes them in strings, in `@param` of the comment and in the calls of this file that say a parameter's name, and
    writes `{ size: cups }` where the name was a field's too. The field says at once when the new name means something else
    already; where another file says the parameter's name, or others know it, it leaves it alone. Tried with 24,000 names
    in real code: the compilers of Kotlin, Java, C#, Go and Python and TypeScript's own service find the same meanings
    as before. Not done: names that a whole file or class knows, and C, C++ and Rust.
    Pictures `ide-rename-offline*`.
  - [x] Long lines go on below (IntelliJ's soft wrap, `WrapRows`): by default in Markdown, AsciiDoc and
    plain text, for all other files by a setting, for one file by "Wrap long lines" in the View menu. A
    line breaks behind a space and goes on as far in as it begins, behind the sign of a list. Rows
    are what the view, the carets, Home and End, the folds and a screen reader count with. After an
    edit only the lines that changed are counted again: 0.2 ms in a text of half a megabyte. Texts of more
    than 2 million characters and lines of more than 100,000 are not wrapped. Pictures `wrap-*`.
  - [x] What random input finds: `RandomInputTest` does whatever comes to a document and checks after each step that
    the selections, the rows, the marks, the colours and the history are whole. It found that joining lines did nothing
    in files from Windows and left two words without a space over a blank line, that cutting from carets on the last lines
    failed, and that a keyboard could delete half of an emoji. Damaged files of twenty languages, given to everything that
    reads code, found two failures and two stretches of seconds, which are gone.
  - [x] Very large files, such as logs: a file of a megabyte and more is read in parts by all cores at once, straight into
    the pieces of a `Rope` (`ProjectFs.readRope`, `FileText`), and what it is compared with on the disk is worked out only
    when something is saved. 100 MB took 0.5 s to read on the JVM and 0.9 s in the native program, now 0.1 s in both.
    Typing at the end of a log no longer reads all lines above it (1.4 s for the first character of 100 MB), and finding a
    text in it reads piece by piece (`SearchQuery.findAll`) instead of copying the whole file into one string.
  - [x] Where a comparison with Zed had the editor behind: the search through a project, and the start on the JVM.
    Find in Files looks at once when it is asked for and at Enter, and waits (75 ms, before 150) only while a word is
    typed. A file is looked through as bytes and becomes a text only where the word may be in it (`ByteScan`,
    `ProjectFs.readIfHas`), the files are read where reading runs (`ProjectFs.readsOn`) instead of changing the thread
    for each, and the project's files are listed before the first search asks for them. The 2,500 files of this
    repository without a match took 0.18 s in the native program and 0.3 s the first time on the JVM, now 0.04 and
    0.17 s; the wait and the listing (0.04 s natively, 0.2 s the first time on the JVM) came on top. The programs
    begin to read the files they will show before their window is made (`ReadAhead`), and the window's first picture
    has the text and the tabs of the last time, where it was an empty editor first. On the JVM the fonts are looked
    up while the window is made and once per family (kpui-core): with two thousand fonts installed the first picture
    spent 40 ms asking fontconfig for them. A file of 60 lines was on the screen after 0.43 s there, now after
    0.37 s. Not measured here: against Zed itself, on a GPU, and in watts, which the laptop has to show. Not done:
    the same look at the fonts in the native program (17 ms there).
  - [x] Fewer pictures while the system saves power. In that comparison Zed drew 30 pictures a second while the
    laptop's power profile was "power saver", the editor as many as the screen shows (96 and 119), and so a text that
    scrolled cost it more watts (2.6 and 3.5 against 2.2). Now the editor's window draws at most 30 a second while
    the profile is "power saver" (`Window.maxFrameRate` in kpui-core, followed by the JVM's and the native desktop
    window). Only pictures that follow one another are held back: the first after a pause and the one after a key,
    typed text or a click come at once, so a typed letter shows as soon as before. The settings offer 60 and no
    limit too (`EditorSettings.savingFrames`), on systems where the profile can be read: the programs ask
    power-profiles-daemon, or TLP and tuned under the same names, through `gdbus`, and follow its changes
    (`PowerProfile`). Not measured: watts, on the laptop. Not done: Android, where the system has a battery saver
    of its own and the screen sets the step; the browser; macOS and Windows.
  - [x] What a find field opens with is selected: typing takes its place, in the editor's bar, in a PDF's and in Find in
    Files, also when they are asked for again while they are open, from the code or from the field itself (`focusAnew`).
  - [x] Matches of Find in Files edited where they are found: "Edit in place" shows them with the
    lines around them, file under file, in one text (`Excerpts`, `PlacesEditor`). Several carets,
    undo and the rest go across the files; each change goes to the file's own editor, which saves
    it, and what changes there comes back. The files' names cannot be changed; a click on one, or
    Ctrl+B in a place, opens the file.
  - [x] Find and Replace in Files on a phone: over the whole screen, with rows for a finger; a tap opens the match, and
    "Edit in place" is there too. The magnifier's search for a file has a row that looks for the typed text inside the
    files, since a phone has no Ctrl+Shift+F. Pictures `find-phone-*`.
  - [x] Find Usages, implementations, calls, types and problems on a phone: each fills the screen as Find in Files does.
    A tap opens a place, without calling the keyboard over it, and Back returns to the list where it was scrolled to, so
    that one can go through the places.
    Find usages stands in the toolbar over a selected name, the others in the command palette where the file's language
    or its server knows them, and the drawer counts the problems. A search that takes a while says so at the name.
    Pictures `places-phone-*`. Not done: the terminal, running and debugging on a phone.
  - [x] 44 more languages: Lua, Ruby, PHP, Swift, Dart, Zig, Scala, Groovy, Haskell, OCaml, F#, Elixir, Erlang, R, Julia,
    Perl, Terraform, Nix, CMake, Protocol Buffers, GraphQL, PowerShell, shaders and others, with their colours, comments,
    folding, indentation, outline and Go to Symbol. Most are data, a `LanguageDescription` in `Languages`, which one tokenizer
    (`DescribedTokenizer`) and one outline (`DescribedOutline`) read; PHP in its pages, Makefiles, patches and LaTeX have
    a tokenizer each. They are coloured between a Markdown text's fences too, where Rust and Go were left out before, and a
    script without an ending is known by its first line (`#!/usr/bin/env ruby`). Ruby, PHP and Perl were compared with
    their own parsers. Not done: their language servers by themselves (`--lsp=` takes one), running their files. Pictures
    `language-*`.
  - [x] Languages of the user's own, described in files (what Zed needs an extension for): a JSON file with the keys of a
    `LanguageDescription` gives a language its colours, comments, folding, indentation, outline and Go to Symbol
    (`LanguageFile`, `OwnLanguages`). One file per language in the project's `.kpui-editor/languages`, which goes along with
    the project to every platform, and `~/.config/kpui-editor/languages.json` for every project on the desktop. They come
    before the editor's own, so that one of those can be described anew; `"like": "Lua"` starts from one. "Describe a
    language…" in the File menu asks for the files' ending and opens the description, made from an example or from what the
    editor knows of that language. Saving it colours the open files at once, also between a Markdown text's fences, and the
    status bar says what is wrong in a file, whose other keys still count. Sixty thousand descriptions thrown together at
    random were read without a failure; they found that a Ruby `%` quote with a sign beyond ASCII left a state too large
    for a text's fences. The keys are explained in `examples/editor/LANGUAGES.md`, whose examples a test reads. Not done:
    marking what is wrong in the file itself, completion of the keys, tokenizers of the user's own (a description cannot
    say what a word means from where it stands). Pictures `own-language-*`.
  - [x] CSV and TSV files as tables: beside the text, as the page of a Markdown file is, with the same three buttons
    (Text, Both, Table). `TableText` finds what parts the values (comma,
    semicolon, tab or bar, from the first rows), reads values in quotes with line breaks in them, and keeps only where
    each value is in the text, so that half a million rows cost two numbers a value. The row that names the columns
    stays at the top; a click on a name sorts by it, numbers as numbers (also `1.234,5` and `1,5` where semicolons
    part the values), a second one the other way round, a third one puts the rows back. A value that is clicked or
    gone to with the arrow keys is selected in the text, Ctrl+C copies it, Enter goes to it in the text, and the table
    follows the text while it is scrolled or typed in. In the text each column has a colour of its own
    (`ValuesTokenizer`). Not done: changing a value in the table itself, a filter, hiding columns, more than 60
    columns (the rest are counted), a header that the file does not have is not asked for. Pictures `table-*`.
  - [x] Projects on another machine over SSH (File | Open over SSH…, the start screen, `--ssh=user@machine:/folder`;
    Zed's and VS Code's remote projects), on the JVM desktop. Nothing of the editor runs on the other machine and
    nothing is installed there: the editor starts this machine's own `ssh`, which signs in with the user's keys and
    `~/.ssh/config`, and speaks SFTP to it for the files (`Sftp`, version 3, in common code; `SshFs`). Git, the
    language servers that are installed there and the terminal are started there by `ssh` (`SshProject`,
    `SshShells`), so the code is read, built and run where it lies; all of them share one connection (ssh's
    `ControlMaster`), so signing in takes its time once. A file is read in pieces that are asked for sixteen at a time, a
    folder that is watched is listed every two seconds, a connection that was lost (a laptop that slept) is opened
    again at the next request, and what `ssh` complains about is said in words that tell what to do (a machine it
    has not met, a key that is not taken). The project is remembered by its address among the recent ones.
    Tests ask a server in memory on every platform (`FakeSftpServer`) and a real `sshd` where one is installed
    (`SshProjectTest`). Not done: typing a password in the editor (ssh uses the desktop's own window for it where
    `SSH_ASKPASS` is set), the debugger, PDF files, forwarding a port, the native program and Android, a search
    that runs on the other machine (Find in Files reads each file), and a save is written into the file itself, so a
    connection that ends in the middle of one leaves half a file. Pictures `ssh-*`.
  - [x] Several branches at once, each in a folder of its own (Git's worktrees): the list of branches says which
    folder one is checked out in and opens it there, and its menu checks a branch out beside the project, or a new
    one that starts there. Deleting such a folder asks first where something in it is in no commit.
  - [x] The last commits made anew before they are pushed ("Edit…" at a commit in the log; Git's
    `rebase --interactive`, `RewritePlan`): in a list from that commit to the last one, each can get
    another message, go into the one below, change its place or be left out. It says how many of them
    are pushed already. Git does all of it in one go; a commit that does not fit in its new place
    stops as in a rebase, and the new messages still come when it goes on, also from a terminal. Not
    done: across a merge, splitting a commit. Pictures `rewrite-*`, `git-phone-rewrite-*`.
  - [x] Who wrote a line ("Annotate with Git blame" in the Git menu): the day and the author in a
    column before the line numbers, which stay at their lines while something is typed; a line
    that no commit has yet is left empty. The commit's message shows under the pointer, and a
    click opens it in the log with what it did to the file. Not done: hiding a commit that only
    formatted (Git's own `blame.ignoreRevsFile` is followed). Pictures `authors-*`.
  - [x] In the browser: `examples/editor/web` is the same IDE as a web page, published under
    `/editor/`. Its projects are folders of the computer, read and written in place in browsers
    based on Chromium (the File System API; the page asks once and remembers the folder), and
    copies kept in the browser's own storage elsewhere, which can be downloaded as a ZIP. A
    folder or files dropped onto the page open the same two ways. A public repository opens by
    its address, only to be read (`?repo=github.com/owner/name` links to one): from GitHub,
    GitLab, and Forgejo where its server lets web pages ask it, but not from Bitbucket. GitHub and
    GitLab give their files one by one, so a search looks into those opened before. The
    first visit opens a small sample project. Once it was open, the page starts without a network
    and can be installed; the system then offers it for source files ("Open with", Chromium only). Keys the browser keeps for itself (Ctrl+N, Ctrl+W,
    Ctrl+Tab) have others there, and the menus name them. Not done: a terminal, Git and
    language servers, which need a program beside the page; Safari, which nobody has checked.

**Later, not planned yet.** The GPU renderer on Android, only if EM1's measurements show
`android.graphics` as the bottleneck; and iOS, which needs a host of its own and a Mac, deferred
like M5b.

**Acceptance (track).** The kpui repository can be browsed and edited in the editor for a full
working day without switching to another editor; on an Android phone, a folder of the repository
can be opened, a file edited and saved without another app, and in remote mode with diagnostics
from the desktop's language server. The editor's scenarios are part of `./gradlew :benchmarks:run`.

### Everyday phones track (X)

Last in the order, after step 5. The aim is a phone on which every app a person uses each day
can be a kpui app, without Samsung's or Google's services, and on which switching costs
nothing: whatever a person had before comes along. Each change is optional; nothing forces a
user to give up an app they want to keep.

From this track on the apps also aim at privacy (added 2026-12-14): as little data as possible
goes to Samsung, Google or any other company, and what has to leave the phone goes to a service
in the EU, one the user runs, or one the user picked. Three levels, from fully in kpui's hands
to barely at all:

1. **The kpui apps themselves (X4).** Entirely ours: no tracking, no Google libraries, every
   request to a server the user can see and change. This holds on every phone.
2. **A stock phone (X5).** On Samsung's One UI or a Pixel with Google's Android the system
   itself talks to Samsung and Google, and no app can stop that without root. What an app can
   do is show what is shared, lead to the switches that reduce it, and make the replaced apps
   unnecessary, so that they can be turned off. Less, not nothing; the apps say so honestly.
3. **A phone without Google (X6).** Where the bootloader can be unlocked, a system without
   Google's services (/e/OS from France, LineageOS, GrapheneOS on Pixels) removes the rest, and
   the kpui apps cover what Google's apps did. kpui builds no system of its own; it makes sure
   its apps are complete there.

- [ ] X1 Downloads through F-Droid
- [ ] X2 Replacing Samsung's and Google's apps and services · Depends on: X1, the items of
  [APPS-ROADMAP.md](APPS-ROADMAP.md)
- [ ] X3 Moving from WhatsApp to the messenger, contacts included · Depends on: the messenger's
  C1 to C5 ([MESSENGER-ROADMAP.md](MESSENGER-ROADMAP.md)), U3
- [ ] X4 Private by default: EU and self-hosted services in every kpui app · Depends on: — (the
  rules apply at once to new apps; the audit of the existing ones can start any time)
- [ ] X5 Less data to Samsung and Google on a stock phone · Depends on: X2, W9
- [ ] X6 Complete on phones without Google's services · Depends on: X1, X2, X4

**X1 · Downloads through F-Droid.** The launcher and the apps go into F-Droid's main repository,
built by F-Droid from the source: reproducible builds, no proprietary dependencies (no Google
Play Services, no Firebase), the metadata and screenshots in the repository (fastlane layout)
and a signed release per tag. Until F-Droid has accepted them, a repository of the project's own
that F-Droid's client can add. Each app is its own package, so a person installs only the ones
they want. How updates reach people, and what an update must keep, is planned in
[UPDATES-ROADMAP.md](UPDATES-ROADMAP.md) (R0 to R13): at first only through F-Droid (decided
2026-12-28), and from a computer over the cable on phones that Google's check would stop (R12).

**X2 · Replacing Samsung's and Google's apps and services.** A list of what a phone uses every
day and the kpui app or open service that takes its place: launcher, phone, messages, contacts,
gallery, camera, clock and alarms, calculator, notes, weather, a PDF reader, calendar, files,
keyboard, browser shell, maps (on OpenStreetMap), a settings page, notifications without
Firebase (UnifiedPush), backup, and sync of contacts and calendar (CalDAV and CardDAV). The apps
themselves are built in APPS-ROADMAP.md (W1 to W10, with U4's navigation inside an app); this
item makes the list and the switch. Each entry says what it can do and what it cannot yet, and
each app can become the phone's default (the roles in U1). Data stays where it is: a kpui app
reads the phone's own stores (contacts, media, call log, SMS), so switching back is always
possible.
The choice between an app and its replacement is the launcher's page "Your apps"
([LAUNCHER-ROADMAP.md](LAUNCHER-ROADMAP.md), H18).

**X3 · Moving from WhatsApp to the messenger, contacts included.** Only if the user wants to;
WhatsApp stays installed as long as they like. A switch must not cost anything the person had,
or it puts them off. So:

- All contacts come along. They are read from the phone's contacts (U3), the same ones
  WhatsApp uses, and the messenger shows at once who can already be reached through Matrix
  (an opt-in lookup of hashed numbers on an identity server) and offers to invite the others by
  SMS or a link.
- Groups: the members of a WhatsApp group (from an export) become a suggested Matrix room.
- Chat history: WhatsApp's own export (a text file with the media, per chat) is imported into
  the matching room, with dates, senders and pictures, and marked as imported.
- No bridge and no automation of WhatsApp: that breaks its terms and risks the user's account
  (MESSENGER-ROADMAP.md, "Not planned"). The import only reads what WhatsApp lets the user
  export.
- A guided first start: what comes along, what does not (calls, status) and how to undo it.

**X4 · Private by default.** Rules for every kpui app and for the framework, so that privacy
does not depend on remembering it per app:

- The framework itself makes no network request and asks for no permission; `kpui-core` and
  `kpui-components` stay without `INTERNET` in their Android manifests, and a test or a check in
  `verify` keeps it so. An app built on kpui sends only what its author sends.
- The apps: no analytics, no advertising ID, no crash reporter of a company, no Google Play
  Services, no Firebase. The feedback button ("for later" in "What comes next") sends nothing
  without the user seeing it first, and to the project's own place.
- Every server an app talks to is a setting with a default that needs no account and is in the
  EU or self-hostable, and the app's privacy page names it with its operator and policy (as the
  messenger's C10 does). Defaults to start from, each to be confirmed in its PR: the launcher's
  web search goes to a search engine the user picks, defaulting to a European one (done:
  Startpage, with Ecosia, Qwant and others to choose); weather from the national service or Open-Meteo
  (W5); maps from OpenStreetMap tiles of a European host (W8); push through UnifiedPush with a
  distributor the user chooses (ntfy, self-hosted or an EU instance), never Firebase; contacts
  and calendar sync over CardDAV and CalDAV to a server of the user's choice (Nextcloud, or an
  EU provider such as mailbox.org or Posteo); the messenger's homeserver and identity server in
  the EU (C11's guide); backups encrypted on the phone before they go anywhere.
- No service of kpui's own is a hard dependency. Where a default needs a server that does not
  exist in a usable form (a push distributor, say), the project may run one in the EU, but the
  app works with any other, and the guide to run it oneself comes with it. Running services
  makes the project the processor of other people's data under the GDPR, so each one needs the
  maintainer's decision.
- Fonts, icons and pictures come with the app; nothing is loaded from a CDN at run time.
- A test per app with a mock HTTP engine checks that it talks only to the configured servers
  (as C10 does for the messenger), and `examples/apps` gets a page that lists, per app, every
  server and why.
- The first item: go through the existing apps (launcher, photos, messages, phone, calculator,
  the gallery) and the web gallery, and list every request they make today.

**X5 · Less data to Samsung and Google on a stock phone.** Without root an app cannot stop the
system's own traffic: Samsung's account, its diagnostics and Galaxy Store, Google Play Services,
location accuracy, backup to Samsung Cloud or Google Drive. What kpui can do:

- A privacy check, a page in W9's settings: what the phone shares and with whom, each line with
  its state where Android lets an app read it and a button to the system's page that changes it.
  The switches that exist on most phones: deleting the advertising ID (Android 12 and later),
  usage and diagnostics, Google's location accuracy and Wi-Fi and Bluetooth scanning, backup,
  personalised ads, Samsung's customisation service and Smart suggestions, Private DNS set to a
  European resolver (DNS4EU, or Quad9 in Switzerland), and which apps may use location, the
  microphone and contacts.
- Once a kpui app has replaced one of Samsung's or Google's (X2), the check offers to disable
  the old one ("Disable" in the app's info page). Removing system apps for the user (`pm
  uninstall --user 0` over adb or Shizuku) is a guide, not a button: it can break updates and
  other apps, and the guide says what is safe on which phone and how to undo it.
- Google Play Services stay where the user needs them: banking apps, some games and Google Pay
  depend on them and on Play Integrity. The check says this plainly rather than promising a
  phone without Google on a stock system.
- An optional on-device firewall (Android's `VpnService`, as NetGuard and RethinkDNS do) that
  blocks known tracking hosts and shows which app talks to whom. It takes the phone's only VPN
  slot, so it is off by default and may become an app of its own or be left to those apps.
- Checked on the maintainer's Galaxy S24 (One UI) and on a Pixel; Samsung's switches move
  between One UI versions, so each line names the version it was checked on.

The check, first part (2026-12-29): "Privacy" in kpui Settings is a page of its own
(`PrivacyCheck.kt`, Android's side in `PhonePrivacy.kt`). It says how many of the phone's switches
share something and lists them, each with what goes out, what changes without it, and the way to
the switch; private DNS comes with three European servers to copy. Below stand the apps that may
use the location, the microphone, the camera and the contacts, those that know the location while
closed first. It is private by design: it asks for no permission, not the one for advertising nor
the one that shows every app; it reads only while the page shows, and keeps and sends nothing.
What Android does not tell an app is said as such.

What an ordinary app may read, measured on Android 17 (emulator with Google Play) by moving each
switch and reading again; none of the names is public API:

| Switch | Read from | Page |
| --- | --- | --- |
| Advertising ID | nothing (needs the permission for advertising) | `com.google.android.gms.settings.ADS_PRIVACY` |
| Usage and diagnostics | global `multi_cb`, 1 on, 2 or 0 off | `android.settings.PRIVACY_ADVANCED_SETTINGS` (Google's own page is not exported) |
| Samsung's diagnostics | system `samsung_errorlog_agree` | `com.samsung.settings.ReportDiagnosticinfo` |
| Samsung's customization service | whether its app, `com.samsung.android.rubin.app`, is turned off; its switch is not told | `com.samsung.android.rubin.CS_SETTINGS`, or the page about the app while it is turned off (`com.samsung.settings.PERSONALIZATION_SERVICES_SETTINGS` is Android's own service) |
| Google's location accuracy | whether the network's location provider is on | `com.google.android.gms.location.settings.LOCATION_ACCURACY` |
| Wi-Fi and Bluetooth scanning | global `wifi_scan_always_enabled`, `ble_scan_always_enabled` | `android.settings.LOCATION_SCANNING_SETTINGS` |
| Backup | secure `backup_enabled` | `com.android.settings.action.ACCOUNTS_AND_BACKUP_SETTINGS` |
| Private DNS | global `private_dns_mode`, `private_dns_specifier` | `com.samsung.android.settings.MORE_CONNECTION_SETTINGS`, `android.settings.WIRELESS_SETTINGS` (its dialog has no page) |

On the S24 (One UI 9, 2026-12-30) the page showed what adb read there, Samsung's values among them,
and every page was opened; no switch was moved. The customization service is turned off on it, so
its own page was not seen.

- [x] The check on Google's Android
- [x] The check on the S24: whether an app may read Samsung's values, and whether each page is the right one
- [ ] Smart suggestions and Samsung Cloud, which it does not list yet
- [ ] Offering to disable the app a kpui app has replaced, and the guide to removing system apps
- [ ] The firewall, or the decision to leave it to NetGuard and RethinkDNS

**X6 · Complete on phones without Google's services.** On /e/OS, LineageOS (without GApps) and
GrapheneOS (without sandboxed Play) every kpui app works fully: no crash when Play Services are
missing, push through UnifiedPush, location from the system (no fused location provider), maps,
contacts and calendar from X4's choices. The F-Droid builds (X1) are the ones tested. A page in
the docs lists which phones can run such a system: Pixels and many older or mid-range phones
can; recent Samsung phones mostly cannot, since their bootloaders are locked in many regions
and unlocking trips Knox for good, so on them X5 is as far as it goes. Checked on an emulator
image without Google APIs and, when one is at hand, a real phone with /e/OS or GrapheneOS.

What a reading of the code found (2026-12-27, no phone was tried): nothing stands in the way on
GrapheneOS, /e/OS (Fairphone), ShiftOS-L or Volla OS. No app calls a Google library, `<queries>`
is set without `QUERY_ALL_PACKAGES`, no code is loaded at run time, and the framework and the
released apps carry no native code. Left, each small unless it says otherwise:

- [ ] The check on a phone: GrapheneOS with memory tagging (MTE) on, and /e/OS. Launcher,
  keyboard, clock, notes, weather, photos; navigation by gestures; an app ended in the
  background.
- [ ] Storage Scopes and Contact Scopes: an app believes it has the permission and sees only
  what the user picked, so Files, the database viewer and Contacts look empty. They say so and
  offer the system's picker.
- [ ] Weather's location: `WeatherActivity` asks one source and waits; when the network's
  location gives nothing, it goes on to GPS.
- [ ] Notification access: after the system disconnects `BadgeListener` or
  `ChatNotificationListener`, they ask for it again (`requestRebind`).
- [ ] State after the process ended: find with "Don't keep activities" what is really lost in the
  activities that register no `keepState`, and keep it (small to medium).
- [ ] The messenger's native libraries (SQLCipher and vodozemac, with C4) under MTE and
  hardened_malloc. The apps that are released one by one stay without native code.
- [ ] Android's private space in the launcher, which people on these systems use (medium).

## Performance expectations

- **Kotlin/Native's GC** is a concurrent mark & sweep collector that is neither generational
  nor compacting ([Kotlin docs](https://kotlinlang.org/docs/native-memory-manager.html)). The
  JVM allocates with bump pointers and collects short-lived objects almost for free in its young
  generation.
- **kpui's original frame model** allocated and discarded the whole element tree, its layout
  nodes and its draw ops every frame. That is the workload where Kotlin/Native is weakest: community
  reports put allocation-heavy code at 2–10× slower than the JVM, with unclear methodology
  ([Slack](https://slack-chats.kotlinlang.org/t/32673186/it-s-been-a-few-years-since-i-was-following-kotlin-native-su),
  [forum](https://discuss.kotlinlang.org/t/why-is-kotlin-native-much-slower-than-jvm/10226/21)).
  GPUI avoids the problem in Rust with per-frame arenas and cached views. Since M1 and M2 a
  steady frame allocates kilobytes instead of megabytes; a view whose state changes and a
  first frame still build everything they show.
- **Consequence.** Without M1 and M2, a native build would likely be slower per frame than the
  JVM build. With them, native should win on cold start and base memory and be on par per frame.
  M9 confirmed it: on par or faster in three scenarios, 1.12× in the one that walks 10 000 kept
  views, and first frames are faster despite slower allocation ([PERFORMANCE.md](PERFORMANCE.md)).
- **The GPU renderer** mainly saves CPU time per draw call. Skiko already renders on the GPU and
  Skia caches glyphs, so the gain is largest for text-heavy views (editors) and small for typical
  forms.

## Prior art and related projects

| Project | Relevance | Status (2026-11) |
| --- | --- | --- |
| [GPUI](https://github.com/zed-industries/zed/tree/main/crates/gpui) | The model kpui follows: entities, per-frame elements, own GPU renderer, view caching | Active, part of Zed |
| [gpui-component](https://github.com/longbridge/gpui-component) | Component set on GPUI with AccessKit; reference for component scope and accessibility | Active, ~20k stars |
| [Guppy](https://preview.hex.pm/preview/guppy/0.1.0) | Elixir front end rendering through GPUI via native bindings; shows the "bind instead of port" option | Early (0.1/0.2) |
| [Skiko](https://github.com/JetBrains/skiko) | Current desktop renderer; Kotlin/Native only on macOS officially | Active (JetBrains) |
| [compose-native](https://github.com/brahmkshatriya/compose-native) | Compose fork on Kotlin/Native for Linux, Windows and macOS; overlaps with M6's goal | Active but young (~3 months, 1.13.0-beta01) |
| [KMP roadmap, Aug 2025](https://blog.jetbrains.com/kotlin/2025/08/kmp-roadmap-aug-2025/) | No official plan for Compose Desktop on Kotlin/Native | – |
| [wgpu4k](https://github.com/wgpu4k/wgpu4k) | WebGPU bindings for KMP; candidate for M5 | Beta 0.1.1, K/N desktop in progress |
| [harfbuzzjs](https://github.com/harfbuzz/harfbuzzjs) | HarfBuzz compiled to WebAssembly; M10's shaper in `kpui-web` | Active |
| [Compose Multiplatform for Web](https://www.jetbrains.com/compose-multiplatform/) | Kotlin/Wasm UI drawn with Skiko's WebAssembly build; the other way M10 could go | Active (JetBrains) |
| [AccessKit](https://github.com/AccessKit/accesskit) | Cross-platform accessibility with a C API; candidate for M8 | Active |
| [Taffy](https://github.com/DioxusLabs/taffy) | Layout engine used by GPUI; reference for the layout track | Active |
