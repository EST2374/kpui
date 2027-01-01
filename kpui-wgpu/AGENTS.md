# Working on kpui-wgpu

The WebGPU backend of the JVM: wgpu-native through Java's FFM. The root `AGENTS.md` applies
(see its JDK 25 note); these are the facts of this module.

- Test with `./gradlew :kpui-wgpu:test`: it draws the GPU pipelines and compares them with the
  CPU reference of `kpui-gpu`.
- The bindings in `Ffi.kt` follow the `webgpu.h` of the pinned release field by field. The pin
  is `wgpuVersion` in `gradle/wgpu-native.gradle.kts` (with its checksums); the header lands in
  `build/wgpu-native/<version>/include/`.
- Changing the version: diff the old and new `webgpu.h`, then walk every struct and enum that
  `Ffi.kt` and `kpui-native`'s `wgpu.def` use, and fix layouts, field order and enum values in
  both. Run `:kpui-wgpu:test`, `:kpui-native:linuxX64Test` and `:benchmarks:runNative` before
  calling it done: a wrong offset often draws something plausible instead of failing.
  The jar ships wgpu-native's library with its licenses, copied from its repository at the
  pinned tag into `src/main/resources/META-INF/licenses/wgpu-native/`; compare them there too.
- `BindingsTest` compares every struct and enum value of `Ffi.kt` with `webgpu.h` and `wgpu.h`;
  a struct from either header goes into `Structs` under the header's name without `WGPU`.
- `KPUI_WGPU_BACKEND=dx12` (or `vulkan`, `metal`, `gl`) restricts wgpu to one graphics API; on
  Windows it is how D3D12 is tested on a machine with a Vulkan driver. Gradle does not see the
  variable: run the tests with `--rerun`. `-Pkpui.windowTest` adds `WindowSurfaceTest`, real
  windows against Skia's.
- Without Vulkan on Linux wgpu's adapter is OpenGL, which can only show something in windows
  of a display its instance was opened for (`WGPUInstanceExtras.displayHandle`). This module's
  instance has none, since each surface opens an X11 connection of its own, so
  `WgpuSurfaceFactory` returns `null` there and the window draws with Skia. A surface that lists
  no format must never be configured: wgpu-native aborts the JVM. `kpui-native` opens its
  instance for the first window's display instead and draws with OpenGL there.
- Call method handles with `invoke`, not `invokeExact`; a function that returns a struct takes
  a `SegmentAllocator` first.
