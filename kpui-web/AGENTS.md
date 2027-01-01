# Working on kpui-web

The browser (roadmap M10): fonts, HarfBuzz shaping, glyphs hinted and drawn in Kotlin, the canvas
host, the WebGPU renderer and the WebGL 2 one for browsers without WebGPU. The root `AGENTS.md` applies; these are the facts of this module.

Test with `./gradlew :kpui-web:wasmJsBrowserTest` (pictures in `build/web-gallery/`).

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
- The shaders exist twice: `Shaders.WGSL` (kpui-gpu) for WebGPU and `GlslShaders` beside it
  for WebGL 2 and kpui-native's OpenGL ES, function for function. What draws with them is
  `GlRenderer` (kpui-gpu) for both; `WebGlRenderer` only gives it WebGL's calls. Change both together; `RenderersTest` holds each against
  `CpuRenderer` within 2 of 255. GLSL reserves `half`, `input`, `sample` and `filter`, and
  `#version` must be a shader's first line. WebGL reports what it rejects only when asked
  (`WebGlContext.error()`, checked in the tests), reads instances from float textures that
  must stay unfiltered (`NEAREST`), and counts rows from the bottom (`pixel()` in the shaders,
  `jsGlRead` for read-backs). A canvas has one kind of context for good: never ask one for
  `webgl2` to probe. A context can be lost at any time; what a renderer keeps on the GPU must
  be rebuildable from the atlas and the image store.
- The hidden textarea holds the focused field's text (`TextMirror.kt`; the mirror is plain
  Kotlin against `MirrorField`, so `TextMirrorTest` runs it without a page). Never write to
  the textarea outside `TextMirror.sync`, and never while the browser composes: a write
  restarts the input method. What a keyboard did is the difference between the old and the new
  text, not what the event says; a test that plays a keyboard must change the textarea first
  and dispatch the event after, as browsers do (`type`, `compose`, `commit` in
  `BrowserWindowTest`). Chrome on Android makes "no suggestions" of `autocomplete="off"`, so
  only a password's textarea carries it. After a change here, drive the built page through
  Chromium's input method with the DevTools protocol (`Input.imeSetComposition`,
  `Input.insertText`), and count the writes to the textarea: typing and composing make none.
- The textarea may have the page's focus only while the user types: phones open the keyboard for
  every tap while it has it. `BrowserWindow.leaveField` is the way out, `setTextInputActive(true)`
  the way in; `SoftKeyboard` tells an open keyboard from the page's height, since no event does.
- A character no registered face has comes from the browser's fonts (`BrowserFonts.kt`): font
  ids from `BrowserFonts.FIRST` on have no `WebFonts.Face`, so whatever takes a `FontId` in this
  module asks `fonts.isBrowser(font)` before `fonts.face(font)`. Tests that hold pictures
  against the JVM's screenshots stay exact only while the machine's fonts have every character;
  `WebFonts.browserFallback = false` shows the page's own boxes instead.
- `-Pkpui.webBrowser=firefox` runs the tests in the Firefox that `FIREFOX_BIN` names (Nightly
  has WebGPU on Linux); CI runs Chrome only, so check Firefox by hand after a change to the host
  or the renderer. Firefox throws where Chrome forgives (`setPointerCapture` for a pointer that
  is up) and answers `onSubmittedWorkDone` only every 100 ms: never wait for the GPU per frame.
- Touch has no gesture logic of its own here: `BrowserWindow` hands each touch pointer to
  `Window.touchDown/Move/Up/Cancel` under a small id it reuses (as the SDL host does), and the
  common `TouchRecognizer` does the rest. A pointer event's `timeStamp` is the touch's time; a
  synthetic event in a test gets the time it is made, so a test that wants a fling moves the
  finger over several frames, and one that wants none rests the finger first.
- Screen readers get `BrowserSemantics`: the window's semantics as ARIA `<div>`s in a layer over
  the canvas, built only once `BrowserWindow.screenReader` is on (the layer's hidden button
  does that). The layer takes no pointer events. Its changes are applied after
  `Window.draw` returns, never from inside `onSemanticsChanged`: focusing an element runs the
  window's focus handling. An element is never moved in the page once it is where it belongs,
  since a moved element loses the page's focus. Check a change in Chromium's accessibility tree
  (`Accessibility.getFullAXTree` through the DevTools protocol), not only in the DOM.
- A platform view's element lies behind the canvas, seen through a hole (`GpuFrame.DRAW_HOLES`, see
  `docs/ARCHITECTURE.md`): every renderer here has to draw holes, and the canvas's picture must stay
  opaque everywhere else. Add a `<video>` once its first picture is there (`loadeddata`); before
  that the hole shows its background.
- `BrowserWindow.backButton` makes the browser's back button the window's back action: one
  entry in the page's history while `Window.handlesBack`, pushed and taken out in
  `syncHistory` after each frame. The browser reports the window's own `history.back()` like
  the user's (`popstate`, later), so those are counted and skipped. Off by default: the site's
  pages hold several canvases and a history of their own.
- `BrowserStorage.install(app)` keeps `Kpui.settings` in `localStorage` under `app/store/key`;
  without it settings last as long as the page.
- `BrowserStorage.keepSecrets(app)` gives `Kpui.secrets` a place (`BrowserSecrets`): values
  encrypted with AES-GCM under a key that cannot be read out, both in the IndexedDB database
  `kpui-secrets/<app>`. Not part of `install`: every script of the site can have a value opened,
  so a page says itself that it serves none but its own.
- `./gradlew :kpui-web:bench` measures a gallery frame in a browser window (`GalleryBenchTest`,
  which returns at once in the ordinary run); a headless Chrome for Testing gets SwiftShader.
