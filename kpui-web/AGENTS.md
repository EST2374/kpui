# Working on kpui-web

The browser (roadmap M10): fonts, HarfBuzz shaping, glyphs hinted and drawn in Kotlin, the canvas
host and the WebGPU renderer. The root `AGENTS.md` applies; these are the facts of this module.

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
