# Working on kpui-native

Kotlin/Native on Linux: text (FreeType, HarfBuzz, fontconfig, ICU), the SDL3 host and the
WebGPU renderer (roadmap M6). The root `AGENTS.md` applies; these are the facts of this module.

Test with `./gradlew :kpui-native:linuxX64Test` and look at the pictures in
`build/native-gallery/`; `/native-check` runs the whole round.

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
