# Assessment (2026-11)

An honest look at where kpui stands against what it set out to be: the ergonomics of Jetpack
Compose with the architecture and performance of GPUI. It was written after reading the
architecture, the roadmap, the performance numbers, the feedback from building the example apps
(`examples/apps/FEEDBACK.md`) and the core code. Its recommendations are planned as milestones in
[ROADMAP.md](ROADMAP.md) (tracks A, V, D and P, and the priority list under "What comes next").

Update this document when the picture changes substantially, not for every milestone; the
roadmap's status table is the place for that.

> **Since then (2026-12-24).** Everything below describes 2026-11. What changed after it:
>
> - The P0 and P1 groups it recommended have landed: the Compose twin and input latency (P1),
>   typed actions, menus and the command palette (A1, A2), popovers (I3), skipping unchanged
>   child views and lists with rows of any height (V1, V2), and D1 to D6.
> - 0.1.0 is on Maven Central (P2).
> - Screen readers read kpui on Android and on Linux, native and on the JVM; the browser builds a
>   tree for them that none has read yet (M8).
> - The browser is a platform of its own, with WebGPU, and WebGL 2 where there is none; the
>   gallery and the example apps run on the project's site (M10). WebGPU also draws JVM windows on
>   Windows (M5b).
> - Text areas, touch gestures, input methods, CSS grids, a navigation library and most of the
>   component set exist (I1, I4, M7, L1, "What comes next", 5).
> - Still true: no iOS, macOS without the GPU renderer and native windows, no previews or other
>   tooling as Compose has them, and one maintainer.

**In one paragraph.** kpui already carries GPUI's architecture into Kotlin, and its performance
claims are measured rather than assumed. What is missing is less engine than product: the
building blocks an editor needs (typed actions, popovers, lists of rows of different heights), the
breadth of platforms (the GPU renderer runs on Linux only, there is no accessibility) and the
comfort Compose developers take for granted (reactive props, tooling, test helpers).

## 1. What already matches the vision

**Rendering and performance (the GPUI side).**

- **GPUI's three layers.** Long-lived `Entity`/`View`, a short-lived element tree, and a flat
  `Scene` of operations in arrays (a byte for the kind, floats for geometry, ints for colours, no
  object per operation). No other Kotlin UI framework is this close to GPUI.
- **Hybrid immediate and retained.** `render()` builds fresh elements, but an unchanged view keeps
  its elements, layout, draw operations and hitboxes. Hover, scrolling and focus lay out and paint
  again without `render`. That is GPUI's core idea.
- **A real GPU pipeline.** Instances, clips per instance (so clips never end a batch), a glyph
  atlas, paths as masks, shadows as distance fields. The gallery's 192 operations become 26 draw
  calls; the 19 000 glyphs of the editor benchmark, two. A CPU reference renderer holds the
  pixels against Skia's.
- **No GC pauses in steady frames, and that is guarded.** Steady frames allocate a few kilobytes;
  on Kotlin/Native they never collect. `BenchmarksTest.steadyFramesAllocateLittle` keeps it so.
  An unchanged window draws no frame at all.
- **Kotlin/Native as a differentiator.** The native gallery starts in 198 ms with 97 MB against
  1.1 s and 211 MB on the JVM, and costs about the same per frame (0.65× to 1.12× the JVM with
  WebGPU). Compose has no official native desktop.
- **Text fit for an editor.** Shaping with HarfBuzz and ICU, lines and carets in common code,
  carets that know their side in bidirectional text, input methods that compose in place on the
  desktop. This is the hardest part of any UI framework, and it is done well.

**State and developer experience (the Compose side).**

- `var x by state(0)` with automatic tracking of reads feels like Compose's snapshot state,
  without a compiler plugin, slot table or `remember`. A Compose developer understands it in five
  minutes.
- The Tailwind-like DSL is guessable; both example apps compiled almost at the first try.

## 2. Where kpui solves real pain, and where it adds friction

**Real advantages over Compose.**

| Pain in Compose | kpui |
| --- | --- |
| Recomposition traps, stability inference, `derivedStateOf` | The unit is the view, and the rule is simple: `render` depends on `state` only. Predictable and explainable. |
| Hover and scrolling cause recomposition | They cause layout and paint, never `render`. |
| Custom drawing through Skia's canvas | Own pipeline; paths are cached as masks in the atlas. |
| JVM start-up and memory on the desktop | A 3 MB native program that starts in about 200 ms. |

**Friction that would put Kotlin and Compose developers off.**

1. **Props are not reactive.** `ChatView(model, compact)` takes its inputs in the constructor;
   when they change, nothing notices. In Compose "a parameter changed, so it updates" is the
   basic model. In kpui one has to know that props belong in `state` or need a `notify()`. This
   is the largest silent trap: a `render` that reads anything else goes stale without an error.
2. **Window size and theme.** `render` cannot read the window's size, and the theme is global to
   the process. Responsive layouts and several apps in one process need workarounds.
3. **No typed actions.** `onKey("ctrl-s") { }` is a string on a `Div`. GPUI's actions, key
   contexts and keymap dispatch are what an editor is built on: command palette, rebindable
   shortcuts, menus, tests that dispatch actions instead of keys. This is the clearest gap
   against GPUI.
4. **Imports.** `ChatView.kt` has about 55 imports, one per styling function, since each is a
   top-level extension. Tolerable with an IDE, noise for readers and agents.
5. **Two notations.** Blocks and chains can be mixed, with the rule that an element is moved when
   it already has a parent. Documented, but one more concept. `center()` without `row()` doing
   nothing came up eleven times in the example apps.
6. **No tooling.** No preview, no hot reload, no inspector (element tree, layout boxes, why a view
   rendered), no lookup of elements in tests (they click `click(30f, 30f)`). This is what
   Compose developers judge a framework by.
7. **Missing basics.** No accessibility (M8); no popovers or tooltips, since there is no deferred
   painting (I3), and so no completion, context menus or dropdowns; no grid layout; no
   multi-line input; no navigation; input methods on Android are emulated.
8. **Platforms and FFI.** The GPU pipeline runs on Linux only, and on the JVM only under X11 with
   `--add-opens` into AWT's internals, which is fragile. macOS (M5b) is deferred, yet it is the
   main platform of the developer-tools audience. Android draws with `android.graphics`.
9. **Cost of many views.** A container walks all its child views, changed or not: in
   `smallChange` one changed row costs 4 to 6 ms because of 10 000 kept neighbours, too much for
   120 Hz (8.3 ms per frame). `uniformList` needs a fixed row height; chats and wrapped code need
   rows of different heights, as GPUI's `list` allows.

## 3. Positioning

**Realistic:** kpui will not replace Compose, Flutter or React Native for forms and business
apps. The ecosystem wins there (navigation, Material, tooling, libraries), and kpui should not
try.

**A credible niche**, in the order the code base already supports it:

1. **Text- and data-heavy desktop tools**: editors, log viewers, database clients, developer
   tools. The text stack, the atlas and view caching fit exactly; track E, the editor, is the
   right showcase.
2. **Native Kotlin desktop programs with a Rust or C core.** cinterop calls a C ABI (Rust through
   `cbindgen` or uniffi) directly, without JNI and without a JVM. Nobody else offers "GPUI's
   architecture, in Kotlin, and your Rust core stays".
3. **Dashboards, audio, video, CAD**: possible, but only with macOS and Windows, accessibility and
   a canvas API that draws changing paths without a new mask per frame.

**The credibility problem.** The central claim, faster than Compose, is not measured: M0's
Compose twin is still open. Until it is, positioning is an assertion. And kpui is not published
to Maven, so nobody can try it. *(Since measured, P1: slower in no scenario off-screen, far ahead
in large trees, ahead with lazy lists, a tie in the editor; see PERFORMANCE.md.)*

## 4. Recommendations, by priority

The roadmap turns each into a milestone; the ids in brackets point there.

**P0: credibility and the editor's foundation**

1. The Compose twin of the benchmarks, plus input-to-pixel latency, and a page "when kpui, when
   Compose" (P1).
2. Typed actions and key contexts after GPUI's model (A1), menus and the command palette on top
   (A2).
3. Deferred painting and popovers (I3), and a virtualised list with rows of any height that can
   stick to its end (V2).
4. Skipping kept child views that did not change (V1), so that an update costs what changed.

**P1: Compose's comfort without Compose's runtime**

5. Reactive props, and a debug check that finds stale reads in `render` (D1).
6. The window's size as state, themes per window or subtree (D2, D3).
7. Finding elements in tests, a virtual clock for coroutines (D4).
8. An inspector overlay as the first tool (D5); it pays more than a preview, which would need
   compiler integration.
9. One import for the DSL, and `center()` that makes a block a flex container (D6).

**P2: platforms before more polish on Linux**

10. The GPU renderer on macOS and Windows (M5b), brought forward.
11. Accessibility (M8), at least AccessKit natively and `AccessibilityNodeProvider` on Android.
12. Publishing to Maven with versions and a stated stability promise for `kpui-core` (P2).

**Not to do:** chase parity with Compose's components or Material, invent navigation before an
app needs it, or start more renderer back ends while macOS is missing.
