---
name: native-check
description: Verify a change to kpui's Kotlin/Native side (kpui-native, desktopNativeMain, the WebGPU renderer, wgpu.def, the native gallery) - run the native tests, read the gallery pictures, run the program, and compare frame costs. Use after touching native text, the SDL host, the GPU path or native build files.
---

# Check the native side

Stop at the first failure and report what you ran and saw; never report a skipped step as done.
Read `kpui-native/AGENTS.md` first.

1. **Common code on Native:** `./gradlew :kpui-core:linuxX64Test :kpui-gpu:linuxX64Test`.
2. **Native text, host and gallery:** `./gradlew :kpui-native:linuxX64Test`. Then Read the PNGs
   in `kpui-native/build/native-gallery/` that the change can affect: text shaping (RTL, CJK,
   emoji are glyphs, not boxes), carets and selection, borders and rounded corners. A failure
   writes the actual picture beside the expected one; Read both.
3. **The program:** `./gradlew :examples:native:runReleaseExecutableLinuxX64 -PrunArgs=--startup`
   ends after the first frame and prints its memory. Compare with the start-up numbers in
   `docs/ROADMAP.md`; say so when they moved.
4. **Frame cost** (renderer, batching, text cache changes):
   `./gradlew :examples:native:runReleaseExecutableLinuxX64 -PrunArgs=--bench` and
   `./gradlew :benchmarks:runNative`. Run the same on `main` (in another worktree) and give
   both numbers; one run is noise, so run each twice.
5. **OpenGL ES and the CPU reference** still work: `KPUI_RENDERER=gles` and `KPUI_RENDERER=cpu`
   with step 3.
6. **Other targets** compile when `desktopNativeMain` changed:
   `./gradlew :kpui-core:compileKotlinMingwX64 -Pkpui.allNativeTargets`. Linux-only APIs do not
   belong there.
7. **64-bit ARM** (roadmap M11) when native build files, `.def` files or `linuxMain` changed:
   `./gradlew verifyLinuxArm64` (needs `qemu-aarch64`; the gallery takes a few minutes emulated).

Interactive checks need a screen; the tests do not (SDL's offscreen driver).
