---
name: verify
description: Verify a kpui change end to end - run the tests, render the gallery screenshots and look at them, and check the Android build. Use after any change to layout, painting, input, components or build files, and before committing.
---

# Verify a kpui change

Run the steps in order and stop at the first failure. Report what you ran and what you saw;
never report success for a step you skipped.

1. **Tests**

   ```bash
   ./gradlew :kpui-core:desktopTest :kpui-components:desktopTest
   ```

   On failure, read `*/build/test-results/desktopTest/*.xml` for the assertion and line.

2. **Screenshots**

   ```bash
   ./gradlew :examples:desktop:screenshots
   ```

   Then open every PNG in `screenshots/` with the Read tool and check them against the change:
   `gallery-light.png`, `gallery-dark.png`, `gallery-phone.png` (390 px wide, single column),
   `gallery-text.png` (scrolled to the Text card: Hebrew and Arabic read right to left, CJK and
   emoji are glyphs and not boxes, the last line ends in an ellipsis),
   `gallery-selection.png` (the name field holds "abc שלום def" with the first six characters
   selected: two highlights, "abc " and the two rightmost Hebrew letters, the caret between them),
   `gallery-composition.png` (the name field holds "東京で" and an input method's "にほんご",
   only the latter underlined, the caret after its second character; the greeting says "東京で"),
   `gallery-interaction.png` (focus ring on the first button, counter at -2),
   `gallery-menu.png` and `gallery-menu-dark.png` (the Overlays card's menu, opened above its
   button for lack of room below, "Duplicate" under the pointer, "Archive" faded, "Delete" red,
   one letter of each entry underlined), `gallery-submenu.png` and `gallery-submenu-dark.png`
   (the same menu with "Move to" open beside it and "Older" beside that, none over another),
   `gallery-dialog.png` (a dialog in the middle over a dimmed page), `gallery-tooltip.png`
   (a dark bubble above "Hover me"), `gallery-sheet-phone.png` and `gallery-sheet-phone-dark.png`
   (a sheet along the bottom edge, full width, rounded only at the top, over a dimmed page),
   `gallery-menubar.png` and `gallery-menubar-dark.png` (the Commands card's "File" menu open
   from its menu bar, "Duplicate note" under the pointer), `gallery-palette.png` and
   `gallery-palette-phone-dark.png` (the command palette, opened with Ctrl+Shift+P and filtered
   by "n", at desktop and phone width), `gallery-inspector.png` (the inspector after "+" was
   clicked once: the "+" button's box and the view that rendered).
   Look for clipped or wrapped text, overlapping boxes, missing borders and wrong colours.
   If the change is not visible in the gallery, add it to
   `examples/gallery/.../GalleryView.kt` or add a shot to `examples/desktop/.../Screenshots.kt`.

3. **Android**

   ```bash
   ./gradlew :examples:android:assembleDebug
   ```

   If the change touches `androidMain`, text, touch or insets and an emulator exists
   (`~/Android/Sdk/emulator/emulator -list-avds`), also run it:

   ```bash
   ~/Android/Sdk/emulator/emulator -avd <name> -no-window -no-audio -no-boot-anim -no-snapshot-save &
   adb wait-for-device && adb install -r examples/android/build/outputs/apk/debug/android-debug.apk
   adb shell am start -n dev.kpui.examples.gallery/dev.kpui.examples.android.MainActivity
   adb exec-out screencap -p > <scratch>/android.png     # then Read it
   adb shell input tap <x> <y>                            # device pixels
   adb emu kill
   ```

   If the change touches `androidMain`, touch, text input, insets or `examples/apps` and a phone
   or emulator is attached, run the phone regression check; it builds, installs with
   `install -r`, drives the launcher and starts every example activity:

   ```bash
   python3 examples/android/scripts/phone_check.py
   ```

   Every line must say PASS. Read the screenshots it names (in
   `examples/android/build/phone-check/<time>/`) before claiming the change works on a phone.

4. **Public API.** If a published module's public API changed on purpose, run
   `./gradlew updateKotlinAbi`, check the diff of `*/api/*.api` and add a line under
   "Unreleased" in `CHANGELOG.md`; `verify` fails on an API dump that is out of date.

5. **Everything at once** (what CI runs): `./gradlew verify`
