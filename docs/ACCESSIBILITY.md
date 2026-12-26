# Accessibility

What kpui tells screen readers, how an app adds to it, and how to check it by hand (roadmap
M8). Screen readers reach kpui on Android (TalkBack), in native Linux windows (Orca, through
AT-SPI), in native Windows windows (NVDA and Narrator, through UI Automation), in the JVM's
window, and in a browser's page (as ARIA elements over the canvas). How it works inside is in [ARCHITECTURE.md](ARCHITECTURE.md), "Semantics".

## What an app gets without doing anything

- Elements that take clicks are buttons, text inputs are text fields, scroll containers are
  scroll views. Their texts become their label: a button reads "Save now", not "Save" and "now".
- What takes input inside a button comes after it, on its own: a tab's close button, the switch
  of a settings row, the call button of a contact. A switch, checkbox or slider in there without
  words of its own is read with the words of its row; a button there without any is left out, so
  give it a `label`.
- An element that takes clicks but has only such controls in it, as the dimmed page around a card
  that closes when clicked beside it, is not a button but a group. If it has texts too, say what
  it is: `role(Role.Dialog)` on the card has them read one by one.
- Texts outside such elements are read on their own, in the order they are in the tree.
- What lies behind an open `dialog`, `sheet` or other modal popover is not read until it closes.
- The components say what they are: `button`, `checkbox` and `radio` (with whether they are
  checked), `switch`, `slider` (with its value, and steps up and down), `textField` (with its
  placeholder as the label), `progressBar`, `heading`, the menu and its items, `menuBar`,
  `dialog`, `sheet` and `commandPalette`.
- Screen readers can press, toggle, step, scroll, type into text fields, close popovers and
  scroll an element into view.

## What an app adds

```kotlin
// A button that shows only an icon needs words.
button { icon(Icons.Close); label("Close") }

// A control whose label is a text beside it.
div { text("Volume"); slider(volume, style = { label("Volume") }) { volume = it } }

// An element of your own.
div {
    role(Role.Checkbox); checked(done); label(task.title)
    onClick { toggle() }
}

// An action besides the click; a value read as words and, for the desktop, as a number.
div {
    role(Role.Slider); valueText("$rating of 5"); rangeValue(rating.toFloat(), 0f..5f)
    onAccessibilityAction(AccessibilityAction.Increment) { rating++ }
    onAccessibilityAction(AccessibilityAction.Decrement) { rating-- }
}

// Something opened over the page that is no popover: what comes before it among its siblings is
// covered, so it is not read and Tab passes it by.
div { absolute(); inset(0.px); modal(); role(Role.Dialog); label(folder.name); apps(folder) }

// A text read as a heading.
text("Settings") { role(Role.Heading) }

// A message that comes by itself: a screen reader says it, wherever the user is reading.
// `snackbar` does so already.
div { liveRegion(); text(message) }

// A text the element draws itself, line by line: what is in view, with the caret.
div {
    focusable(); label("Notes")
    accessibilityText { AccessibilityText(shown, caret, caret, caretXs, lineStarts, lineBoxes) }
    onAccessibilitySelect { anchor, focus -> select(anchor, focus) }
}
```

`tree` and `tabBar` say what they are by themselves: tree items with their level, folded or
not, and selected; tabs selected. A row of your own list says so with `selected(true)`; a
focused list (`role(Role.List)`, `Tree`, `TabList`) hands the screen reader's focus to it.

Tests read the tree as text: `window.semantics().dump()` gives one line per node
(`Button "Save"`, `Checkbox "Agree" checked`), and `window.performAccessibilityAction(...)`
operates a node as a screen reader would. `ComponentsTest` and `WindowTest` do both.

## Checking with TalkBack (Android)

1. Install the gallery: `./gradlew :examples:android:assembleDebug`, then
   `adb -s <device> install -r examples/android/build/outputs/apk/debug/android-debug.apk`.
2. Turn TalkBack on (Settings → Accessibility → TalkBack, or on an emulator
   `adb -s emulator-5554 shell settings put secure enabled_accessibility_services
   com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService`).
3. Open the gallery. Check that:
   - touching an element puts the green focus frame on it and reads it ("Plus, button");
   - a double tap anywhere presses it (the counter goes up);
   - swiping right and left goes through the page in reading order, and the page scrolls when
     the next element is out of sight, in both directions;
   - the accent swatches read as "Blue accent, radio button, checked" and so on, the switches
     and sliders with their labels and values ("Volume, 40 %"), the checkbox and the radio
     buttons with their state;
   - in the text field, a double tap opens the keyboard and typed text is read back;
   - in the Overlays card, a menu reads as a menu of items, and the TalkBack back gesture
     closes it.

On an emulator without a window, `adb shell input` does not reach TalkBack (its events skip
touch exploration). The emulator console does: `adb -s emulator-5554 emu event mouse <x> <y> 0 1`
and `... 0 0` press and release a finger at a device pixel, and a row of such events with the
button held is a swipe.

What was checked so far (2026-12-03, Android 17 emulator, TalkBack): touching, double tap,
swiping forward and back through the gallery including scrolling, and that the tree Android
sees (`adb shell uiautomator dump`) has the roles, labels and states above.

## Checking with Orca (Linux, native)

A native program (`kpui-native`) tells AT-SPI about its windows through
[AccessKit](https://github.com/AccessKit/accesskit)'s library, `libaccesskit.so`, which it loads
when it starts: from next to the program, from the build (`build/accesskit/`) for tests and
debug builds, or where `LD_LIBRARY_PATH` says. Without it the program runs as before, and
screen readers see nothing of it. `./gradlew :examples:native:linuxTarball` packs it.

1. Run the gallery: `./gradlew :examples:native:runReleaseExecutableLinuxX64`.
2. Start Orca (`orca`, or Super+Alt+S on GNOME). Check that:
   - Tab moves through the controls and Orca reads each with its name, role and state: the
     counter's "+" as a button, "I agree to the terms" as a check box that is not checked, the
     sliders with their values;
   - Orca's flat review and its mouse review read the texts between them, in order;
   - Space or Enter presses a button and Orca reads the counter's new value when it is
     reviewed; checkboxes, switches and radio buttons read their new state;
   - the arrow keys move a focused slider, and Orca reads its new value;
   - in the text field "Your name", typed letters are echoed, the left and right arrows read
     the character the caret passes, Ctrl with the arrows reads words, and Shift with the arrows
     reads what is selected.

Without Orca, `kpui-native/scripts/check-atspi.sh` shows what AT-SPI sees and operates it as
Orca would, on a D-Bus session of its own (it leaves the desktop's settings alone):

```bash
./gradlew :examples:native:linkDebugExecutableLinuxX64
kpui-native/scripts/check-atspi.sh examples/native/build/bin/linuxX64/debugExecutable/kpui-gallery.kexe \
    --press "+:button" --press "I agree to the terms:check box" --set "Steps:slider=9"
kpui-native/scripts/check-atspi.sh examples/native/build/bin/linuxX64/debugExecutable/kpui-gallery.kexe \
    --lines 0 --type "Your name:entry=Ada Lovelace" --select "Your name:entry=4..12" --text "Your name:entry"
```

The second prints what AT-SPI's Text interface reads of the field: its characters, the caret,
the selection, the words and where the first character is. AccessKit reports caret and
selection for the focused field only, which is the one Orca reads; `--select` focuses it first.

What was checked so far (2026-12-04, Arch Linux, at-spi2-core 2.62, with the script above, not
yet with Orca itself): the gallery's tree with roles, names, states, values and positions;
pressing buttons, checkboxes and radio buttons; a slider set through AT-SPI's Value interface
moves one step towards the number. On 2026-12-09, the same way: a text field's text, words and
character boxes through AT-SPI's Text interface, text typed through EditableText, and the caret
and selection set and read back, also with a non-ASCII letter and an emoji in the text.

The editor (track E) is checked the same way; `KPUI_ARGS` holds a program's arguments:

```bash
./gradlew :examples:editor:native:linkDebugExecutableLinuxX64
KPUI_ARGS=path/to/App.kt kpui-native/scripts/check-atspi.sh \
    examples/editor/native/build/bin/linuxX64/debugExecutable/kpui-editor.kexe \
    --select "App.kt:entry=17..17" --text "App.kt:entry"
```

It prints the project tree (tree items, the open file selected), the tabs, and the code as a
multi-line entry named after the file, then its lines with the box of each line's first
character and the caret where it was set. Checked on 2026-12-11 that way, natively and on the
JVM. AccessKit 0.23.2 does not pass a tree item's level and folding on to AT-SPI, though kpui
gives them; the JVM window says "collapsed" for a folded folder, but no level.

## The JVM window (Orca, NVDA, VoiceOver)

A desktop window on the JVM (`dev.kpui.desktop.application`) gives its semantics to AWT, which
hands them to the platform's bridge: the Java Access Bridge on Windows (NVDA, JAWS; switched on
with `jabswitch -enable`), AWT's own on macOS (VoiceOver), and on Linux Java's ATK wrapper
(Orca), a package of its own (Arch: `java-atk-wrapper-openjdk`, Debian and Ubuntu:
`libatk-wrapper-java-jni`) that the JDK loads when its `accessibility.properties` names it, or
with `-Djavax.accessibility.assistive_technologies=org.GNOME.Accessibility.AtkWrapper`.

1. Install the ATK wrapper for the JDK that runs the gallery (25), and run it:
   `./gradlew :examples:desktop:run`.
2. Start Orca and check what the native list above checks: Tab, names, roles and states,
   pressing, a slider's arrow keys, and echo, caret and words in "Your name".

Without Orca, `kpui-core/scripts/check-atspi-jvm.sh` starts the gallery on a D-Bus session of its
own and prints and operates what AT-SPI sees, with the same arguments as the native script (the
window shows on the screen for a few seconds; Java's text fields are "text", not "entry"):

```bash
./gradlew :examples:desktop:installDist
kpui-core/scripts/check-atspi-jvm.sh --press "+:button" --press "I agree to the terms:check box"
kpui-core/scripts/check-atspi-jvm.sh --lines 0 --type "Your name:text=Ada Lovelace" \
    --select "Your name:text=4..12" --text "Your name:text"
```

What was checked so far (2026-12-09, Arch Linux, OpenJDK 25, java-atk-wrapper 0.44, with the
script, not yet with Orca itself): the gallery's tree with roles, names, states, values,
descriptions ("40 %") and positions; pressing buttons and checkboxes, with the changed names and
states sent as events; text typed through EditableText, also with a non-ASCII letter, sent as
a text change; the field's words and character boxes, caret and selection through the Text
interface; focus moved there, sent as the window's active descendant. Two limits are the ATK
wrapper's: it sets no value through AT-SPI's Value interface (it hands kpui none, so Orca's
arrow keys, which reach the slider as keys, are the way), and it cannot carry characters beyond
the BMP, such as emoji, either way: it hands Java's strings to D-Bus as Java's modified UTF-8,
which D-Bus rejects, and the program aborts. kpui sends U+FFFD for them on Linux instead, so a
screen reader reads 😀 as an unknown character. The Java Access Bridge and macOS were not
checked.

## In the browser (NVDA, VoiceOver, TalkBack in Chrome)

A page draws kpui into a canvas, which a screen reader sees as one picture. `BrowserWindow` lays
the window's semantics over it as invisible elements with ARIA roles, where each element is
drawn. A page cannot tell whether a screen reader runs, so until one does, the page holds only
a button that screen readers find first, "Turn on screen reader support"; pressing it builds the
elements. A page that knows better sets `BrowserWindow.screenReader = true`.

1. Serve the gallery: `./gradlew :examples:web:wasmJsBrowserDevelopmentRun`, open
   `http://localhost:8080/` (on a phone through `adb reverse tcp:8080 tcp:8080`).
2. Start the screen reader and move to the page's first element: "Turn on screen reader
   support, button". Press it.
3. Check what the TalkBack list above checks: reading in order, the counter's "+" pressed,
   checkboxes, switches, radio buttons and sliders with their states and values, headings by
   level, Tab moving the screen reader with the window's focus, and typing into "Your name".

Without a screen reader, Chromium's accessibility tree shows the same: DevTools, Elements,
Accessibility, or the DevTools protocol's `Accessibility.getFullAXTree`.

What was checked so far (2026-12-21, headless Chromium, no screen reader): the tree has the
gallery's roles, names, states, values and heading levels; a press and a focus from the tree
reach the window; Tab moves the page's focus with the window's; the mouse still reaches the
canvas.

## Checking with NVDA or Narrator (Windows, native)

On Windows the native program loads `accesskit.dll`, AccessKit's Windows adapter, which answers
UI Automation for the window: from next to the program (the zip has it) or from `PATH` (the run
task and the tests put `build\accesskit\<version>\lib` there). Without it the program runs
without a screen reader, as on Linux.

1. Run the gallery: `.\gradlew.bat "-Pkpui.allNativeTargets" :examples:native:runReleaseExecutableMingwX64`,
   or `kpui-gallery.exe` from the zip.
2. Start Narrator (Win+Ctrl+Enter) or NVDA, and check the same as with Orca above.
3. Without a screen reader, UI Automation itself shows the tree, in PowerShell while the gallery
   runs:

   ```powershell
   Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
   $A = [System.Windows.Automation.AutomationElement]
   $w = $A::RootElement.FindFirst("Children", (New-Object System.Windows.Automation.PropertyCondition($A::NameProperty, "kpui Gallery")))
   $w.FindAll("Descendants", [System.Windows.Automation.Condition]::TrueCondition) | % { $_.Current.ControlType.ProgrammaticName + " " + $_.Current.Name }
   ```

   On 2026-12-22 this listed the gallery's 92 nodes (buttons, check boxes, radio buttons, the
   to-do field) under the framework "kpui"; invoking "+" through its `InvokePattern` counted up,
   and its `ValuePattern` set the to-do field's text.

## Not done yet

- Text fields on Android tell their selection and take one from TalkBack, but do not yet move by
  character or word (TalkBack's movement granularities), and send no selection-changed events.
- Loose texts reach AT-SPI as names, not through its Text interface, so Orca reads them whole.
- The JVM window was checked on Linux only; with NVDA (Java Access Bridge) and VoiceOver it is
  untested, and on macOS Skiko may need `initializeCAccessible` for VoiceOver to find it. The
  native Windows host was checked through UI Automation, not yet with NVDA or Narrator
  speaking; the native macOS host comes with M6's part 6.
- Tab follows the order of painting, not the semantics tree (the same for the components).
- In the browser no screen reader itself was tried yet.
- The JVM window has no way to announce a live region (`liveRegion()`); Android, the browser and
  native programs on Linux do.
- A tree item's level and folding reach AT-SPI from the JVM window only in part (folding) and
  natively not at all, until AccessKit passes them on; Android has no level either.

See the roadmap, M8.
