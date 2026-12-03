# Accessibility

What kpui tells screen readers, how an app adds to it, and how to check it by hand (roadmap
M8). How it works inside is in [ARCHITECTURE.md](ARCHITECTURE.md), "Semantics".

## What an app gets without doing anything

- Elements that take clicks are buttons, text inputs are text fields, scroll containers are
  scroll views. Their texts become their label: a button reads "Save now", not "Save" and "now".
- Texts outside such elements are read on their own, in the order they are in the tree.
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

// An action besides the click.
div {
    role(Role.Slider); valueText("$rating of 5")
    onAccessibilityAction(AccessibilityAction.Increment) { rating++ }
    onAccessibilityAction(AccessibilityAction.Decrement) { rating-- }
}

// A text read as a heading.
text("Settings") { role(Role.Heading) }
```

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

## Not done yet

The desktop: AccessKit on the native hosts (UIA, NSAccessibility, AT-SPI) and the JVM window
(Java Access Bridge or AccessKit). Until then VoiceOver, NVDA and Orca see nothing of a kpui
window. See the roadmap, M8.
