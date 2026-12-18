# Windows and macOS

kpui is developed on Linux. On Windows and macOS two parts of it can be used today: the JVM
desktop (AWT and Skiko, `dev.kpui.desktop`) and the Kotlin/Native libraries (`kpui-core`,
`kpui-components`, `kpui-gpu` for `mingwX64`, `macosArm64`, `macosX64`). Native windows, text
and the GPU renderer there are roadmap M5b and M6 part 6, deferred until a Windows machine and
a Mac are part of the work. This page says what checks those two parts, and what to look at
when one of those machines is at hand.

## What checks what

| Check | Where | Finds | Misses |
| --- | --- | --- | --- |
| Cross-compile with `-Pkpui.allNativeTargets` | Linux, every release | Kotlin/Native code that does not compile for Windows or macOS (Linux-only APIs in `desktopNativeMain`, a missing `actual`) | anything at run time |
| [The Windows and macOS workflow](../.github/workflows/windows-macos.yml) | GitHub's `windows-latest` and `macos-latest` (Apple silicon), nightly, by hand, or on a pull request with the label `os:windows-macos` | the build itself (`gradlew` and toolchains, Skiko's runtime per OS), paths and line endings, text and layout with Segoe UI and the Mac's fonts, the common tests as native programs of that OS | windows, input methods, screen readers, the GPU: the runners have no display worth testing and no GPU |
| The Windows test programs under Wine | Linux, by hand ([below](#windows-tests-under-wine)) | the common tests with Kotlin/Native's Windows runtime, in a minute and without a push | whatever Wine does differently from Windows |
| A real machine | [the checklist below](#on-a-real-machine) | windows, scaling, dark mode, keyboard, input methods, screen readers | — |

A virtual machine is no substitute for the last row: VirtualBox's 3D is too weak for D3D12 or
WebGPU, and macOS may run in a virtual machine only on Apple's hardware.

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
5. **The example apps:** `gradlew.bat :examples:desktop:runChat`, `runMusic`, `runLauncher`, and
   the editor with `gradlew.bat :examples:editor:desktop:run --args=README.md` (paths with
   backslashes and drive letters, a file with CRLF line endings).
6. **Not expected to work yet:** `KPUI_RENDERER=gpu` (M5b; it says so and falls back to Skia),
   `examples:native` and the native editor (M6 part 6; `kpui-native` is Linux only).

Whatever goes wrong becomes an issue with the OS, its version, the screen's scale and a
screenshot; a failure of the workflow links its run.
