# Working on kpui

kpui is a Kotlin Multiplatform UI framework modelled on [GPUI](https://www.gpui.rs/), the
framework behind the Zed editor, with the ergonomics of Jetpack Compose. It targets the desktop
(JVM via Skiko, and Kotlin/Native with SDL3 and WebGPU on Linux) and Android (via
`android.graphics`), is also usable from plain Android projects, and is on its way into the
browser (Kotlin/Wasm, M10). This file is the shared briefing for every coding agent and for
new contributors.

## Commands

| Goal | Command |
| --- | --- |
| Everything CI runs | `./gradlew verify` |
| Core tests (layout, input, entities) | `./gradlew :kpui-core:desktopTest` |
| The same common tests on Kotlin/Native | `./gradlew :kpui-core:linuxX64Test :kpui-gpu:linuxX64Test` |
| The same common tests in a headless Chrome (Kotlin/Wasm) | `./gradlew :kpui-core:wasmJsBrowserTest :kpui-gpu:wasmJsBrowserTest` |
| Text in the browser, the browser host, and the gallery on the CPU and with WebGPU against the screenshots (pictures in `kpui-web/build/web-gallery/`) | `./gradlew :kpui-web:wasmJsBrowserTest` |
| Serve the web gallery (WebGPU; `?cpu` draws on the CPU) | `./gradlew :examples:web:wasmJsBrowserDevelopmentRun` |
| Native text, the SDL host and the gallery against the screenshots (pictures in `kpui-native/build/native-gallery/`) | `./gradlew :kpui-native:linuxX64Test` |
| Run the native gallery (an SDL3 window drawn with WebGPU, no JVM) | `./gradlew :examples:native:runReleaseExecutableLinuxX64` |
| What a native gallery frame costs, on the CPU and with WebGPU | `./gradlew :examples:native:runReleaseExecutableLinuxX64 -PrunArgs=--bench` |
| Pack the native gallery into `examples/native/build/dist/` | `./gradlew :examples:native:linuxTarball` |
| Component tests (real Skia text) | `./gradlew :kpui-components:desktopTest` |
| GPU pipelines against Skia (pictures in `kpui-gpu/build/pipelines/`) | `./gradlew :kpui-gpu:desktopTest` |
| WebGPU backend against the CPU reference (downloads wgpu-native) | `./gradlew :kpui-wgpu:test` |
| One test class | `./gradlew :kpui-core:desktopTest --tests 'dev.kpui.LayoutTest'` |
| Render the gallery to PNGs in `screenshots/` | `./gradlew :examples:desktop:screenshots` |
| Run the desktop gallery (opens a window) | `./gradlew :examples:desktop:run` |
| The same, drawn with WebGPU (Linux) | `KPUI_RENDERER=gpu ./gradlew :examples:desktop:run` |
| Run the example chat, music player or launcher | `./gradlew :examples:desktop:runChat` / `runMusic` / `runLauncher` |
| Tests of the example apps | `./gradlew :examples:apps:desktopTest` |
| Build the Android gallery APK | `./gradlew :examples:android:assembleDebug` |
| API reference with Dokka (HTML in `build/dokka/html/`, published under `/api/` on the site) | `./gradlew :dokkaGenerate` |
| Frame benchmarks (under half a minute, JSON in `benchmarks/build/results/`) | `./gradlew :benchmarks:run` |
| The same scenarios in Compose Desktop, beside kpui's (results in `benchmarks/build/results/compose/`) | `./gradlew :benchmarks:run :benchmarks:compose:run` |
| The same, replayed with WebGPU (results in `benchmarks/build/results/gpu/`) | `KPUI_RENDERER=gpu ./gradlew :benchmarks:run` |
| The same scenarios on Kotlin/Native with WebGPU (results in `benchmarks/build/results/native/`) | `./gradlew :benchmarks:runNative` |
| Compile only | `./gradlew :kpui-core:compileKotlinDesktop :kpui-core:compileAndroidMain` |
| Write the public API dumps after a deliberate API change (`verify` checks them) | `./gradlew updateKotlinAbi` |
| What a release would publish, into `build/repo` | `./gradlew publishAllPublicationsToBuildRepository` |

There is no system Gradle; always use `./gradlew`. Android needs `local.properties` with
`sdk.dir=...` or `ANDROID_HOME`.

## Layout of the repository

```
kpui-core/         the framework
  commonMain/      everything platform-independent (most of the code)
  desktopMain/     Skia fonts, shaper + renderer, AWT window, HeadlessWindow -> package dev.kpui.desktop
  androidMain/     fonts + shaper (API 31+), StaticLayout text below, Canvas renderer, KpuiView
                                                                         -> package dev.kpui.android
  desktopNativeMain/  what the Kotlin/Native targets (Linux, Windows, macOS) share (M6)
  wasmJsMain/      the browser's dispatcher and image-decoder hook (M10)
  commonTest/      LayoutTest, WindowTest (use a fake text system and host), ShapedTextTest
  desktopTest/     SkiaTextTest (text against Skia's paragraphs, in numbers and pixels)
kpui-components/   Theme/Palette/StyleSheet and the component set (button, slider, ...), package dev.kpui
kpui-gpu/          the GPU renderer (M5): batching, glyph atlas, CPU reference, shaders
kpui-native/       Kotlin/Native on Linux: text (FreeType, HarfBuzz, fontconfig, ICU), SDL3 host, WebGPU renderer (M6)
kpui-web/          the browser (M10): fonts, HarfBuzz shaping, glyphs hinted and drawn in Kotlin as FreeType does,
                   the canvas host (BrowserWindow) and the WebGPU renderer
kpui-wgpu/         its WebGPU backend: wgpu-native through Java's FFM (JDK 25 builds it, runs on 22+)
benchmarks/        frame-cost scenarios and their runner, JVM and native (see benchmarks/README.md)
  compose/         the same scenarios in Compose Desktop, for comparison; the only module with Compose
examples/gallery/  shared demo view (KMP)
examples/apps/     a chat app, a music player and a home-screen launcher (KMP; FEEDBACK.md)
examples/desktop/  JVM app + the `screenshots` task
examples/android/  plain Android app (no KMP plugin) hosting the gallery, the chat, the music player
                   and the launcher
examples/native/   the gallery as a Kotlin/Native program (Linux, SDL3)
examples/web/      the gallery as a web page (Kotlin/Wasm, WebGPU)
docs/              ARCHITECTURE.md, ROADMAP.md, LAUNCHER-ROADMAP.md, MESSENGER-ROADMAP.md,
                   PERFORMANCE.md, ASSESSMENT.md, ACCESSIBILITY.md, STABILITY.md, RELEASING.md,
                   api/ (module pages for Dokka), README images
site/              the project site (static HTML); .github/workflows/pages.yml publishes it with docs/images
```

Read `docs/ARCHITECTURE.md` before changing the frame pipeline, layout or input dispatch. Larger
work (view caching, GPU renderer, Kotlin/Native, IME, accessibility) is broken into milestones in
`docs/ROADMAP.md`; work on one milestone per branch and follow its rules section. When asked to
continue without a named milestone, take the first open item of the roadmap's "What comes next";
`docs/ASSESSMENT.md` explains why that order was chosen.

## How a frame works (the short version)

`View.render()` builds a fresh tree of `Element`s whenever the view changed (a `state`
assignment, `notify()`, or a change of an entity it read); an unchanged view is reused from its
`ViewCache`, including layout and draw operations. A view in which only something the window
knows about changed (hover, focus, scrolling, an animation, a view inside it) keeps its
elements and has them laid out and painted again, without `render`.
`Window.draw` runs `element.layout(cx)` (creates or keeps `LayoutNode`s, resolves
hover/focus/active styles), the layout engine (flexbox), and `element.paint(origin, cx)`
(writes draw operations into the `Scene`, registers hitboxes).
A platform `SceneRenderer` replays the scene. Input goes to the hitboxes of the last painted
frame. Anything that must survive a frame lives in a `View`/`Entity` or in `ElementState`,
keyed by `ElementId` (the chain of `id(...)` keys or sibling indices).

## Conventions

- **One import.** Core and components are both in the package `dev.kpui`: a view file starts
  with `import dev.kpui.*`, plus the host's package where it needs one (`dev.kpui.desktop`, ...).
- **API style.** Lambda DSL with Tailwind-like calls inside the block:
  `div { flex(); gap(8.px); text("Hi") }`. Styling functions are extensions on `Styled` in
  `Styled.kt`; add new ones there so they work on elements, in `hover { }` and in theme rules.
- **Everything chains.** The same tree can be written as `div().flex().gap(8.px).child(text("Hi"))`.
  So a styling function is `fun <S : Styled> S.name(...): S`, a function of an element returns
  the element, and a builder comes twice: plain (`fun name(...)`, makes the element) and on
  `ParentElement` (adds it with `add(...)`). See "Blocks and chains" in `docs/ARCHITECTURE.md`.
  Whole numbers (`gap(2)`) are steps of `theme.metrics.spacingUnit`; those overloads are in
  `kpui-components/Spacing.kt`.
- **State.** `var x by state(0)` inside an `Entity`/`View`; assignment redraws the views that
  depend on it. Never require callers to invalidate manually. Inputs are controlled (`value` +
  `onChange`). Everything `render` reads must be a `state` property, or be followed by
  `notify()`: unchanged views are not rendered again.
- **Element state.** An element that changes its own `ElementState` (scroll offset, caret, a
  slot) calls `cx.invalidate(elementId)`, or its view keeps showing the old picture. Handlers
  take positions from the event (`event.bounds`), not from fields set while painting: a cached
  view can have moved since.
- **Elements are laid out and painted more than once.** They live until their view renders
  again. `buildLayout` and `prepare` must give the same result when nothing changed, replace
  children instead of adding to them, and return `keptNode` when it still fits.
- **Hot paths do not allocate.** What runs per element or per child in every frame (layout,
  paint of `Text`, scene, hitboxes) passes floats and writes into kept arrays; no `Float?`,
  `Rect` or lambda per item there. `BenchmarksTest.steadyFramesAllocateLittle` guards it.
- **Events.** A handler consumes its event unless it calls `event.propagate()`.
- **`@KpuiDsl` scoping.** Inside a nested builder lambda you cannot implicitly reach an outer
  DSL receiver. In framework code, build elements into a local (`val box = Div(); box.apply { }`)
  and copy outer values into locals first.
- **Platform code stays thin.** If logic can live in `commonMain`, it must. Platform source sets
  only translate: text shaping, drawing a `Scene`, window/input plumbing. For text that means a
  platform finds fonts (`FontSystem`) and turns characters into glyphs (`TextShaper`); lines,
  carets and everything else about a layout are in `ShapedText.kt`.
- **Components** take the theme from `theme`, apply `theme.styles.apply(this, "selector")` after
  the base look and run the caller's block last, so the three layers (palette, style rules,
  instance) override in that order.
- **Guides.** The code samples of `site/docs` are compiled and run in `GuideSamplesTest`
  (kpui-components). An API change that breaks one fails there; fix the sample and the page
  together.
- **Comments** explain why, not what. KDoc on every public declaration. Code and docs in English.
- **No new dependencies** without a reason stated in the PR.
- **Public API.** The published modules keep their API in `api/`; a change to it needs
  `./gradlew updateKotlinAbi` and a line under "Unreleased" in `CHANGELOG.md`. Host and renderer
  API is `@ExperimentalKpuiApi`; see `docs/STABILITY.md`.

## Verifying a change

Tests alone are not enough for UI work. After any change that can affect pixels:

1. `./gradlew :kpui-core:desktopTest :kpui-components:desktopTest`
2. `./gradlew :examples:desktop:screenshots`, then actually look at the PNGs in `screenshots/`
   (light, dark, phone width, keyboard interaction).
3. For Android-facing changes, build the APK; when an emulator or device is available, install
   it and check with `adb exec-out screencap -p`.

Add or extend a test for every behaviour change: layout in `LayoutTest`, input/state in
`WindowTest`, components in `ComponentsTest` (drives a `HeadlessWindow`). Find what to click by
what is shown, `clickText("Send")`, `click("id")`, `find { }`, not by coordinates; give a model
that waits a `VirtualClock` (`HeadlessWindow(..., clock = VirtualClock())`) and move it with
`advance`.

## Git workflow

- Work starts from an issue: every open roadmap item has one (label `track:*`), and bugs and
  requests arrive as issues. Say in the issue that you are on it before you begin.
- Never commit to `main`. Start every task with `git switch -c <type>/<short-name>` where type
  is `feat`, `fix`, `chore`, `docs`, `refactor` or `test`.
- Commit messages follow Conventional Commits (`feat(core): add grid layout`).
- **Agents stop at local commits.** The maintainer pushes, opens pull requests and merges. Do
  not run `git push`, `gh pr create` or `gh pr merge`; finish by listing the commits and the
  commands for the maintainer to run.
- **No tool attribution.** Commits and pull request text carry the maintainer's identity only:
  no `Co-Authored-By` trailers for AI tools and no "generated with" lines.
- Pull requests go against `main` and use the template, including how the change was verified.
  A pull request names the issue it closes (`Closes #12`); when a roadmap item lands, tick its
  checkbox in `docs/ROADMAP.md` in the same pull request.
- Keep PRs focused: one concern per branch.

## Toolchain facts that are easy to get wrong

- Gradle 9.7, Kotlin 2.4, AGP 9.4. KMP library modules use the
  `com.android.kotlin.multiplatform.library` plugin and configure Android in
  `kotlin { android { } }`; there is no top-level `android { }` block in them. The Android app
  uses `com.android.application` with AGP's built-in Kotlin.
- The desktop target is `jvm("desktop")`, so source sets are `desktopMain`/`desktopTest` and the
  tasks are `compileKotlinDesktop`/`desktopTest`.
- Skiko 0.150: `org.jetbrains.skia.Path` is immutable (build with `PathBuilder`), gradients go
  through `Gradient(Gradient.Colors(...))`. Check signatures with `javap` on the jar in
  `~/.gradle/caches` instead of guessing.
- Skiko's `Shaper.shape(text, font, options, width, handler)` opens a font manager on every
  call (12 ms), and `ShapingOptions.withFontMgr` crashes the JVM. Pass the font, bidi, script
  and language iterators yourself, as `SkiaTextShaper` does (18 µs).
- `kpui-wgpu`, `benchmarks` (and its `compose` twin) and the desktop example need JDK 25 installed (Gradle finds it as
  a toolchain); their bytecode targets 22. The libraries stay on 17, so no library module may
  depend on these three, not even in its tests.
  Its bindings follow the `webgpu.h` of the pinned wgpu-native release field by field
  (`Ffi.kt`; the header is in `build/wgpu-native/`, fetched by the root project for kpui-wgpu
  and kpui-native): changing the version means comparing every struct used. Call the method
  handles with `invoke`, not `invokeExact`; a function that returns a struct takes a
  `SegmentAllocator` first.
- Kotlin/Native targets are `linuxX64` in `kpui-core`, `kpui-components`, `kpui-gpu` and the
  gallery (`kpui-native` is `linuxX64` only), plus `mingwX64`, `macosArm64`, `macosX64` only with
  `-Pkpui.allNativeTargets` (releases pass it; Windows and macOS are deferred, see M5b and M6
  part 6 in the roadmap). Their code goes in `desktopNativeMain` and must stay free of
  Linux-only APIs, since releases still compile it for Windows and macOS. The klib ABI dumps
  list the everyday targets; update them without the property. Coroutines
  that belong on the UI thread use `Kpui.uiDispatcher`, never `Dispatchers.Main`, which does
  not exist on the native desktop.
- The browser target is `wasmJs` (roadmap M10) in `kpui-core`, `kpui-components`, `kpui-gpu`
  and the gallery. Its tests run in a headless Chrome through Karma; where none is on the path
  (`google-chrome`, `chromium`), point `CHROME_BIN` at one, for example Playwright's
  (`~/.cache/ms-playwright/chromium-*/chrome-linux64/chrome`). Node.js, Yarn and Binaryen are
  fetched through the ivy repositories in `settings.gradle.kts`, since the build refuses
  repositories added by plugins.
  There `decodeImage` goes through `WebImageDecoder`, which the page's module fills.
- `kpui-web` draws glyphs itself, hinted by ports of FreeType's light auto-hinter and of its
  Adobe CFF engine (`LightHinting.kt`, `CjkHinting.kt`, `CffHinting.kt`): a change there is
  checked against FreeType's own points, not by eye. What `harfbuzzjs` returns from
  `referenceTable` is a view of HarfBuzz's memory, which the next HarfBuzz call may move: read
  it at once or keep a copy (`jsCopy`). Its tests serve the machine's fonts through
  `karma.config.d/kpui.js`, the same that the JVM's screenshots are drawn with, and start
  Chrome with `--enable-unsafe-webgpu` (SwiftShader where there is no GPU).
  Bulk data goes to JavaScript through linear memory (`WebGpu.kt`: scoped memory and
  `kotlin.wasm.unsafe.wasmMemory`), never a `js()` call per element. WebGPU's usage flags differ
  between buffers and textures (`BUFFER_*`, `TEXTURE_*`); wrap a new GPU path in `checked { }`
  in a test, since WebGPU only logs its validation errors.
- `kpui-native` links the system's FreeType, HarfBuzz, fontconfig, ICU and libpng (headers via
  `pkg-config`; on Debian/Ubuntu the `-dev` packages that CI installs). Its bindings are made
  from the headers on the build machine, so code must not depend on a field's signedness that
  changed between versions (FreeType 2.14 made outline counts unsigned): assign with `convert()`.
  ICU's functions are reached through the wrappers in `text.def`, which hide its versioned names.
- `kpui-native`'s host needs SDL3 3.4. CI builds 3.4.18 from source into `/usr/local`, without
  X11 and Wayland (`SDL_UNIX_CONSOLE_BUILD`): its tests use SDL's offscreen driver and push SDL
  events, so they need no screen. On the native desktop `decodeImage` goes through
  `NativeImageDecoder`, which `kpui-native` fills (PNG only so far).
- Native windows draw with WebGPU (wgpu-native through cinterop, `wgpu.def`); `KPUI_RENDERER=cpu`
  forces the slow CPU reference. wgpu's callbacks pass structs by value, which Kotlin/Native
  callbacks cannot take: wait for them in C, as `wgpu.def` does. Keep cinterop types out of
  `kpui-native`'s public API (they need an opt-in); make such members `internal`.
- `kpui-native` loads AccessKit (`libaccesskit.so`, screen readers through AT-SPI) with
  `dlopen`, so nothing links it and only the functions in `accesskit.def`'s C part are bound;
  a new AccessKit function goes there, with its address looked up in `kpui_ak_load`. The root
  project fetches it (`gradle/accesskit.gradle.kts`) into `build/accesskit/`, which the tests'
  and debug programs' run paths name.
- Native release programs find `libwgpu_native.so` next to themselves only (no path of the
  build machine in them); `runReleaseExecutableLinuxX64` sets `LD_LIBRARY_PATH`, debug builds
  and tests also look in `build/wgpu-native/`. A native run task is an `Exec` task without
  Gradle's `--args`; pass the program's arguments as `-PrunArgs="..."`. Both examples end after their first frame with
  `--startup` and print their memory: that is how the start-up numbers in the roadmap are made.
- Skiko needs a native runtime per OS; `gradle/skiko-runtime.gradle.kts` picks it for the
  current machine. Libraries expose only `skiko-awt`.

## Known gaps (good first tasks)

Each gap below has an issue; the smaller ones carry the labels `good first issue` and
`help wanted`.

Grid layout, baseline alignment and `margin: auto`; multi-line text input; IME composition on
Android (M7, part 2); saving view state across an
Android activity's recreation; touch gestures beyond tap and scroll, and touch text selection;
the GPU renderer's windows on macOS and Windows (M5b); iOS, and the browser beyond common code
and text (M10, parts 3 and 4); screen readers on the desktop (M8). The larger items have
milestones with designs and acceptance criteria in
`docs/ROADMAP.md` (the input gaps in its input track). The end goal that ties them together is a
code editor in the style of an IntelliJ-like IDE, built on kpui, on the desktop and on Android
phones (track E in `docs/ROADMAP.md`).
