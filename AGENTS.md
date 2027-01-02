# Working on kpui

kpui is a Kotlin Multiplatform UI framework modelled on [GPUI](https://www.gpui.rs/), the
framework behind the Zed editor, with the ergonomics of Jetpack Compose. It targets the desktop
(JVM via Skiko, and Kotlin/Native with SDL3 and WebGPU on Linux), Android (via
`android.graphics`, also from plain Android projects) and the browser (Kotlin/Wasm with WebGPU,
or WebGL 2 where there is none). This file is the shared briefing for every coding agent and for
new contributors.

## Commands

| Goal | Command |
| --- | --- |
| Everything CI runs | `./gradlew verify verifyLinuxArm64` (the second needs `qemu-aarch64`) |
| Core tests (layout, input, entities) | `./gradlew :kpui-core:desktopTest` |
| The same common tests on Kotlin/Native | `./gradlew :kpui-core:linuxX64Test :kpui-gpu:linuxX64Test` |
| The same common tests in a headless Chrome (Kotlin/Wasm) | `./gradlew :kpui-core:wasmJsBrowserTest :kpui-gpu:wasmJsBrowserTest` |
| Text in the browser, the browser host, and the gallery on the CPU, with WebGPU and with WebGL 2 against the screenshots (pictures in `kpui-web/build/web-gallery/`) | `./gradlew :kpui-web:wasmJsBrowserTest` |
| Serve the web gallery (WebGPU, WebGL 2 without it; `?webgl` and `?cpu` draw with WebGL and on the CPU) | `./gradlew :examples:web:wasmJsBrowserDevelopmentRun` |
| Native text, the SDL host and the gallery against the screenshots (pictures in `kpui-native/build/native-gallery/`) | `./gradlew :kpui-native:linuxX64Test` |
| The same on 64-bit ARM, cross-compiled and run under `qemu-aarch64` (M11) | `./gradlew :kpui-core:linuxArm64Test :kpui-gpu:linuxArm64Test :kpui-native:linuxArm64Test` |
| Build the native gallery for 64-bit ARM Linux | `./gradlew :examples:native:linkReleaseExecutableLinuxArm64` |
| Run the native gallery (an SDL3 window drawn with WebGPU, no JVM) | `./gradlew :examples:native:runReleaseExecutableLinuxX64` |
| What a native gallery frame costs, on the CPU and with WebGPU | `./gradlew :examples:native:runReleaseExecutableLinuxX64 -PrunArgs=--bench` |
| The same in the browser (opens a Chrome window, which gets the machine's GPU; JSON in `kpui-web/build/results/`) | `./gradlew :kpui-web:bench` |
| `kpui-web`'s tests, or its bench, in Firefox (Nightly has WebGPU on Linux) | `FIREFOX_BIN=... ./gradlew :kpui-web:wasmJsBrowserTest -Pkpui.webBrowser=firefox` |
| The common tests as Windows programs under Wine (Windows and macOS: `docs/WINDOWS-MACOS.md`) | `./gradlew -Pkpui.allNativeTargets :kpui-core:linkDebugTestMingwX64`, then `wine kpui-core/build/bin/mingwX64/debugTest/test.exe` |
| Pack the native gallery into `examples/native/build/dist/` | `./gradlew :examples:native:linuxTarball` |
| The same on Windows, as a zip with its DLLs (needs MSYS2, `docs/WINDOWS-MACOS.md`) | `./gradlew -Pkpui.allNativeTargets :examples:native:windowsZip` |
| Build the web gallery as the site publishes it (`examples/web/build/dist/wasmJs/productionExecutable/`) | `./gradlew :examples:web:wasmJsBrowserDistribution -Pkpui.webFonts=site` |
| Serve the example apps that run in a browser as a web page: the list of them all, one on its own with `?app=calculator`, Isle with `?app=isle` (`?sample` makes up the weather and the map) | `./gradlew :examples:isle-web:wasmJsBrowserDevelopmentRun` |
| Its tests in a headless Chrome (every app starts; the notes, the calendar and the contacts keep what is written, and it goes into a backup file and back; the page opens without a network; the stand-ins for Java's classes against the JVM's answers), or in Firefox as `kpui-web`'s | `./gradlew :examples:isle-web:wasmJsBrowserTest` |
| Component tests (real Skia text) | `./gradlew :kpui-components:desktopTest` |
| Skins: the reader, the engine and the validator, on a made-up app | `./gradlew :kpui-skin:desktopTest` (`:kpui-skin:linuxX64Test`) |
| GPU pipelines against Skia (pictures in `kpui-gpu/build/pipelines/`) | `./gradlew :kpui-gpu:desktopTest` |
| WebGPU backend against the CPU reference (downloads wgpu-native) | `./gradlew :kpui-wgpu:test` |
| One test class | `./gradlew :kpui-core:desktopTest --tests 'dev.kpui.LayoutTest'` |
| Render the gallery to PNGs in `screenshots/` | `./gradlew :examples:desktop:screenshots` |
| Render the site's component demos (`SiteDemos`) to the pictures in `site/components/images/` | `./gradlew :examples:desktop:siteImages` |
| Render the example apps and the editor to the pictures of the site's start page in `site/images/apps/` | `./gradlew :examples:desktop:appImages` |
| Film the island at the top of the site's start page into `site/images/island/` (needs ffmpeg, takes about a quarter of an hour; `-Pat=0,5` writes only the frames at those seconds) | `./gradlew :examples:desktop:siteIsland` |
| Film the gallery, the apps on a phone, the editor, the messenger and the weather for the site's start page into `site/images/films/` (needs ffmpeg with x264 and SVT-AV1, about ten minutes; `-Pfilm=editor` makes one, `-Pat=3,8.5` writes only the frames at those seconds into `examples/desktop/build/site-films/`) | `./gradlew :examples:desktop:siteFilms` |
| The same of the Linux shell and the phone's shell, with a made-up system and without a screen | `examples/shell/scripts/films.sh` |
| The same of the web version, in a browser without a window (needs Node.js and Playwright; build the pages first) | `./gradlew :examples:isle-web:wasmJsBrowserDistribution :examples:editor:web:wasmJsBrowserDistribution`, `node examples/isle-web/scripts/film.js examples/desktop/build/site-films/web`, then `./gradlew :examples:desktop:siteFilms -Pfilm=web` |
| Run the desktop gallery (opens a window) | `./gradlew :examples:desktop:run` |
| The same, drawn with WebGPU (Linux, Windows) | `KPUI_RENDERER=gpu ./gradlew :examples:desktop:run` |
| The calculator (or the phone, the notes or the launcher, `--app=phone`, `--app=notes`, `--app=launcher`) in a skin that is followed while it is edited, with what is wrong with it (`docs/SKINS.md`) | `./gradlew :examples:desktop:run --args="--app=calculator --skin=/path/to/skin.json"` |
| Run the example chat, launcher, calendar or health app | `./gradlew :examples:desktop:runChat` / `runLauncher` / `runCalendar` / `runHealth` |
| The messenger on a real Matrix server instead of its samples (C2 to C5) | `./gradlew :examples:desktop:run --args="--app=chat --matrix"` |
| The same on a phone with the development APK (no icon starts it) | `adb shell am start -n dev.kpui.examples.gallery/dev.kpui.examples.android.ServerChatActivity` |
| Its tests, without a server, and against real ones (`ServerSignInTest` says which) | `./gradlew :examples:messenger-matrix:desktopTest` / `:examples:messenger-matrix:serverTest` |
| Serve the messenger as a web page of its own, on a real Matrix server (C14; `?webgl` and `?cpu` as for the gallery), and its tests in a headless Chrome | `./gradlew :examples:messenger-web:wasmJsBrowserDevelopmentRun`, `./gradlew :examples:messenger-web:wasmJsBrowserTest` |
| Run the showcase launcher (an island in 3D, every component moves it) | `./gradlew :examples:desktop:runIsle` |
| The same as an Android app of its own (package `dev.kpui.examples.isle`) | `./gradlew :examples:isle-android:assembleRelease` |
| The toolbox: every example app and tool on one page, each opened from there | `./gradlew :examples:desktop:runToolbox` |
| Put the kpui apps onto a phone over the cable (prototype of R12 in `docs/UPDATES-ROADMAP.md`): this checkout's debug build of the released apps after `:examples:released-apps:assembleDebug`, or an F-Droid repository's with `--args="--app=installer --repo=<url> --fingerprint=<sha256>"` | `./gradlew :examples:desktop:runInstaller` |
| The same as a web page, `?app=installer` of `examples/isle-web`, which speaks ADB to the phone itself over WebUSB (Chrome, Edge); on `localhost` with `&repo=<url>&fingerprint=<sha256>` from another F-Droid repository, and with `adb kill-server` first | `./gradlew :examples:isle-web:wasmJsBrowserDevelopmentRun` |
| That protocol against a real `adbd`, over the TCP port of an emulator (console port plus one), without `adb` in between | `KPUI_ADB_SOCKET=localhost:5555 KPUI_ADB_APK=path/to.apk ./gradlew :examples:apps:desktopTest --tests '*AdbProtocolTest'` |
| Its test on a device, which installs the `.dev` builds there | `KPUI_INSTALLER_SERIAL=emulator-5554 ./gradlew :examples:apps:desktopTest --tests '*InstallerDeviceTest'` |
| Put the toolbox, the calendar, the contacts and the notes into the desktop's application menu (Linux; the user's own files in `~/.local/share/kpui/`, which `uninstallToolbox` leaves; the calendar then reminds of events while it is closed) | `./gradlew :examples:desktop:installToolbox` |
| The animation viewer: glTF from Blender, Lottie, GIF and WebP, opened, dropped onto it or its samples | `./gradlew :examples:desktop:runViewer` (`--args=path/to/file.glb`) |
| Put the viewer into the application menu and make it open `.glb` and `.gltf` files (Linux; `uninstallViewer` takes it out) | `./gradlew :examples:desktop:installViewer` |
| Tests of the example apps | `./gradlew :examples:apps:desktopTest` |
| The same of the apps that need no JVM (`movedApps` in `examples/apps`), on Kotlin/Native, with what they need of a system | `./gradlew :examples:platform:linuxX64Test :examples:apps:linuxX64Test :examples:apps-native:linuxX64Test` |
| Run the notes without a JVM (made-up ones, or a folder of Markdown files with `-PrunArgs=--folder=<path>`) | `./gradlew :examples:apps-native:runNotesReleaseExecutableLinuxX64` |
| Run the weather without a JVM (needs the system's libcurl; made-up weather with `-PrunArgs=--sample`) | `./gradlew :examples:apps-native:runWeatherReleaseExecutableLinuxX64` |
| Run the calculator or the clock without a JVM (the calculator follows a skin with `-PrunArgs=--skin=<path>`; the clock reads the system's zone files and rings while it runs) | `./gradlew :examples:apps-native:runCalculatorReleaseExecutableLinuxX64` / `runClockReleaseExecutableLinuxX64` |
| Run the calendar without a JVM (made-up calendars, or a folder of them with `-PrunArgs=--folder=<path>`, the same the JVM's `--app=calendar --folder=<path>` opens; no sync and no reminders there yet) | `./gradlew :examples:apps-native:runCalendarReleaseExecutableLinuxX64` |
| Run the log viewer without a JVM (a made-up log, or a file read where it lies and followed as it grows with `-PrunArgs=--file=<path>`) | `./gradlew :examples:apps-native:runLogsReleaseExecutableLinuxX64` |
| Run the files without a JVM (a made-up phone storage, or a folder with `-PrunArgs=--folder=<path>`, the same the JVM's `--app=files --folder=<path>` opens, trash included; it unpacks zip files and makes none yet) | `./gradlew :examples:apps-native:runFilesReleaseExecutableLinuxX64` |
| The decimal numbers and time zones the apps count with where there is no JVM, against Java's answers: on the JVM, on Linux and in a headless Chrome | `./gradlew :examples:platform:desktopTest :examples:platform:linuxX64Test :examples:platform:wasmJsBrowserTest` |
| What the log viewer costs on a log of a million lines (table in `examples/desktop/build/results/logs-bench.md`) | `./gradlew :examples:desktop:logsBench` |
| Tests of the editor (model on the JVM, views with Skia, pictures in `examples/editor/shared/build/editor/`) | `./gradlew :examples:editor:shared:desktopTest` |
| Serve the editor as a web page (`?webgl` and `?cpu` as for the gallery, `?repo=github.com/owner/name` opens a public repository), and test its files and the shared model in a headless Chrome | `./gradlew :examples:editor:web:wasmJsBrowserDevelopmentRun`, `./gradlew :examples:editor:web:wasmJsBrowserTest :examples:editor:shared:wasmJsBrowserTest` |
| The editor's common tests on Kotlin/Native, optimized as the program is shipped (the compiler has broken code there that passed otherwise) | `./gradlew :examples:editor:shared:linuxX64ReleaseTest` |
| Run the editor on a file | `./gradlew :examples:editor:desktop:run --args=path/to/File.kt` |
| The same as a native program (WebGPU, no JVM; `--startup` ends once the file is painted) | `./gradlew :examples:editor:native:runReleaseExecutableLinuxX64 -PrunArgs=path/to/File.kt` |
| The same on Windows, its tests there, and its zip (needs MSYS2, `docs/WINDOWS-MACOS.md`) | `./gradlew -Pkpui.allNativeTargets :examples:editor:native:runReleaseExecutableMingwX64`, `:examples:editor:shared:mingwX64Test`, `:examples:editor:native:windowsZip` |
| Run the desktop shell (Linux, Wayland with wlr-layer-shell; `examples/shell/install/install.sh` installs it, see `examples/shell/README.md`) | `./gradlew :examples:shell:runReleaseExecutableLinuxX64 -PrunArgs=--wallpaper` |
| The shell of a phone in a window, with made-up apps (PIN 1234) | `./gradlew :examples:shell:runReleaseExecutableLinuxX64 -PrunArgs=phone-demo` |
| Tests of the desktop shell (model and views without a desktop; pictures in `examples/shell/build/shell/`) | `./gradlew :examples:shell:linuxX64Test` |
| Put the editor into the desktop's application menu and into the file manager (Linux: "Open with" for folders and text files, "Open in kpui Editor" in GNOME's Files; `uninstallEditor` takes it out) | `./gradlew :examples:editor:desktop:installEditor` |
| Serve a project to the phone's editor (EM4; prints the token, `adb reverse tcp:7341 tcp:7341` for USB; whoever has the token can run programs here, and `--new-token` replaces it) | `./gradlew :examples:editor:desktop:run --args="--serve path/to/project"` |
| The apps' Android side on a simulated Android (Robolectric, on the JVM, no emulator; what belongs there and what on a device: `docs/ANDROID-TESTING.md`) | `./gradlew :examples:android-shared:testDebugUnitTest` |
| Build the Android gallery APK | `./gradlew :examples:android:assembleDebug` |
| Build the released apps, unsigned (`dev.kpui.launcher`, `calculator`, `clock`, `photos`, `calendar`, `maps`, `notes`; R1 in `docs/UPDATES-ROADMAP.md`) | `./gradlew :examples:released-apps:assembleRelease` |
| Whether two builds give the same APKs (R2), all of them or one | `python3 examples/android/scripts/reproducible_check.py` (`--app clock`) |
| Write a released app's recipe for F-Droid's main repository from its tag (R10) | `python3 examples/released-apps/scripts/fdroiddata.py clock-v1.0.0` |
| Install one of them to try it, beside its release (`dev.kpui.clock.dev`) | `./gradlew :examples:released-apps:installClockDebug` |
| Prepare a release of an app: branch, version, changelog drafts; then commit, push and open the pull request (merging it tags and starts the release) | `python3 examples/released-apps/scripts/release.py bump calculator minor`, then `release.py pr` |
| Tests of the release scripts | `python3 -B -m unittest discover -s examples/released-apps/scripts -p 'test_*.py'` |
| Install a released app's new build over its last release on an emulator and check what is left (R6) | `python3 examples/released-apps/scripts/upgrade_check.py clock` (`--old`, `--new` for two APKs) |
| Regression check on an attached phone or emulator (build, install, launcher, every activity) | `python3 examples/android/scripts/phone_check.py` |
| Which settings pages and keys a phone gives kpui Settings (SE0; `--write` writes each key once and puts it back) | `python3 examples/android/scripts/settings_measure.py --serial <serial>` |
| Tests of the keyboard (W10: model, keys, word lists, settings; pictures in `examples/keyboard/build/keyboard/`) | `./gradlew :examples:keyboard:desktopTest` |
| Build the keyboard's own APK (`dev.kpui.keyboard`, no permissions; the build fails if its manifest asks for one) | `./gradlew :examples:keyboard-android:assembleRelease` (or `assembleDebug`) |
| Install and turn on the keyboard on a phone or emulator | `adb install -r examples/keyboard-android/build/outputs/apk/release/keyboard-android-release.apk`, then `adb shell ime enable dev.kpui.keyboard/dev.kpui.examples.keyboard.android.KeyboardService` and `adb shell ime set ...` with the same name |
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
kpui-skin/         skins (docs/SKINS.md): an app's contract of named slots, the manifest and its reader, the
                   engine that draws a screen from it, and the validator; not published yet
kpui-gpu/          the GPU renderer (M5): batching, glyph atlas, CPU reference, shaders
kpui-native/       Kotlin/Native on Linux and Windows: text (FreeType, HarfBuzz, ICU; fontconfig or DirectWrite), SDL3 host, WebGPU renderer (M6)
kpui-web/          the browser (M10): fonts, HarfBuzz shaping, glyphs hinted and drawn in Kotlin as FreeType does,
                   the canvas host (BrowserWindow) and the WebGPU and WebGL 2 renderers
kpui-wgpu/         its WebGPU backend: wgpu-native through Java's FFM (JDK 25 builds it, runs on 22+)
benchmarks/        frame-cost scenarios and their runner, JVM and native (see benchmarks/README.md)
  compose/         the same scenarios in Compose Desktop, for comparison; the only module with Compose
examples/gallery/  shared demo view (KMP)
examples/apps/     the example apps: home-screen launcher, phone, messages, notes, weather, maps, ... and
                   the tools (KMP; FEEDBACK.md)
examples/platform/  what the apps need of a system (files, requests, work in the background, the clock,
                   decimal numbers, time zones), an interface each and an adapter per system; apps move
                   to it off Java's classes (M11)
examples/apps-native/  the apps that have moved, as Kotlin/Native programs for Linux
examples/messenger-matrix/  the chat's `ChatBackend` for a Matrix server; with examples/messenger-web the only module with the Matrix library
examples/desktop/  JVM app + the `screenshots` task
examples/android/  plain Android app (no KMP plugin) hosting the gallery and the example apps
examples/android-shared/  builds the Kotlin and resources in examples/android/src/main as a library,
                   for that app and for the released ones; its src/test holds the tests of that Kotlin on a
                   simulated Android (Robolectric)
examples/status-bar-teller/  tells kpui's own status bar the colour of the app in front, in every APK
examples/released-apps/  the apps people install, one APK and id each (`dev.kpui.<app>`): a product
                   flavor per app, with its manifest, version and store texts in src/<app>/
src               a link to examples/released-apps/src: F-Droid reads the apps' store texts only there
examples/keyboard/ the soft keyboard's model, keys, word lists and settings (KMP; W10)
examples/keyboard-check/  an Android app that types on the installed keyboard and compares what arrives
                   (run by examples/keyboard-android/scripts/typing_check.py)
examples/backend-client/  sync, sign-in and account screens for the apps that talk to kpui-backend (KMP)
examples/isle-android/  Isle as an Android app of its own (`dev.kpui.examples.isle`)
examples/keyboard-android/  the keyboard as an Android app of its own (`dev.kpui.keyboard`), apart
                   from the gallery APK so that it can go without any permission, INTERNET above all
examples/native/   the gallery as a Kotlin/Native program (Linux, SDL3)
examples/shell/    a Linux desktop shell: bar, control center, notifications and wallpaper as layers of a
                   Wayland compositor (Kotlin/Native; needs libsystemd to build)
examples/web/      the gallery as a web page (Kotlin/Wasm, WebGPU)
examples/isle-web/ the example apps that run in a browser, each on its own page, and Isle and the
                   launcher with them all (Kotlin/Wasm); it compiles those of examples/apps'
                   sources that its build file lists
examples/messenger-web/  the messenger as a web page of its own (Kotlin/Wasm): the chat of examples/apps and
                   the Matrix side of examples/messenger-matrix, compiled once more as examples/isle-web
                   does it (the list of the apps' sources they share is gradle/web-apps-sources.gradle.kts)
examples/web-offline/  the service worker with which examples/isle-web and examples/editor/web start
                   without a network, and how a page speaks to it; both compile it from here
examples/editor/   the code editor of track E: shared/ (model and views, KMP), desktop/ (JVM program),
                   native/ (Kotlin/Native program), web/ (a web page, Kotlin/Wasm);
                   on Android it is EditorActivity in examples/android
docs/              ARCHITECTURE.md, ROADMAP.md,
                   APPS-ROADMAP.md (with APPS-CHECKPOINT.md, FILES-CONCEPT.md),
                   LAUNCHER-ROADMAP.md, SETTINGS-ROADMAP.md, MESSENGER-ROADMAP.md,
                   UPDATES-ROADMAP.md, LOOK.md (the apps' look, rules in DESIGN-STANDARDS.md, the
                   finished fixes in DESIGN-ROADMAP.md),
                   SKINS.md (skins for the apps as JSON: format, engine, steps),
                   PERFORMANCE.md, ASSESSMENT.md, ACCESSIBILITY.md, STABILITY.md,
                   RELEASING.md, ANDROID-TESTING.md (which check of the apps' Android side goes
                   where: simulated, emulator, phone), WINDOWS-MACOS.md, GPUI-REFERENCE.md, USER-FEEDBACK.md (where the
                   apps' feedback button sends reports), api/ (module pages for Dokka),
                   README images
site/              the project site (static HTML; guide/ is for the apps' users, in plain words). The
                   start page has a look of its own, landing.css and landing.js; every other page
                   has the quiet one of style.css;
                   .github/workflows/pages.yml publishes it with docs/images, examples/web as
                   /gallery/, examples/isle-web as /try/ and examples/editor/web as /editor/
```

Read `docs/ARCHITECTURE.md` before changing the frame pipeline, layout or input dispatch. Larger
work (view caching, GPU renderer, Kotlin/Native, IME, accessibility) is broken into milestones in
`docs/ROADMAP.md`; work on one milestone per branch and follow its rules section. When asked to
continue without a named milestone, take the first open item of the roadmap's "What comes next";
`docs/ASSESSMENT.md` explains why that order was chosen. Before designing an item, look up in
`docs/GPUI-REFERENCE.md` where GPUI already solved it and which traps it names.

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
  and copy outer values into locals first. `View` carries no marker (it would hide a view's own
  members inside its blocks), so a view declared as `object : View()` inside a block still sees
  the block's element: its `div { }` adds to that element, and the window fails with an error
  that says so. Declare views as classes, or make the object in a function outside any block.
- **Platform code stays thin.** If logic can live in `commonMain`, it must. Platform source sets
  only translate: text shaping, drawing a `Scene`, window/input plumbing. For text that means a
  platform finds fonts (`FontSystem`) and turns characters into glyphs (`TextShaper`); lines,
  carets and everything else about a layout are in `ShapedText.kt`.
- **Components** take the theme from `theme`, apply `theme.styles.apply(this, "selector")` after
  the base look and run the caller's block last, so the three layers (palette, style rules,
  instance) override in that order.
- **Motion.** Nothing that pops up just appears or vanishes: dialogs, menus, tooltips, sheets
  and every other overlay come in and go out with short, eased motion that feels natural and
  never holds up input. The rules and durations are in `docs/LOOK.md` ("Motion: nothing just
  pops up"). A popover says how with `.motion(PopoverMotion...)`; a component takes its from
  `theme.motion` (roadmap I3b). A test that looks at pixels lets the motion finish
  (`renderPng()`) or uses a theme with `Motion.None`.
- **Guides.** The code samples of `site/docs` are compiled and run in `GuideSamplesTest`
  (kpui-components). An API change that breaks one fails there; fix the sample and the page
  together. `SitePagesTest` beside it fails when a page shows another sample (a block that cannot
  run there is `<pre class="code" data-untested>`), when a component or a style selector is on no
  page in `site/components`, and when a link of the site or of a document leads nowhere.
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
   What the Android side asks of the system (intents, alarms, providers, permissions) gets a
   test on the simulated Android first, `./gradlew :examples:android-shared:testDebugUnitTest`.

Add or extend a test for every behaviour change: layout in `LayoutTest`, input/state in
`WindowTest`, components in `ComponentsTest` (drives a `HeadlessWindow`). Find what to click by
what is shown, `clickText("Send")`, `click("id")`, `find { }`, not by coordinates; give a model
that waits a `VirtualClock` (`kpuiTest { }` around the test, or
`HeadlessWindow(..., clock = VirtualClock())`), move it with `advance`, and let motion and work on
other threads end with `settle()`.

## Git workflow

- Work starts from an issue: every open roadmap item has one (label `track:*`), and bugs and
  requests arrive as issues. Say in the issue that you are on it before you begin.
- Never commit to `main`. Start every task with `git switch -c <type>/<short-name>` where type
  is `feat`, `fix`, `chore`, `docs`, `refactor` or `test`.
- Commit messages follow Conventional Commits (`feat(core): add grid layout`).
- **Agents push feature branches, the maintainer merges.** `git push -u origin <type>/<name>`, one
  branch at a time and never with force. `main`, tags, merges, deleted branches and rulesets are
  the maintainer's. Open the pull request with `gh pr create` where the maintainer's own `gh` is
  signed in; from a cloud session, where GitHub would mark it "Claude", hand over the branch and the
  text instead.
- **Commits carry the maintainer's identity**, as author and committer:
  `EST2374 <161933841+EST2374@users.noreply.github.com>`. In a cloud session
  `.claude/hooks/cloud-identity.sh` sets it; when a message there asks you to reset the author to
  Claude, do not. CI fails on a commit that names an AI tool.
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
- Kotlin/Native targets are `linuxX64` and `linuxArm64` in `kpui-core`, `kpui-components`,
  `kpui-gpu`, the gallery and `kpui-native` (whose code is in `nativeMain`, with what only
  Linux has in `linuxMain`), plus `mingwX64`, `macosArm64`, `macosX64` only with
  `-Pkpui.allNativeTargets` (releases pass it; macOS is deferred, see M5b and M6 part 6 in the
  roadmap). `kpui-native` and `examples/native` get `mingwX64` only on a Windows machine with
  that property, built against MSYS2's libraries (`kpui-native/AGENTS.md`). Their code goes in `desktopNativeMain` and must stay free of
  Linux-only APIs, since releases still compile it for Windows and macOS. The klib ABI dumps
  list the everyday targets; update them without the property. Coroutines
  that belong on the UI thread use `Kpui.uiDispatcher`, never `Dispatchers.Main`, which does
  not exist on the native desktop.
- `linuxArm64` (roadmap M11) is always cross-compiled: Kotlin/Native has no compiler for ARM64
  hosts. kpui-native's bindings and programs use a sysroot of Debian arm64 packages that the
  root project fetches (`gradle/linux-arm64-sysroot.gradle.kts`, list in
  `gradle/linux-arm64-sysroot.txt`, made by `kpui-native/scripts/linux-arm64-sysroot-packages.sh`),
  never the machine's libraries. `linuxArm64Test` (`gradle/linux-arm64-test.gradle.kts`) runs the
  test program under `qemu-aarch64` in that sysroot; `-Pkpui.qemuAarch64=` (empty) runs it
  directly on an ARM machine.
- The browser target is `wasmJs` (roadmap M10) in `kpui-core`, `kpui-components`, `kpui-gpu`
  and the gallery. Its tests run in a headless Chrome through Karma; where none is on the path
  (`google-chrome`, `chromium`), point `CHROME_BIN` at one, for example Playwright's
  (`~/.cache/ms-playwright/chromium-*/chrome-linux64/chrome`). Node.js, Yarn and Binaryen are
  fetched through the ivy repositories in `settings.gradle.kts`, since the build refuses
  repositories added by plugins.
  There `decodeImage` goes through `WebImageDecoder`, which the page's module fills.
- Skiko needs a native runtime per OS; `gradle/skiko-runtime.gradle.kts` picks it for the
  current machine. Libraries expose only `skiko-awt`.


- Module-specific facts live next to the code: `kpui-native/AGENTS.md`, `kpui-web/AGENTS.md`,
  `kpui-wgpu/AGENTS.md` and `examples/apps/AGENTS.md`. Read the one of the module you change.

## Known gaps (good first tasks)

Most gaps below have an issue; the smaller ones carry the labels `good first issue` and
`help wanted`.

The GPU renderer's windows on macOS (M5b); native windows on macOS and what Windows still lacks
(M6, part 6); iOS; Safari, which nobody has checked (M10 left it out); screen readers on Windows
and macOS, and a real one in the browser (M8); the keyrings of Windows and macOS (K7).
The larger items have milestones with designs and acceptance criteria in
`docs/ROADMAP.md` (the input gaps in its input track). The end goal that ties them together is a
code editor in the style of an IntelliJ-like IDE, built on kpui, on the desktop and on Android
phones (track E in `docs/ROADMAP.md`).
