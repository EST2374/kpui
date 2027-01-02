# Windows and macOS

kpui is developed on Linux. On Windows and macOS two parts of it can be used today: the JVM
desktop (AWT and Skiko, `dev.kpui.desktop`) and the Kotlin/Native libraries (`kpui-core`,
`kpui-components`, `kpui-gpu` for `mingwX64`, `macosArm64`, `macosX64`). On Windows the JVM
desktop also draws with WebGPU (`KPUI_RENDERER=gpu`, roadmap M5b), and `kpui-native` and the
native gallery run there ([below](#kotlinnative-on-windows), M6 part 6). The GPU renderer,
native windows and text on macOS wait until a Mac is part of the work. This page says what
checks those parts, and what to look at when one of those machines is at hand.

## What checks what

| Check | Where | Finds | Misses |
| --- | --- | --- | --- |
| Cross-compile with `-Pkpui.allNativeTargets` | Linux, every release | Kotlin/Native code that does not compile for Windows or macOS (Linux-only APIs in `desktopNativeMain`, a missing `actual`) | anything at run time |
| [The Windows and macOS workflow](../.github/workflows/windows-macos.yml) | GitHub's `windows-latest` and `macos-latest` (Apple silicon), nightly, by hand, or on a pull request with the label `os:windows-macos` | the build itself (`gradlew` and toolchains, Skiko's runtime per OS), paths and line endings, text and layout with Segoe UI and the Mac's fonts, the common tests as native programs of that OS | windows, input methods, screen readers, the GPU: the runners have no display worth testing and no GPU |
| The Windows test programs under Wine | Linux, by hand ([below](#windows-tests-under-wine)) | the common tests with Kotlin/Native's Windows runtime, in a minute and without a push | whatever Wine does differently from Windows |
| A real machine | [the checklist below](#on-a-real-machine) | windows, scaling, dark mode, keyboard, input methods, screen readers | — |

A virtual machine is no substitute for the last row: VirtualBox's 3D is too weak for D3D12 or
WebGPU, and macOS may run in a virtual machine only on Apple's hardware.

Some tests need what one of the systems lacks, and are skipped there with the reason beside
`assumeTrue`: on Windows the launcher's commands (no `/bin/sh`), the apps on a phone that the editor
can debug and C through gdb (the editor's terminal, which starts both, is Linux's only). The editor's
Git tests run their commands with `sh`: on Windows that is Git's, so run them from Git Bash or with
Git's `usr\bin` on `PATH`. The editor writes every path with slashes, also `C:/src/A.kt`; a test that
hands it a `File` takes `invariantSeparatorsPath`.

The screenshots the workflow uploads (`screenshots-windows-latest`, `screenshots-macos-latest`)
are for looking at. They are not compared with Linux's: other fonts and other hinting move every
text by a pixel or more.

`SkiaTextTest` compares the desktop's text with Skia's paragraph module, which it replaced. Widths,
lines and heights must agree on every OS. Carets and pixels agree exactly only with Linux's fonts.
Segoe UI and Apple's fonts kern with the old `kern` table, for which HarfBuzz puts half of a pair's
kerning on each of its two glyphs; kpui's caret between them follows the advances, the paragraph's
lies half the kerning away ("AVA|T" at 14 px on macOS: 0.64 px, "T|o" at 22 px on Windows:
0.99 px). There the test allows a caret the kerning of the pair it stands in, as kpui's shaper
measures it, plus 1 % of the font size (Windows once put a caret 2 units of Segoe UI's em away), and
pixels half a pixel's range (macOS put a glyph's edge at 1.5 times 74 of 255 off). It prints the
largest differences it saw into the test report.

## Windows tests under Wine

The test programs of `kpui-core` and `kpui-gpu` are cross-compiled on Linux and run under Wine.
On 2026-12-11 all 311 and 23 tests passed with Wine 11.23. With Wine installed:

```bash
./gradlew -Pkpui.allNativeTargets :kpui-core:linkDebugTestMingwX64 :kpui-gpu:linkDebugTestMingwX64
```

```bash
WINEDEBUG=-all wine kpui-core/build/bin/mingwX64/debugTest/test.exe
```

```bash
WINEDEBUG=-all wine kpui-gpu/build/bin/mingwX64/debugTest/test.exe
```

Without Wine on the machine, a throwaway Arch Linux container has it (the programs' directory is
mounted read-only):

```bash
docker run --rm -v "$PWD/kpui-core/build/bin/mingwX64/debugTest:/t:ro" archlinux:latest bash -c 'pacman -Sy --noconfirm --needed wine >/dev/null && WINEDEBUG=-all WINEPREFIX=/tmp/wp wine /t/test.exe'
```

## On a real machine

Needed: Git, and JDK 25 (the desktop example and `kpui-wgpu` are built with it; Gradle finds an
installed one). On Windows use `gradlew.bat` in `cmd` or PowerShell, or `./gradlew` in Git Bash.

1. **The build and the tests.** The same tasks as the workflow:

   ```
   gradlew.bat :kpui-core:desktopTest :kpui-components:desktopTest :kpui-gpu:desktopTest :examples:apps:desktopTest :examples:editor:shared:desktopTest
   gradlew.bat -Pkpui.allNativeTargets :kpui-core:mingwX64Test :kpui-gpu:mingwX64Test
   ```

   On a Mac `./gradlew` and `macosArm64Test`.
2. **The gallery in a window:** `gradlew.bat :examples:desktop:run`. Look at:
   - text: sharp, in Segoe UI (Windows) or the system font (macOS), no boxes for missing glyphs,
     emoji in colour;
   - scaling: at 100 %, 125 % and 150 % (Windows: Settings → System → Display) the window is as
     large as other programs' and drawn sharp; moving it to a screen with another scale
     changes it;
   - dark mode: the gallery starts dark when the system is dark (Windows reads
     `AppsUseLightTheme` from the registry, macOS `AppleInterfaceStyle`);
   - keyboard: Tab and Shift+Tab, shortcuts with Ctrl (Windows) or Cmd (macOS), text selection
     with Shift and the arrows, Home and End;
   - mouse and touchpad: scrolling with a wheel and with two fingers, which on macOS is
     continuous and has momentum;
   - menus and popovers open where they should, also near a screen's edge.
3. **Input methods.** Typing in a text field with the emoji panel (Win+. or Ctrl+Cmd+Space) and
   with a Japanese or Chinese input method: the composition is shown where the caret is. On
   Windows the input methods come with their languages, added and taken away again in
   PowerShell (the display language stays as it is); Win+Space switches between them:

   ```powershell
   $l = Get-WinUserLanguageList; $l.Add("zh-CN"); $l.Add("ja-JP"); Set-WinUserLanguageList $l -Force
   ```

   ```powershell
   Set-WinUserLanguageList ((Get-WinUserLanguageList) | Where-Object { $_.LanguageTag -notin "zh-Hans-CN", "ja" }) -Force
   ```

   This check needs a person at a keyboard. Keys sent by a program (`SendInput`, a test robot)
   reach the window past the input method: on 2026-12-18 Microsoft Pinyin, switched on in the
   window and opened, let `nihao` through as Latin letters in kpui's gallery and in a plain
   Swing `JTextField` of the same JDK alike.
4. **Screen readers.** NVDA on Windows after `jabswitch -enable` (the Java Access Bridge, which
   writes `%USERPROFILE%\.accessibility.properties`; `jabswitch -disable` undoes it), VoiceOver
   on macOS (Cmd+F5): buttons, fields and lists are announced with their names; see
   [ACCESSIBILITY.md](ACCESSIBILITY.md). NVDA's speech viewer (NVDA+N, Tools) shows what it
   says as text. Close a program that does not respond first: on 2026-12-18 NVDA, started
   behind such a window, opened no speech viewer. NVDA runs with raised rights, so only NVDA+Q,
   or its icon in the tray, ends it.
5. **The example apps:** `gradlew.bat :examples:desktop:runChat`, `runLauncher`, and
   the editor with `gradlew.bat :examples:editor:desktop:run --args=README.md` (paths with
   backslashes and drive letters, a file with CRLF line endings).
6. **The GPU renderer** (M5b), Windows only so far. In PowerShell:

   ```
   .\gradlew.bat :kpui-wgpu:test
   .\gradlew.bat :kpui-wgpu:test --tests dev.kpui.wgpu.WindowSurfaceTest "-Pkpui.windowTest"
   .\gradlew.bat :kpui-wgpu:test --tests dev.kpui.wgpu.WindowSurfaceTest "-Pkpui.windowTest=2"
   $env:KPUI_RENDERER = "gpu"; .\gradlew.bat :examples:desktop:run; Remove-Item Env:KPUI_RENDERER
   ```

   `ContextTest` names the adapter in its report: it must be the GPU, not a software one. The window
   test opens the gallery drawn with WebGPU and with Skia for a few seconds each, at the top
   left of the main screen: leave the screen alone meanwhile. It compares them, also after a
   resize, and writes the pictures to `kpui-wgpu/build/window/`. The gallery must start
   without "kpui: ... drawing with Skia" on the console, redraw while a border is dragged, and
   stay sharp when moved to a screen with another scale. wgpu takes Vulkan where the driver
   has it; `$env:KPUI_WGPU_BACKEND = "dx12"` before the same commands checks D3D12, which
   machines without Vulkan draw with (with `--rerun` for the tests, which Gradle otherwise
   takes as done). On macOS `KPUI_RENDERER=gpu` still says it cannot draw there and falls
   back to Skia.
7. **Not expected to work yet:** on macOS `examples:native` and the native editor
   (`kpui-native` has no macOS target yet). On Windows both work: see
   [below](#kotlinnative-on-windows).

Whatever goes wrong becomes an issue with the OS, its version, the screen's scale and a
screenshot; a failure of the workflow links its run.

## Kotlin/Native on Windows

`kpui-native` and the native gallery (roadmap M6 part 6) are built on Windows itself, against
MSYS2's MinGW-w64 libraries; the bindings come from their headers, so Linux does not build the
Windows target of these two. Once, in PowerShell:

```powershell
winget install --id MSYS2.MSYS2 -e
```

```powershell
C:\msys64\usr\bin\bash.exe -lc "pacman -Syu --noconfirm; pacman -S --noconfirm --needed mingw-w64-ucrt-x86_64-freetype mingw-w64-ucrt-x86_64-harfbuzz mingw-w64-ucrt-x86_64-icu mingw-w64-ucrt-x86_64-libpng mingw-w64-ucrt-x86_64-sdl3 mingw-w64-ucrt-x86_64-pkgconf"
```

They are the `ucrt64` environment's. (`mingw64`, which the build used before, lost FreeType and
HarfBuzz at the end of 2026.) Their DLLs run on Windows' universal C runtime, the program itself on
msvcrt as Kotlin/Native's toolchain links it; that is safe as long as no `FILE*` and no memory to
free crosses from one to the other (`gradle/msys2.gradle.kts`). MSYS2 elsewhere than
`C:\msys64`: `-Pkpui.msys2=D:\msys64`. Then, with the property quoted (PowerShell splits it
otherwise):

```powershell
.\gradlew.bat "-Pkpui.allNativeTargets" :examples:desktop:screenshots :kpui-native:mingwX64Test
```

```powershell
.\gradlew.bat "-Pkpui.allNativeTargets" :examples:native:runReleaseExecutableMingwX64
```

The tests and the run task put `C:\msys64\ucrt64\bin` and wgpu-native's directory on `PATH`;
a program started by hand needs them there too. To hand the gallery to a machine without MSYS2, pack it:

```powershell
.\gradlew.bat "-Pkpui.allNativeTargets" :examples:native:windowsZip
```

`examples\native\build\dist\kpui-gallery-windows-x86_64.zip` holds `kpui-gallery.exe`,
`wgpu_native.dll` and the MSYS2 DLLs the program imports (read from its PE headers, and theirs
in turn), with their licences in `licenses\`: MSYS2's package database says which package each
DLL is from and which of its files are licence texts, and `licenses\README.txt` lists them with
where each package's sources are. The `native-windows` job of [the workflow](../.github/workflows/windows-macos.yml)
builds it, runs the tests of `kpui-native`, and starts the unpacked gallery with `--bench` and
only Windows' own directories on `PATH`. Fonts are found with DirectWrite, as Skia finds them
for the JVM on the same machine, so nothing reads `C:\Windows\Fonts` at the start: the gallery
shows its first frame in under a second. The gallery test
holds the native pictures to the JVM's screenshots of the same machine, which on Windows have
DirectWrite's glyphs, hinted otherwise than FreeType's: there it allows a mean of 0.6 per
channel and checks no single pixel. Screen readers reach the native windows through AccessKit's
Windows adapter (UI Automation): `accesskit.dll` goes into the zip and on the tests' `PATH`; see
[ACCESSIBILITY.md](ACCESSIBILITY.md).

The native editor is built the same way, and packed as the gallery is, into
`examples\editor\native\build\dist\kpui-editor-windows-x86_64.zip`:

```powershell
.\gradlew.bat "-Pkpui.allNativeTargets" :examples:editor:shared:mingwX64Test :examples:editor:native:windowsZip
```

```powershell
.\gradlew.bat "-Pkpui.allNativeTargets" :examples:editor:native:runReleaseExecutableMingwX64 "-PrunArgs=C:\path\to\project"
```

Its Windows parts are in `examples/editor/shared/src/mingwMain`: files through Win32 (a deleted
file goes to the recycle bin; a folder is watched with `ReadDirectoryChangesW`), language
servers and Git as programs over pipes, and the terminal's PowerShell (`pwsh` where it is
installed) at a pseudo-console, which Windows 10 has since 1809; without one the terminal
says it has no shell. Programs start through `winproc.def`, which hands each child only its
own handles. `mingwTest` checks them against the real system: junctions, read-only files,
names that differ only in case, Git for Windows' own `sh` for the shared Git tests, a console of
the size asked for that is typed at, resized and hung up on. The `native-windows` job runs them
and packs the editor too.
