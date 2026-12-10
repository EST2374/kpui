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
- Call method handles with `invoke`, not `invokeExact`; a function that returns a struct takes
  a `SegmentAllocator` first.
