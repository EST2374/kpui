# Working on kpui-native

Kotlin/Native on Linux and Windows: text (FreeType, HarfBuzz, ICU; fonts found by fontconfig on
Linux and DirectWrite on Windows), the SDL3 host and the WebGPU renderer (roadmap M6). The root
`AGENTS.md` applies; these are the facts of this module.

Test with `./gradlew :kpui-native:linuxX64Test` and look at the pictures in
`build/native-gallery/`; `/native-check` runs the whole round. The code is in `nativeMain` and
`nativeTest`, shared by every target: no file may depend on the CPU or the OS. What differs per
OS is declared in `nativeMain/Platform.kt` and given in `linuxMain` (Wayland and X11 surfaces,
fontconfig) and `mingwMain` (the `HWND` surface and AccessKit's adapter on it, DirectWrite).

- Each OS builds its own targets, since the bindings come from the build machine's headers:
  Linux `linuxX64` and `linuxArm64`, Windows `mingwX64` (only with `-Pkpui.allNativeTargets`,
  which the libraries' Windows targets need) against MSYS2's `ucrt64` packages, whose C
  runtime is not the program's own: hand no `FILE*` and no memory to free across; see
  `docs/WINDOWS-MACOS.md` ("Kotlin/Native on Windows"). C's `long` is 32 bits there: FreeType's
  `FT_Long` and `FT_Pos` are `Int` on Windows and `Long` on Linux, so pass them with
  `convert()`. A `.def` names Linux-only linker options as `linkerOpts.linux`.

- Fonts are found as Skia finds them for the JVM on the same system, which native text is held
  against: `findSystemFont` and `findFallbackFonts` (`Platform.kt`) ask fontconfig on Linux
  (`fontconfig.def`, `SystemFonts.linux.kt`) and DirectWrite on Windows (`dwrite.def`,
  `SystemFonts.mingw.kt`); `FreeTypeFonts` opens the files they name. DirectWrite is COM: its C
  glue calls methods by their slots in the interfaces' tables, since Kotlin/Native's MinGW
  `dwrite.h` does not compile as C. Windows programs link no fontconfig. DirectWrite names an
  instance of a variable font by its axis values, not by the face index as fontconfig does:
  `FoundFont.variations` carries them, and `FreeTypeFonts` sets them on both FreeType and
  HarfBuzz (and keys the face by them).
- `kpui-native` links the system's FreeType, HarfBuzz, fontconfig (Linux), ICU and libpng (headers via
  `pkg-config`; on Debian/Ubuntu the `-dev` packages that CI installs). Its bindings are made
  from the headers on the build machine, so code must not depend on a field's signedness that
  changed between versions (FreeType 2.14 made outline counts unsigned): assign with `convert()`.
  ICU's functions are reached through the wrappers in `text.def`, which hide its versioned names.
- `kpui-native`'s host needs SDL3 3.4. CI builds 3.4.18 from source into `/usr/local`, without
  X11 and Wayland (`SDL_UNIX_CONSOLE_BUILD`): its tests use SDL's offscreen driver and push SDL
  events, so they need no screen. On the native desktop `decodeImage` reads
  JPEG and WebP in common code (`Jpeg.kt`, `Webp.kt`) and everything else through `NativeImageDecoder`, which
  `kpui-native` fills (PNG only so far).
- Native windows draw with WebGPU (wgpu-native through cinterop, `wgpu.def`); `KPUI_RENDERER=cpu`
  forces the slow CPU reference. The first window opens the shared device (`WgpuContext.shared`):
  the instance gets the window's display and the adapter is asked for with its surface, since
  without Vulkan wgpu draws with OpenGL, which shows something only in windows of the display its
  instance was opened for. A surface that lists no format must not be configured (wgpu aborts);
  such a window and one without a fitting adapter are drawn on the CPU. CI has no Wayland, so try
  this by hand: the gallery in a headless sway (`WLR_BACKENDS=headless WLR_RENDERER=pixman`, an SDL
  built with Wayland), once as it is, once with `VK_DRIVER_FILES=/nonexistent` (OpenGL) and once
  more with `MESA_GLES_VERSION_OVERRIDE=2.0 MESA_GL_VERSION_OVERRIDE=2.1`
  added (CPU); `grim` takes the pictures. Leave `DISPLAY` out there unless it names that sway's
  own Xwayland (`swaymsg exec 'env > file'` tells it): SDL 3.4 takes X11 where the compositor
  lacks fifo-v1, so `EventLoop.start` asks for Wayland first. What a field tells the on-screen
  keyboard (`TextInputKind.kt`) reaches the compositor only with an input method running and a
  keyboard on the seat; `WAYLAND_DEBUG=client` shows SDL's `set_content_type`. wgpu's callbacks
  pass structs by value, which Kotlin/Native callbacks cannot take: wait for them in C, as `wgpu.def` does. Keep cinterop types out of
  `kpui-native`'s public API (they need an opt-in); make such members `internal`.
- Without a usable Vulkan OpenGL ES 3.0 draws (`GlesContext.kt`, `GlesRenderer.kt`,
  `WindowSurface.kt`, where `openDrawnWindow` chooses); `KPUI_RENDERER=gles` asks for it, under the
  offscreen driver too, which is how `GlesRendererTest` runs. The renderer itself is `GlRenderer`
  in `kpui-gpu`, shared with the browser. `gles.def` has no OpenGL header: a function that is
  needed more goes into its list with its signature. Try a change with Mesa held to 3.0 and on
  the CPU: `LIBGL_ALWAYS_SOFTWARE=1 MESA_GLES_VERSION_OVERRIDE=3.0`. OpenGL draws with the
  context that is current, so call `makeCurrent` before anything, `close` included.
- A picture that stands still although it should move: start the program with
  `KPUI_FRAME_LOG=/tmp/frames.log` and `FrameLog` writes down, per window, when a frame was asked
  for (`ask`, `after N`), when its time came (`due`), when one was drawn (`draw`), when it waited
  for the compositor (`waits`) and when the surface gave none (`lost`). Times are SDL's milliseconds.
- `kpui-native` loads AccessKit (`libaccesskit.so`, screen readers through AT-SPI, with
  `dlopen`; `accesskit.dll`, UI Automation, with `LoadLibrary`), so nothing links it and only
  the functions in `accesskit.def`'s C part are bound; a new AccessKit function goes there, with
  its address looked up in `kpui_ak_load`, and what differs on Windows under `_WIN32`. The root
  project fetches it (`gradle/accesskit.gradle.kts`) into `build/accesskit/`, which the tests'
  and debug programs' run paths name (on Windows their `PATH`). `NativeAccessibility` is shared:
  Windows' adapter subclasses the window's HWND, so it is made before the window is shown, and
  `NativeAccessibilityTest` opens a real window there (SDL's offscreen driver has no HWND).
- `linuxArm64` (roadmap M11) is cross-compiled against Debian's arm64 packages, which the root
  project fetches into `~/.gradle/kpui/linux-arm64-sysroot/` (see the root AGENTS.md); its include
  directories are named in `build.gradle.kts` (`headers`), since pkg-config cannot look into a
  sysroot that is fetched after configuration. A new C library goes into the script's list of
  libraries and `gradle/linux-arm64-sysroot.txt` is made again. `./gradlew :kpui-native:linuxArm64Test`
  runs the tests under `qemu-aarch64` (in Arch's `qemu-user`, Debian's `qemu-user`), gallery
  pictures included, in `build/native-gallery/` as on x86-64. AccessKit has no aarch64 build,
  so ARM64 programs run without a screen reader.
- A window as a layer of a Wayland desktop (`LayerWindow.kt`, `ApplicationScope.layer`) is an SDL
  window whose surface SDL leaves without a role; `layershell.def` gives it the layer's. The
  protocol is written out there and libwayland-client loaded with `dlopen`, so the module needs
  no Wayland headers and CI's SDL without Wayland still builds it. It can only be tried in a
  compositor with wlr-layer-shell; `examples/shell` is the program that uses all of it.
- The display's cutouts (`Cutouts.kt`, `xx-cutouts-v1` in `layershell.def`) come from the compositor
  for maximized and full-screen windows, not for layers. No phone is needed to see them: phoc takes
  the notch of a real one with `GMOBILE_DT_COMPATIBLES=fairphone,fp5` and
  `PHOC_DEBUG=cutouts,fake-builtin`, headless with `WLR_BACKENDS=headless`, and squeekboard in it
  shows what the keyboard leaves.
- On Wayland every window draws when the compositor asks for the next picture (`FrameWait.kt`,
  `kpui_pace` in `layershell.def`) and is presented with Mailbox, without vsync of its own. Do
  not go back to Fifo there: the driver then waits inside "next picture" for a compositor that
  asks nothing of a window nobody sees, and the UI thread with it. Elsewhere Fifo paces.
- `ApplicationScope.lockSession` (`SessionLock.kt`) gives such windows the role of ext-session-lock's
  surfaces. The protocol is strict, and a mistake leaves the session locked: nothing may be drawn
  before the first size, a buffer has to be of just that size, and the lock is ended before its
  windows go. Try it only in a nested compositor, with a PAM service of its own (the shell's debug
  builds take `KPUI_SHELL_PAM_DIR`): wrong passwords count against the account.
- `delay` and `withTimeout` on the UI dispatcher are the event loop's own timers
  (`UiDispatcher` implements kotlinx.coroutines' `Delay`): the loop sleeps until the next is
  due. Do not move waiting to `Dispatchers.Default` or `IO` in a program that should rest:
  on Kotlin/Native each of their threads wakes ten times a second once it exists, and a
  pending `delay` there as often.
- `NativeStorage.install(app)` keeps `Kpui.settings` and `Kpui.secrets` where the JVM's
  `DesktopStorage` keeps them, so both builds of a program share them: the file format is
  kpui-core's `PropertiesText` (held against Java's `Properties` in `DesktopStorageTest`), the
  keyring is reached by starting `secret-tool`, not by linking libsecret. Keep it so: a library
  linked here must exist on every machine the program starts on and in the ARM64 sysroot.
  `SecretServiceSecretsTest` starts a GNOME Keyring on a D-Bus of its own where
  `gnome-keyring-daemon`, `dbus-daemon` and `secret-tool` are installed, and is skipped elsewhere.
- `NativeNotifications.install(app, name)` shows `Kpui.notifications` over D-Bus. What is said is
  kpui-core's (`FreedesktopNotifications`, `Bus.kt`), shared with the JVM; here are only the socket and
  the thread (`BusNotifications.kt`). A test that needs a bus starts a `dbus-daemon` with a
  configuration of its own, never with `--session`: that one knows the system's services and would
  start a program that shows the test's notifications on the user's desktop.
- Native release programs find `libwgpu_native.so` next to themselves only (no path of the
  build machine in them); `runReleaseExecutableLinuxX64` sets `LD_LIBRARY_PATH`, debug builds
  and tests also look in `build/wgpu-native/`. A native run task is an `Exec` task without
  Gradle's `--args`; pass the program's arguments as `-PrunArgs="..."`. Both examples end after their first frame with
  `--startup` and print their memory: that is how the start-up numbers in the roadmap are made.
