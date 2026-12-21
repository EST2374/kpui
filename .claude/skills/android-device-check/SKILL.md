---
name: android-device-check
description: Check a kpui change on an Android emulator or a real phone - build the APK, install it without losing app data, start the right activity, take and read screenshots, and optionally measure start time, frames and memory. Use when a change touches androidMain, touch, text input, insets or the example apps, or when asked to test or measure on a phone.
---

# Check on an Android device

1. **Pick the device by name.** A phone and an emulator may both be attached; never rely on
   adb's default. `adb devices -l`, then `export ANDROID_SERIAL=<serial>` (or `adb -s` on every
   call; in zsh use a function, `S(){ adb -s "$ANDROID_SERIAL" shell "$@"; }`, since `$S` does
   not word-split). `unauthorized` means the owner must accept the USB prompt: ask them.
   Without a device, start an emulator:
   `~/Android/Sdk/emulator/emulator -list-avds`, then
   `~/Android/Sdk/emulator/emulator -avd <name> -no-window -no-audio -no-boot-anim -no-snapshot-save &`.

   **Let the maintainer watch.** With the
   [android-screen](https://github.com/EST2374/android-screen) plugin installed, open its live
   view before testing (its skill says how: a `launch.json` entry and `preview_start`); the
   device's screen then shows in the desktop app's browser pane beside the conversation. Send
   taps through it (`screen_view.py tap/swipe/text/key`) so they show as rings, and say each step
   with `screen_view.py note "..."`. The S24 is mirrored only when the maintainer asks.

2. **Build from a current branch.** A real phone may run the launcher as its home screen. Merge
   `origin/main` into the branch first, so the install does not take back fixes already on main.
   `./gradlew :examples:android:assembleDebug` (or `assembleRelease`, signed with the debug key,
   for measurements; a release build has no `run-as`).

3. **Install without losing data:** `adb install -r <apk>`. It has to be signed with the key of
   the installed app: on a machine other than the maintainer's laptop, build with
   `KPUI_DEV_KEYSTORE_BASE64` or `KPUI_DEV_KEYSTORE` set (docs/UPDATES-ROADMAP.md, R0). On
   `INSTALL_FAILED_UPDATE_INCOMPATIBLE` stop and ask for the key; never uninstall. Never `pm clear`
   `dev.kpui.examples.gallery` and never delete its `shared_prefs`. Right after an install the
   process is gone and Home may briefly show another launcher: wait ~3 s and check
   `dumpsys activity activities | grep topResumedActivity` before tapping.

4. **Start an activity** with `am start -n dev.kpui.examples.gallery/dev.kpui.examples.android.<Activity>`
   (`MainActivity`, `ChatActivity`, `MusicActivity`, `PhoneActivity`, `MessagesActivity`,
   `GalleryActivity`, `LauncherActivity`). Not `monkey`: it injects a random event.

5. **Look.** `adb exec-out screencap -p > <scratchpad>/shot.png`, then Read it. Take a screenshot
   before every tap; stop when it shows something other than the kpui app (the owner may be
   using the phone). Taps are in device pixels: scale coordinates from the shown image.
   `input text` bypasses the input method; to test IME paths, type on the real keyboard.
   Never type a PIN or password; ask the owner to unlock.

6. **Regression run.** `python3 examples/android/scripts/phone_check.py` does steps 2–5 on its
   own for the known phone bugs: it refuses a checkout without `origin/main`, installs with
   `install -r`, opens the drawer, checks the keyboard on a first and a second tap (#114), checks
   the search results for overlap and clipping (#113, #115) through the accessibility tree, and
   starts every example activity, failing on a crash. `--no-build` checks what is installed,
   `--serial` picks the device. It stops when another app is in front. Its screenshots can show
   the owner's contacts: keep them in the build folder, never attach or publish them. When a
   phone-only bug is fixed, add a check for it there.

7. **Measure (when asked).** Keep the screen on with `svc power stayon usb` and restore it.
   - Start: kill the process, `am start -W`; for a cold start read `Displayed ... +NNNms`
     from logcat.
   - Frames: `dumpsys gfxinfo dev.kpui.examples.gallery reset`, do the gesture, then
     `dumpsys gfxinfo dev.kpui.examples.gallery framestats`.
   - Memory: `dumpsys meminfo dev.kpui.examples.gallery`.
   - A scripted drag needs `input motionevent DOWN/MOVE/UP`; each call takes ~200 ms.
   Put the numbers in the matching roadmap's measurements table.

8. **Leave it as found.** Restore every setting you changed (`font_scale`, rotation, stay-on,
   home activity), and shut down an emulator you started (`adb emu kill`).
