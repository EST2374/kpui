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
- The shaders exist twice: `Shaders.WGSL` (kpui-gpu) for WebGPU and `GlslShaders.kt` for
  WebGL 2, function for function. Change both together; `RenderersTest` holds each against
  `CpuRenderer` within 2 of 255. GLSL reserves `half`, `input`, `sample` and `filter`, and
  `#version` must be a shader's first line. WebGL reports what it rejects only when asked
  (`WebGlContext.error()`, checked in the tests), reads instances from float textures that
  must stay unfiltered (`NEAREST`), and counts rows from the bottom (`pixel()` in the shaders,
  `jsGlRead` for read-backs). A canvas has one kind of context for good: never ask one for
  `webgl2` to probe. A context can be lost at any time; what a renderer keeps on the GPU must
  be rebuildable from the atlas and the image store.
- `-Pkpui.webBrowser=firefox` runs the tests in the Firefox that `FIREFOX_BIN` names (Nightly
  has WebGPU on Linux); CI runs Chrome only, so check Firefox by hand after a change to the host
  or the renderer. Firefox throws where Chrome forgives (`setPointerCapture` for a pointer that
  is up) and answers `onSubmittedWorkDone` only every 100 ms: never wait for the GPU per frame.
- `./gradlew :kpui-web:bench` measures a gallery frame in a browser window (`GalleryBenchTest`,
  which returns at once in the ordinary run); a headless Chrome for Testing gets SwiftShader.
