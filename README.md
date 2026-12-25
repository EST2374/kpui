# kpui

A UI framework for Kotlin that brings the architecture of [GPUI](https://www.gpui.rs/) (the
framework behind the Zed editor) to Kotlin Multiplatform, with a syntax as light as Jetpack
Compose. One code base runs on the desktop (Linux, Windows, macOS) and on Android, including
plain Android projects that do not use Kotlin Multiplatform.

Project site: [est2374.github.io/kpui](https://est2374.github.io/kpui/), with
[guides](https://est2374.github.io/kpui/docs/), the [API reference](https://est2374.github.io/kpui/api/) and
the [example apps to try in the browser](https://est2374.github.io/kpui/try/).

| Desktop, light | Desktop, dark | Android |
| --- | --- | --- |
| ![Gallery on desktop, light theme](docs/images/gallery-light.png) | ![Gallery on desktop, dark theme](docs/images/gallery-dark.png) | ![Gallery on Android](docs/images/android-dark.png) |

All three show the same `GalleryView` from `examples/gallery`.

## A first view

```kotlin
import dev.kpui.*                          // the whole DSL: core and components

class Counter : View() {
    private var count by state(0)          // assigning it redraws

    override fun render() = surface {      // themed root; plain `div { }` works too
        col(); center(); gap(12.px)

        text("Count: $count") { size(20.px) }

        button("+1", ButtonVariant.Primary) {
            onClick { count++ }
        }
    }
}
```

The same view in the chained style of GPUI. Every call returns the element, children are added
with `child(...)`, and a whole number is that many steps of the theme's spacing unit (4 px):

```kotlin
override fun render() = surface().col().center().gap(3)
    .child(text("Count: $count").size(20.px))
    .child(button("+1", ButtonVariant.Primary).onClick { count++ })
```

Both forms make the same elements and can be mixed, a chain inside a block included.

Desktop:

```kotlin
fun main() = application {
    window(title = "Counter", width = 360, height = 240) { Counter() }
}
```

Windows draw with Skia. With `kpui-wgpu` on the class path (Java 22 or later) and
`KPUI_RENDERER=gpu` they draw with WebGPU instead; for now on Linux (X11 or XWayland) and
Windows, see [the roadmap](docs/ROADMAP.md) (M5, and M5b for macOS).
Windows follow the screen's scale, on Wayland desktops too, where AWT runs under XWayland;
`KPUI_SCALE=1.5` sets one by hand.

Android, in any `Activity`:

```kotlin
override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setKpuiContent { Counter() }
}
```

## What is in the box

**Elements** (`kpui-core`): `div`, `text`, `img`, `icon` (SVG path data), `canvas` (custom
drawing), `uniformList` and `list` (virtualised, with one row height or rows of any height,
tested with 100,000 rows), `textInput`.

**Styling**, Tailwind-like, as calls inside the block or chained: flexbox (`flex`, `row`, `col`,
`wrap`, `gap`, `grow`, `flex1`, `itemsCenter`, `justifyBetween`, ...), sizes in `px` and
`percent` or in steps of a spacing scale (`p(4)` is 16 px, `p(16.px)` too), padding and margin,
`absolute` positioning, backgrounds and gradients, borders, rounded corners, shadows, opacity,
scrolling, inherited text styles, and state styles:

```kotlin
div {
    p(12.px); rounded(8.px); bg(theme.palette.surface)
    hover { bg(theme.palette.surfaceHover) }
    active { bg(theme.palette.surfacePressed) }
    animate(if (open) 1f else 0f) { t -> opacity(t) }
}
```

**State**, a hybrid of GPUI and Compose: `Entity` for models, `View` for entities that render,
`var x by state(...)` for fields that redraw on assignment, `observe`/`subscribe`/`emit` between
entities, and `launch { }` for coroutines tied to an entity. A change renders only the views
that depend on it; the others are reused from the last frame. A parent hands data to child
views with `child(item.id, ::Row) { it.item = item }`, and `Kpui.staleReadCheck` reports a
`render` that read anything but state. `windowSizeClass()` (compact, medium, expanded) and
`windowSize()` are state too: a view that reads them renders again on a resize, others do not.

**Input**: mouse, touch (taps, drag scrolling with fling), wheel, keyboard focus with Tab
traversal (scrolled into view, rings only for keyboard focus), typed actions with key contexts
and rebindable keymaps (`onAction<Save> { }`, `"ctrl-k ctrl-s"` sequences, as in GPUI),
shortcuts such as `onKey("escape") { }`, text entry with selection and clipboard, and the Android soft keyboard,
which keeps the focused field in view. On Android, text follows the system's font size.

**Components** (`kpui-components`): `button`, `checkbox`, `radio`, `switch`, `slider`,
`textField`, `progressBar`, `card`, `divider`, `heading`, `caption`, `surface`, and on popovers,
which are drawn above the page and placed against their anchor: `menu`, `contextMenu`,
`menuBar`, `commandPalette`, `tooltip`, `dialog` and `sheet`. Menu entries can be actions
(`action(Save)`): greyed out where nothing handles them, with their key from the keymap.
They tell screen readers what they are; on Android TalkBack reads and operates them
([docs/ACCESSIBILITY.md](docs/ACCESSIBILITY.md)).

## Theming, the Qt way

The components come with a neutral base look in light and dark that follows the system. You
change it in three layers, each overriding the one before:

```kotlin
// 1. Palette and metrics: recolour and resize everything.
val brand = Theme.light().withAccent(rgb(0x7C3AED))

// 2. Style rules per component, like a Qt style sheet.
ThemeManager.light = brand.styled {
    button { roundedFull() }
    button(ButtonVariant.Primary) { shadowMd() }
    rule("card") { rounded(18.px) }
}

// 3. A single instance: every component takes a block with the full styling API.
button("Delete", ButtonVariant.Danger) { w(200.px); onClick { remove() } }
```

`ThemeManager.mode` switches between `System`, `Light` and `Dark` at runtime. A window can
have themes of its own (`window.themes = Themes(light = brand)`), and so can part of one:

```kotlin
themed(Theme.dark()) { bg(theme.palette.window); button("Run") { } }   // a dark panel in a light window
```

## How it relates to GPUI

| GPUI | kpui |
| --- | --- |
| `Entity<T>`, `cx.new`, `cx.notify()` | `Entity` subclasses; `state` properties notify for you |
| `impl Render for T` | `class T : View()` with `render()` |
| `div().flex().gap_2().child(...)` | `div().flex().gap(2).child(...)`, or as a block: `div { flex(); gap(2); ... }` |
| `.hover(\|s\| ...)`, `.active(...)` | `hover { }`, `active { }`, `focus { }` |
| `.id("x")` and element state | `id("x")` and `ElementState` |
| `uniform_list`, `list`, `canvas`, `svg`, `img` | `uniformList`, `list`, `canvas`, `icon`, `img` |
| `Scene` and platform renderers | `Scene` and `SceneRenderer` (Skia on desktop, `android.graphics` on Android) |
| Taffy | an own flexbox engine in `Layout.kt` |

Like GPUI, kpui keeps state in entities, rebuilds the elements of a view when it changes and
reuses unchanged views as a whole, and it draws through a display list, so a GPU renderer of its
own can replace Skia without touching elements. That renderer exists, on WebGPU and for now on
Linux (`kpui-gpu`, `kpui-wgpu`). The libraries compile for Kotlin/Native, and on Linux the
gallery runs as a native program in an SDL3 window drawn with WebGPU (`kpui-native`,
`examples/native`); see [docs/ROADMAP.md](docs/ROADMAP.md). Where GPUI's own repository answers
kpui's open items is collected in [docs/GPUI-REFERENCE.md](docs/GPUI-REFERENCE.md).

## When kpui, when Compose

Measured against Compose Desktop drawing the same views off-screen, on the same JVM and with the
same Skia rasteriser ([docs/PERFORMANCE.md](docs/PERFORMANCE.md#kpui-against-compose)):

| Scenario | kpui | Compose |
| --- | ---: | ---: |
| Scroll 10 000 rows that are all in the tree | 5.1 ms | 188 ms |
| Scroll the same rows in a virtualised list (latency) | 1.2 ms | 3.6 ms |
| First frame of a new window with a virtualised list | 3.2 ms | 48 ms |
| Scroll an editor of 200 × 120 characters | 39 ms | 40 ms |
| Bytes allocated per scrolled editor frame | 44 kB | 13 kB |

**Take kpui** for text- and data-heavy desktop tools (editors, log viewers, database clients),
for large trees that are not a lazy list, where kpui keeps what did not change, for a native
desktop program without a JVM (Linux today), and when you want rendering you can reason about:
`render` runs when a view's state changed, never for hover or scrolling.

**Take Compose** for forms and business apps, for iOS and the web, and whenever you need what
its ecosystem brings: Material, navigation, accessibility, tooling, libraries and a team that
already knows it. With lazy lists and ordinary screens it is close to kpui in speed, and kpui is
young: at version 0.1, screen readers checked on Android and Linux only, no macOS or Windows native windows.

## Building and running

Requirements: JDK 25 (the desktop example, the benchmarks and `kpui-wgpu` build with it; the
libraries target Java 17) and, for the Android targets, the Android SDK (`ANDROID_HOME` or
`local.properties` with `sdk.dir`). `verify` also needs the native packages and the headless
Chrome listed in [AGENTS.md](AGENTS.md).

```bash
./gradlew :examples:desktop:run                # the gallery in a window
./gradlew :examples:desktop:screenshots        # the gallery as PNGs in screenshots/, no window
./gradlew :examples:android:assembleDebug      # the gallery as an APK
./gradlew verify                               # tests + screenshots + Android build, as in CI
./gradlew :benchmarks:run                      # frame-cost benchmarks, see benchmarks/README.md
./gradlew :benchmarks:runNative                # the same on Kotlin/Native, see docs/PERFORMANCE.md
```

## Using it in your project

kpui is on Maven Central (see [CHANGELOG.md](CHANGELOG.md) for what each release brought). A
build depends on it like this:

```kotlin
// build.gradle.kts of a Kotlin Multiplatform or Kotlin/JVM module
dependencies {
    implementation("io.github.est2374:kpui-components:0.1.0")   // brings kpui-core along
    // A desktop JVM app also needs Skia's native part for the machine it runs on:
    implementation("org.jetbrains.skiko:skiko-awt-runtime-linux-x64:0.150.2")  // or -macos-arm64, -windows-x64, ...
}
```

`kpui-core` and `kpui-components` cover the JVM desktop, Android (API 24+) and Kotlin/Native on
Linux, macOS and Windows. `kpui-gpu`, `kpui-wgpu` and `kpui-native` are experimental and run on
Linux, `kpui-wgpu` also on Windows when built there. What is stable and what is not:
[docs/STABILITY.md](docs/STABILITY.md); how releases are
made: [docs/RELEASING.md](docs/RELEASING.md).

## Project layout

```
kpui-core/         framework: elements, layout, state, input, scene; desktop and Android backends
kpui-components/   theme system and component set
kpui-gpu/          the GPU renderer: batching, glyph atlas, shaders and their CPU reference
kpui-wgpu/         its WebGPU backend (wgpu-native through Java's FFM, Java 22+)
kpui-native/       Kotlin/Native on Linux: text, SDL3 windows, the WebGPU renderer
kpui-web/          the browser (Kotlin/Wasm): fonts, HarfBuzz shaping, glyphs drawn in Kotlin,
                   a canvas host and the WebGPU renderer
benchmarks/        frame-cost benchmarks for the roadmap's performance work
examples/          gallery (shared), example apps (launcher, phone, messages, notes, files, weather,
                   ...), the code editor, and the desktop, Android, native and web hosts
docs/              ARCHITECTURE.md, ROADMAP.md, PERFORMANCE.md, ASSESSMENT.md, STABILITY.md, ...
site/              the project site and its guides, published to GitHub Pages with docs/images
                   and the API reference that Dokka makes
```

Contributors and coding agents start with [AGENTS.md](AGENTS.md); the internals are described in
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), planned work in [docs/ROADMAP.md](docs/ROADMAP.md),
and where kpui stands against Compose and GPUI in [docs/ASSESSMENT.md](docs/ASSESSMENT.md).

## Status

Version 0.1, an early but working foundation. Verified so far: the test suites, headless
rendering on Linux, and the gallery on an Android emulator and a phone (rendering, taps, text entry with
the soft keyboard, drag scrolling, theme switching). Not there yet:

- layouts mirrored for right-to-left languages (right-to-left text itself is shaped,
  selected and edited)
- blurred shadows on Android below API 28 (they render with hard edges)
- iOS; Safari (unchecked; browsers without WebGPU draw with WebGL 2); screen readers on
  Windows and macOS (Android has TalkBack, Linux AT-SPI)

The long-term goal and end-to-end test is a code editor with the workflow of an IntelliJ-like
IDE, built entirely on kpui, on the desktop and on Android phones; see the editor track in
[docs/ROADMAP.md](docs/ROADMAP.md).

## How AI is used

AI coding agents help to build kpui, mainly with the implementation, the tests and the
documentation. The overview stays with the developer: what is built, how it is designed, what
comes first and what is merged are decided by a person, not by an AI. Single commits do not name
the tools; this section does it for the whole project.

## Contributing and licence

Contributions are welcome; [CONTRIBUTING.md](CONTRIBUTING.md) says how, and
[SECURITY.md](SECURITY.md) how to report a vulnerability privately.

kpui is licensed under the [Apache License, Version 2.0](LICENSE). Unless you state otherwise,
any contribution you submit for inclusion in kpui is licensed under the same terms, without
additional conditions.

The example keyboard's word lists (`examples/keyboard-android/src/main/assets/keyboard/`) are
made from the Android Open Source Project's LatinIME dictionaries, also under the Apache License
2.0, and its list of emoji from emojibase-data (MIT License) with the names of Unicode CLDR
(Unicode License v3); their `NOTICE.txt` says where they come from and how they were changed.
