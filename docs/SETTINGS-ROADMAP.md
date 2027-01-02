# Settings roadmap

kpui Settings (W9 in [APPS-ROADMAP.md](APPS-ROADMAP.md)) lists the phone's settings with their
state. When this was planned (2026-12-20), a tap on almost any of them left kpui for the system's
page, which on the S24 is Samsung's settings app. The maintainer wanted that to end: a setting
should be changed where it is shown, and a jump into Samsung's settings should be the exception
that the row announces, not the rule. That is how it is now for everything the tiers A and B
below allow (SE1 to SE4, SE6); left are the check of every page on the S24 (SE0) and the
decision about Shizuku (SE5).

An app cannot simply become Android's settings: most switches of the system are guarded by
permissions that only the system's own apps hold. This roadmap therefore sorts every page that
jumps today by what kpui needs to change it itself, and builds the pages tier by tier, from
what any app may do to what needs a one-time unlock.

## The tiers

- **A · Public API.** Normal app permissions, runtime permissions with the system's dialog, and
  small system dialogs that stay over kpui (Bluetooth's "turn on?", a role request, an
  uninstall confirmation). Nothing to unlock.
- **B1 · An access the user grants once on the phone.** A "special app access" that the system
  grants on its own page, reached once per access through U1 with a page before it that says
  why: *Modify system settings* (`WRITE_SETTINGS`), *Do not disturb access*
  (`ACCESS_NOTIFICATION_POLICY`), *Usage access* (`PACKAGE_USAGE_STATS`). After that one visit
  the setting is changed in kpui for good.
- **B2 · An unlock from the computer.** `WRITE_SECURE_SETTINGS` (protection `development`)
  granted once with `adb shell pm grant`, which survives reboots and updates but not an
  uninstall; or a shell process kpui talks to (Shizuku, started through wireless debugging),
  which can do what `adb shell` can: `svc`, `cmd wifi`, `cmd uimode`, `cmd role`, `pm`.
  Device owner belongs here in theory, but needs a phone without accounts (in practice a
  factory reset) and is left out.
- **C · Only for system apps or root.** Signature or privileged permissions with no shell
  route, or things Android keeps in its own UI by design (the lock screen, accounts, the
  update). These rows keep opening the system's page, marked as such.

What the S24 says (read with adb on 2026-12-20, nothing changed): Android 17 (API 37), One UI
9.0 (`ro.build.version.oneui` 90000), build S928BXXS6EZK1. kpui holds the home, dialer and SMS
roles; they grant phone, contacts and audio permissions but nothing about settings. The
package has no `WRITE_SETTINGS` (`appops` reports no operations), no
`WRITE_SECURE_SETTINGS`, and no Shizuku is installed; there is no device owner. Every
`Settings.ACTION_*` the app uses resolves on One UI, including the two without a public name
(`android.settings.ZEN_MODE_SETTINGS`, `android.settings.DARK_THEME_SETTINGS`), and the four
panels (Wi-Fi, internet, NFC, volume) open `com.android.settings/.panel.SettingsPanelActivity`.
The default apps page is Google's permission controller, not Samsung's.

## Every page that jumps today

The 21 rows of `PhoneSetting`, with what each tier would let kpui do. "Shell" is Shizuku (or
adb) from B2; "secure" is the adb-granted `WRITE_SECURE_SETTINGS`. Entries marked *check*
are believed to work but have to be tried on the S24 first (SE0).

### Connections

| Row | A · public | B1 · granted once | B2 · unlock | C · stays a jump |
| --- | --- | --- | --- | --- |
| Wi-Fi | State; the networks around with signal and security (`getScanResults`, location is granted); the current network's details; the Wi-Fi panel as a sheet over kpui | — | On and off, joining a network with its password, forgetting one (shell: `cmd wifi`) | Saved networks of other apps, without B2 |
| Bluetooth | State; turning it on through the system's small dialog (`ACTION_REQUEST_ENABLE`, since `enable()` fails for apps from API 33); paired devices, a scan and pairing a new one (runtime permission "Nearby devices"); the phone's Bluetooth name | — | Turning it off; connecting and disconnecting a paired headset (shell, *check*) | Connecting audio profiles, without B2 (`BLUETOOTH_PRIVILEGED`) |
| Mobile data | State (`isDataEnabled`), SIM and carrier names | Data used per day and per app (`NetworkStatsManager` with usage access) | On and off (shell: `svc data`); roaming (secure, *check*) | Managing SIMs and eSIM profiles, preferred network type |
| Aeroplane mode | State | — | On and off (shell: `cmd connectivity airplane-mode`, which the S24 already obeys in tests); writing the setting with secure alone does not tell the radios | Without B2 |
| NFC | State; the NFC panel as a sheet | — | On and off (shell: `svc nfc`) | Without B2; the payment default (a role page) |
| Location | State | — | On and off (secure: `location_mode`, *check* on Android 17; shell: `cmd location set-location-enabled`) | Which other apps may use it |

### Sound and display

| Row | A · public | B1 · granted once | B2 · unlock | C · stays a jump |
| --- | --- | --- | --- | --- |
| Volume | Sliders for ring, media, notifications, alarm and calls (`setStreamVolume`) | Changing the ring volume while Do not disturb is on (DND access) | — | — |
| Sound and vibration | Ring, vibrate (`setRingerMode`); the list of ringtones (`RingtoneManager`) with a preview | Silent (DND access); setting the ringtone, notification and alarm sounds; vibrate while ringing (`WRITE_SETTINGS`, *check* each key) | Samsung's vibration intensities (One UI keys, *check*) | Samsung's sound effects and Dolby Atmos |
| Do not disturb | State | On and off, priority only, alarms only (`setInterruptionFilter`); kpui's own schedules as `AutomaticZenRule`s | — | The system's and Samsung's own modes (Sleep, Modes and routines) |
| Brightness | Adaptive or not (read) | Level and adaptive (`SCREEN_BRIGHTNESS`, `SCREEN_BRIGHTNESS_MODE`); screen timeout; auto-rotate; font size (*check* `FONT_SCALE`) | Display size (shell: `wm density`) | One UI's extra brightness, eye comfort, refresh rate |
| Dark mode | State; the kpui apps can follow a choice of their own (`setApplicationNightMode`, API 31) | — | System-wide only with a shell (`cmd uimode night`): secure `ui_night_mode` does not apply live (emulator, SE0) | Without B2 (`setNightMode` wants `MODIFY_DAY_NIGHT_MODE`); One UI's schedule |

### Phone

| Row | A · public | B1 · granted once | B2 · unlock | C · stays a jump |
| --- | --- | --- | --- | --- |
| Battery | Charge, charging, temperature, health, voltage, charge cycles (`ACTION_BATTERY_CHANGED`, `EXTRA_CYCLE_COUNT` from API 34) | Screen time per app as a stand-in for use per app (usage access) | Power saving on and off (secure: `low_power`, *check*); Samsung's battery protection (One UI key, *check*) | Real use per app (`BatteryStatsManager` is system API) |
| Storage | Free and total; what photos, videos, music and documents take (MediaStore, all-files access is granted); emptying every app's cache through the system's dialog (`StorageManager.ACTION_CLEAR_APP_CACHE`) | Size per app (`StorageStatsManager` with usage access) | Clearing one app's data (shell: `pm clear`) | — |
| Language | The language list (read); the kpui apps' own language (`LocaleManager.setApplicationLocales`); choosing the keyboard (`showInputMethodPicker`) | — | The system's languages (shell, `CHANGE_CONFIGURATION`, *check* the route); enabling a keyboard (shell: `ime enable`) | Other apps' languages, without B2 |
| Date and time | Time, zone, whether both are automatic (read) | 24-hour clock (`TIME_12_24`) | Automatic time and zone on and off (secure: `auto_time`, `auto_time_zone`); setting the zone by hand (shell, *check*) | Setting the time by hand (`SET_TIME`) |
| About phone | Model, Android and One UI version, security patch, build, uptime; the phone number (runtime permission) | — | The device name (secure: `device_name`) | IMEI and serial number; the software update (Samsung's updater keeps its page) |

### Apps

| Row | A · public | B1 · granted once | B2 · unlock | C · stays a jump |
| --- | --- | --- | --- | --- |
| Default apps | Asking for a role in the system's dialog (home, SMS, phone, browser, call screening); the default browser (read through `resolveActivity`) | — | Who holds every role, giving a role to another app or back (shell: `cmd role`) | Without B2; the assistant |
| Notifications | Whether the kpui apps may post (read), asking for it (`POST_NOTIFICATIONS`, until refused twice); the channels with their state (read); in-app switches that decide what each kpui app posts at all (U2) | — | — | Changing a channel's sound or importance: the channel's own page (`ACTION_CHANNEL_NOTIFICATION_SETTINGS`), not the whole app's; other apps' notifications |
| Permissions | Every permission of kpui with its state; asking for one in the system's dialog; giving one back (`revokeSelfPermissionsOnKill`, API 33) | — | Granting and revoking for any app (shell: `pm grant`/`pm revoke`) | Special accesses (all files, exact alarms, B1's three): each its own page for kpui alone, the one place a grant must be given on the system's screen |
| All apps | The installed apps with icon, version and install date; uninstalling through the system's confirmation (`REQUEST_DELETE_PACKAGES` is granted) | Size and screen time per app (usage access) | Force stop, clearing data, disabling (shell: `am force-stop`, `pm clear`, `pm disable-user`) | Another app's info page, without B2 |
| All settings | — | — | — | Stays a jump by definition: the way out to everything kpui does not show |

Not in the list yet, but on the first page of Samsung's settings and used: wallpaper (A,
`SET_WALLPAPER`, and the launcher already reads it), hotspot (A for a local-only one; B2 for
tethering), screen timeout and auto-rotate (B1, above under brightness), accessibility (B2:
secure `enabled_accessibility_services`), developer options (B2), lock screen, biometrics,
accounts and Samsung's own features (C).

## Counting jumps

The goal is measurable: the rows whose main action (the switch, the slider, the list) still
leaves kpui. Today 21 of 21.

| After | Main action still a jump | Rows that still jump |
| --- | --- | --- |
| Today | 21 | all |
| SE2 (tier A) | 12 | Wi-Fi (as a sheet), mobile data, airplane mode, NFC (as a sheet), location, sound (silent, ringtone), DND, brightness, dark mode, language, date and time, all settings |
| SE3 (B1) | 8 | Wi-Fi, mobile data, airplane mode, NFC, location, dark mode, language, all settings |
| SE4 (secure) | 7 | Wi-Fi, mobile data, airplane mode, NFC, dark mode (`ui_night_mode` does not apply live), language, all settings |
| SE5 (shell) | 1 | all settings |

## Steps

- [ ] SE0 Measure on the S24 · Depends on: — · the pages, SIM cards and ten keys measured on the S24; the entries the script does not write are open
- [x] SE1 Pages, controls and the access model · Depends on: U1, U4
- [x] SE2 Everything tier A allows · Depends on: SE1 · done; the cache dialog empties only shared storage, as Android allows
- [x] SE3 The three accesses granted once (B1) · Depends on: SE1 · `WRITE_SETTINGS` (font size and the sounds too), DND and usage access done, per-app data and screen time on the battery page too, and kpui's own schedules
- [x] SE4 The unlock from the computer (B2, `WRITE_SECURE_SETTINGS`) · Depends on: SE1, SE0 · built; dark mode moved to SE5
- [x] SE5 A shell: Shizuku (B2) · Depends on: SE4 · decided and built 2026-12-23, checked on the S24 2026-12-24; the rest of its list open
- [x] SE6 What stays a jump, shown honestly · Depends on: SE2 · the row's arrow, "More in Android's settings", the narrowest pages and the rows of what stays Android's

Work order: SE0 and SE1 first, SE2 and SE3 in parallel (they touch different pages), then
SE4. SE5 waited for the maintainer's decision on Shizuku (below). SE6 can go in with SE2.

### SE0 · Measure on the S24

- Try every entry marked *check* on the S24 before code depends on it. The shell may write
  any key, an app with `WRITE_SETTINGS` only the public keys of `Settings.System`, so the B1
  keys are tried from a small debug build with that access granted (`appops set
  dev.kpui.examples.gallery WRITE_SETTINGS allow`), each written once and read back. The B2
  keys are written with `adb shell settings put secure|global` and watched for whether the
  system follows (the location icon, the dark theme without a restart, power saving in the
  quick settings).
- Each write changes the maintainer's phone: ask first, note the old value, put it back after.
- Record the results in a table here; a key that One UI ignores moves to C (or to SE5).
- **The script (2026-12-23):** `examples/android/scripts/settings_measure.py --serial <phone>`
  asks the phone which activity answers each page kpui opens (AOSP's, Google's or Samsung's)
  and notes every key kpui reads or writes, without changing anything. With `--write` it
  writes each key once from the shell, reads it back, compares it with what the system shows
  (the display's brightness, rotation, font scale, the timeout, location, battery saver, the
  night mode) and puts the old value back, asking before each key. The report is a set of
  tables for this section, in `examples/android/build/settings-measure/`. On the emulator
  (Android 17) all 33 pages answer, and every key the system shows follows the write, except
  `ui_night_mode`, as found below; everything was put back.
- **On the S24 (SM-S928B, Android 17, One UI 9.0, 2026-12-23), reading only:** all 33 pages
  answer, each with the first intent kpui tries, so no row falls back. All but three are
  activities of the settings app, which on Samsung keeps AOSP's package name
  (`com.android.settings`) and is Samsung's own: the panels for Wi-Fi, internet, NFC and the
  volume, the four pages where an access is granted for kpui alone, a kind of notification,
  and the rest of the rows. The software update is Google's (`gms/.update.SystemUpdateActivity`),
  the default apps the permission controller's. SIM cards is the one to look at: One UI answers
  `MANAGE_ALL_SIM_PROFILES_SETTINGS` with `telephonyui/.netsettings.NoPermissionSimCardMgrActivity`,
  whose name says it may refuse an app; if it does, SIM cards should try the operator's page
  first on Samsung. The keys read as expected (brightness 42 in adaptive mode, the night mode
  on, location on).
- **On the S24, writing (2026-12-24, with the maintainer's yes for the run):** ten keys written
  once and put back; adaptive brightness was left out. The system follows six at once:
  `screen_brightness` (the display went from 0.16 to 0.66), `screen_off_timeout`,
  `accelerometer_rotation`, `font_scale`, `location_mode` and `low_power`. `time_12_24`,
  `auto_time` and `auto_time_zone` keep the value; the script has nothing to watch for them.
  `ui_night_mode` is kept but not followed, as on the emulator, so dark mode needs the shell on
  One UI too. Two keys changed along with the written ones and did not go back by themselves:
  `screen_auto_brightness_adj` (a brightness set in adaptive mode moves the adaptive curve) and
  `low_power_sticky`. They were put back by hand, and the script does it now. SIM cards,
  tapped in kpui Settings the same day, opens Samsung's SIM manager with everything on it: the
  page refuses nobody, whatever its name says, so the row stays as it is.
- **On the emulator (Pixel 8 image, Android 17, 2026-12-21), with the first build of SE1 to
  SE4:** the volumes change from their sliders (media 5 of 15 to 12 of 15); "Modify system
  settings" opens on kpui's own page (`com.android.settings/.spa.SpaActivity`), and once
  given the brightness slider writes the setting (25 % gave 6, as AOSP's curve says), the
  screen timeout and auto-rotate change, and a timeout changed with `adb shell settings put`
  shows on the open page by itself. With `WRITE_SECURE_SETTINGS` granted by adb, location
  turns off and on from kpui (`cmd location is-location-enabled` follows). Once, right after
  turning it off, a second tap a second later did not turn it on and the page did not follow
  a change from the shell either; it did not happen again in three more tries. Power saving
  could not be tried: the emulator counts as charging, where Android keeps it off. Everything
  was put back after.
- **Dark mode (emulator, Android 17, 2026-12-21):** `MODIFY_DAY_NIGHT_MODE` is
  `signature|privileged|role`, so adb cannot grant it. `settings put secure ui_night_mode 1`
  is stored but not applied: `cmd uimode night` still answered "yes" and the screen stayed
  dark (the value was 2 before and was put back). So the system's dark mode needs a shell
  (`cmd uimode night yes|no`, SE5) and stays a jump until then; the One UI check on the S24 is
  still open but cannot make it a B1 or B2 setting, since the service ignores the key until
  the next boot either way.

### SE1 · Pages, controls and the access model

- `PhoneSetting` grows from a row into a page (U4's navigation inside the app): a row shows
  the main control (switch, slider, choice) in the list, and a tap opens kpui's own page with
  the rest. The search keeps finding rows and also the items of the pages.
- `PhoneSettings` learns to change: `suspend fun change(setting, value): Boolean` beside
  `open`, and `fun control(setting): Control`, where `Control` is `Change` (kpui changes it),
  `Unlock(grant)` (it could after a grant: `WriteSettings`, `DoNotDisturb`, `UsageAccess`,
  `SecureSettings`, `Shell`, or a runtime permission) or `Elsewhere` (only the system's page).
  The name avoids U1's existing `Access`.
- A row whose control is `Unlock` shows its state and one line "Can be changed here after
  …"; the tap opens a page that explains the grant once (U1's way) and then the one system
  page that grants it, or for B2 the command to run.
- Changes from outside arrive without a restart: a `ContentObserver` on the setting URIs and
  the system's broadcasts (Wi-Fi, Bluetooth, airplane mode, ringer, DND) call `resume`, so the
  switch moves when the quick settings change it. This also answers part of FEEDBACK apps 122.
- `SamplePhoneSettings` gets `change`, a `control` per setting and a configurable set of
  grants, so the tests cover each tier on the desktop; the screenshots show one page of each.
- **Built.** `Knob` (seventeen of them, each with its page, kind and the `Grant` it needs),
  `Control`, `Change`, `PhoneSettings.change/grants/supports/unlock/watch`, and in the model
  `nav` with `SettingsScreen.List`, `Page` and `Unlock`, `tap`, `change` (the screen follows at
  once and goes back when the phone refuses), `control` and `pause`. Changes from elsewhere
  are read once they rest for 250 ms, so a dragged slider is not pulled back. A row whose
  setting has a page shows a chevron, one with a main switch (Bluetooth, location, Do not
  disturb) the switch once it works, and one that leaves kpui an arrow out of a box; every
  page ends with "More in Android's settings". Twelve new cases in `PhoneSettingsTest`, five
  new screenshots (`settings-volume`, `settings-brightness-locked`, `settings-brightness-dark`,
  `settings-battery`, `settings-unlock-dark`).

### SE2 · Everything tier A allows

- Pages for volume (five sliders), sound (ring and vibrate, the ringtone list with previews),
  battery, storage (the breakdown and the cache dialog), about phone, kpui's permissions
  (ask, give back), kpui's notifications (state, asking, the in-app switches), all apps
  (list, uninstall), Bluetooth (on through its dialog, paired devices, scanning and pairing)
  and Wi-Fi (the networks around and the current one's details).
- Wi-Fi's and NFC's switches open their panel, a sheet over kpui, until SE5; the row says so.
- Each page asks for a runtime permission only when its part is used ("Nearby devices" when
  the scan starts), through U1.
- **Built in part.** Volume (five sliders), sound (ring, vibrate; silent leads to Do not
  disturb access), Bluetooth (on through the system's dialog after "Nearby devices", off
  through its page), battery (charge, temperature, health, voltage, cycles), storage (free,
  used, in all) and about phone (model, Android, One UI from `ro.build.version.oneui`,
  security patch, build). Left: the storage breakdown and the cache dialog, kpui's
  permissions and notifications, all apps, Bluetooth's devices and Wi-Fi's networks.
- **The lists built (2026-12-21).** Wi-Fi lists the networks around, the strongest access point
  of each, with the one connected first and "Scan again"; joining one opens Android's panel.
  Before the list the page says what stands in the way: the Wi-Fi off, location not allowed
  (with "Allow location") or off (with "Turn location on" once SE4's grant is there).
  Bluetooth lists the paired devices with their kind and searches for others for twelve
  seconds (`BLUETOOTH_SCAN` with `neverForLocation`, asked only then); a tap on one found asks
  the system to pair. Notifications says whether the kpui apps may notify (asking for it, or
  Android's page once refused for good) and lists the kinds (channels) with their group and
  state, each opening Android's page for it. Permissions lists the groups kpui asks for (only
  those its manifest declares and this Android has at runtime) with "Allow", or "Give back"
  (`revokeSelfPermissionsOnKill`, Android 13: taken at the next start, as the page says).
  All apps lists the apps with a launcher entry, found by any word of their name, each with
  a page of its own: version, installed, updated, package, and "Open", "Uninstall" (not for
  system apps; Android asks) and Android's page for it. The lists follow changes made
  elsewhere (the Wi-Fi turned off, a device paired) and are read again when kpui comes back.
  Eleven new cases in `PhoneSettingsTest`, six new screenshots (`settings-wifi`,
  `settings-bluetooth-dark`, `settings-notifications`, `settings-permissions`,
  `settings-all-apps-dark`, `settings-app`). On the emulator: the Wi-Fi list after allowing
  location, Bluetooth after allowing nearby devices, and its search. Left: the storage
  breakdown, the cache dialog, the ringtone list, and a network's details (Android gives an
  app only the current one's).

### SE3 · The three accesses granted once (B1)

- `WRITE_SETTINGS`: brightness (level and adaptive), screen timeout, auto-rotate, the sounds,
  the 24-hour clock, font size if SE0 confirms it.
- Do not disturb access: DND on, priority only, alarms only, silent; kpui's own schedules.
- Usage access: size, screen time and data per app on the storage, battery, mobile data and
  all-apps pages.
- Brightness needs a curve: the setting is 0 to 255 (One UI may use its own range, SE0
  measures it) while the system's slider is not linear; kpui's slider has to match what the
  quick settings show, or two sliders disagree.
- **Built for the first two.** `WRITE_SETTINGS`: brightness with AOSP's curve
  (`BrightnessCurve`), adaptive brightness, screen timeout, auto-rotate, the 24-hour clock. Do
  not disturb access: off, priority only, alarms only, total silence, and silent for the
  ringer. Each grant is a page that says what it allows and opens the system's page for kpui
  (`ACTION_MANAGE_WRITE_SETTINGS` with the package, `ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS`).
  Left then: usage access, font size, and kpui's own schedules. While adaptive brightness is on,
  the slider's setting is what the light sensor starts from on AOSP; One UI may treat it
  otherwise (SE0).

- **Usage access built (2026-12-21).** `Grant.UsageAccess` leads to Android's page for it
  (`ACTION_USAGE_ACCESS_SETTINGS`, for kpui where the phone opens it so); kpui reads it as the
  `GET_USAGE_STATS` app op. With it, all apps can be ordered by name, size or today's screen
  time, each app's page shows its app, data and cache (`StorageStatsManager`, the cache split
  out of the data so the three add up) and its screen time today and in the last seven days
  (`UsageStatsManager`, the visible time from Android 10), and the storage page lists the five
  biggest apps after its facts. Without it the three places say what it would show and lead to
  its page. Five new cases in `PhoneSettingsTest`, three new screenshots
  (`settings-apps-size-dark`, `settings-storage`, `settings-storage-usage-access`; `settings-app`
  shows the sizes now). On the emulator only the way to it was tried (the storage page's note
  and the grant's page): another session was using the emulator. Left: per-app battery and
  mobile data, font size, and kpui's own schedules.
- **Sounds, the storage's parts and the font size built (2026-12-22).** The sound page lists
  the ringtone, the notification sound and the alarm sound with the one set; each opens the
  phone's own list (`RingtoneManager`, "Silent" first), which opens on the one set. A tap
  plays the sound on the stream it rings on and sets it, as the system's list does
  (`setActualDefaultRingtoneUri`, "Modify system settings"); without the grant it still plays
  and says what is missing. Leaving the list stops it. With usage access the storage page
  shows what takes the space as a bar and a row per part: apps (what the listed apps take
  with their data), pictures, videos, audio, other files (`queryExternalStatsForUser`) and
  the system, the rest of what is used. Font size is a choice of the system's five sizes
  (`FONT_SCALE`, "Modify system settings"); AOSP takes the write and every app gets the new
  size at once. Five new cases in `PhoneSettingsTest`, two new screenshots (`settings-sound`,
  `settings-tones-dark`; `settings-storage` shows the parts). On an emulator of its own
  (Android 17): the ringtone set, played on `USAGE_NOTIFICATION_RINGTONE` and stopped on the
  way back; the storage's parts (536 MB apps, 1.5 GB system of 2.1 GB used); the font size
  written as 1.15 and drawn larger; all set back afterwards. One UI's font sizes and its own
  sounds are still to be checked on the S24 (SE0). Left: per-app battery and mobile data,
  kpui's own schedules.
- **Data per app, the battery's apps, the network's details and the cache dialog built
  (2026-12-22).** With usage access each app's page shows what it sent and received in the
  last 30 days over mobile data and over Wi-Fi (`NetworkStatsManager.querySummary` by uid,
  every SIM at once), and the mobile data page lists the five apps that used the most of it.
  Android tells only itself how much battery each app drew (`BatteryStats` needs a system
  permission), so the battery page lists the five apps longest on the screen today and says
  why it is not the drain. The Wi-Fi page starts with the network the phone is on: name
  (with location, as Android asks), signal, speed, band, security (Android 12), IP address,
  router and DNS (`WifiInfo` and the Wi-Fi network's `LinkProperties`). The storage page leads
  to Android's dialog that empties the apps' caches (`ACTION_CLEAR_APP_CACHE`); it needs "All
  files access" (`Grant.AllFiles`, its page opened for kpui), and Android lets it empty only
  the caches in shared storage, so the row counts those (`externalCacheBytes`, Android 12) and
  not an app's own, which only Android's page of the app empties. Five new cases in
  `PhoneSettingsTest`, two new screenshots (`settings-mobile-data-dark`, `settings-battery`;
  `settings-wifi` shows the details). On an emulator of its own (Android 17): the details
  (AndroidWifi, 2.4 GHz, 10.0.2.16, router 10.0.2.2), 164 MB over Wi-Fi for the Play Store,
  the battery's list, the mobile data page's note that no app used any, and the cache dialog
  after granting all files access; all set back afterwards. Left: kpui's own schedules.
- **kpui's own Do not disturb schedules built (2026-12-23).** The Do not disturb page lists
  kpui's schedules, each with its days, times and what it lets through, switched on and off in
  place, and "Add a schedule". A schedule has a screen of its own: its name, its days, the start
  and the end on one dial (an end before the start is on the next day) and priority only,
  alarms only or total silence. Android keeps each as an automatic rule of kpui's
  (`addAutomaticZenRule`, `TYPE_SCHEDULE_TIME` from Android 15) that names kpui's settings as
  the page to change it, so Android's own list of modes shows it and opens kpui for it. An app
  may not hand its rule to the system's schedule provider: Android 17 drops it as the owner
  (tried on the emulator), so nothing would switch it. kpui switches it itself
  (`setAutomaticZenRuleState`) and wakes at the next start or end with an exact alarm, on the
  clock app's `USE_EXACT_ALARM`, set again after a restart, an update and a change of the
  clock (`QuietScheduleReceiver`). The times are worked out in common code
  (`QuietSchedule.activeAt`, `minutesToChange`). Eight new cases in `PhoneSettingsTest`, two
  new screenshots (`settings-dnd`, `settings-schedule-dark`).

### SE4 · The unlock from the computer (B2, `WRITE_SECURE_SETTINGS`)

- Declare `WRITE_SECURE_SETTINGS` in the manifest (lint calls it protected; it is granted by
  adb, never by the system). An "Unlock from a computer" page shows the one command and checks
  the grant on `resume`:
  `adb shell pm grant dev.kpui.examples.gallery android.permission.WRITE_SECURE_SETTINGS`.
- Then: location, power saving, automatic time and zone, the device name, roaming and dark
  mode as far as SE0 found them to work.
- The grant is lost when the package is uninstalled, which also happens when the S24 gets a
  build signed with another key (laptop and PC differ): the restore checklist gains one line.
- **Built.** The manifest declares it, the unlock page shows the command with a button that
  copies it, and location (`location_mode`), power saving (`low_power`) and the automatic
  time and zone change once it is granted. Dark mode does not follow `ui_night_mode` (SE0)
  and moved to SE5.

### SE5 · A shell: Shizuku (B2, a decision first)

- Shizuku runs a process with the shell's rights, started on the phone itself through
  wireless debugging (no computer after the first pairing). kpui would call it through the
  Shizuku API (a library, MIT: a new dependency, stated in the PR) and offer it only
  when Shizuku is installed and running.
- It unlocks the rest: Wi-Fi on and off and joining networks, Bluetooth off, mobile data,
  airplane mode, NFC, dark mode, the system's languages, roles for other apps, force stop,
  clearing and disabling apps, and the display size.
- Costs: one more app on the phone, a restart of Shizuku after every reboot (without root it
  does not survive one), wireless debugging switched on for that, and the shell's rights in
  one app. The alternative without Shizuku is kpui speaking the adb protocol to the phone's
  own wireless debugging itself, as Shizuku's starter does: no extra app, but much more work.
- **Decided (2026-12-23):** the maintainer said yes to Shizuku.
- **Built (2026-12-23).** `Grant.Shell` and five knobs that need it: Wi-Fi, mobile data, airplane
  mode, NFC and dark mode, each a switch in its row and on its page. With the shell Bluetooth
  also turns off here, and on without the system's dialog. The rows change only where the
  Shizuku app is installed; without it they stay the jumps they were, and nothing advertises
  it. Installed but stopped, or not allowed yet, the page says "Needs Shizuku, running" and
  leads to Shizuku's own question or to its app. Location, power saving and the automatic time
  no longer need a computer: with Shizuku running, "Unlock with Shizuku" on their page has the
  shell run the same `pm grant`, which then stays without Shizuku.
- **How:** the libraries `dev.rikka.shizuku:api` and `:provider` 13.1.5 (MIT, Maven Central) in
  the Android example only. Shizuku starts `ShellService` in a process with the shell's rights;
  it takes one call, a command with its arguments and no `sh` in between, and ends with kpui.
  The commands are Android's own: `svc wifi|data|nfc|bluetooth enable|disable`,
  `cmd connectivity airplane-mode` (Android 11), `cmd uimode night` (Android 10).
- **Checked on the emulator (Android 17) with Shizuku 13.6.0:** it starts, asks, and kpui follows
  at once; Wi-Fi, mobile data, airplane mode, Bluetooth and dark mode went off and on from
  their rows, and the unlock without a computer went through. Stopping Shizuku while kpui shows
  takes the switches away; after starting it again they are back when kpui next comes to the
  front. Shizuku was started over adb there and on the S24, not over wireless debugging.
- **Checked on the S24 (Android 17, One UI 9.0, 2026-12-24):** Shizuku's question, then Wi-Fi,
  mobile data, airplane mode, Bluetooth, NFC and dark mode on and off from their rows, each
  followed by the system at once. `svc nfc` does not work there: it calls itself the package
  "android", and the NFC service refuses that of the shell with a SecurityException. kpui then
  uses `cmd nfc enable-nfc` and `disable-nfc persist`.
- **Expect one question of Android's:** while wireless debugging is on, which Shizuku starts
  through, Android asks "Allow wireless debugging on this network?" when Wi-Fi comes back, also
  after kpui's own switch. "Always allow on this network" should end it (untried).
- **Left of the list above:** joining networks, the system's languages, roles for other apps,
  force stop, clearing and disabling apps, the display size.

### SE6 · What stays a jump, shown honestly

- A row whose action leaves kpui says so before the tap: a small arrow and "Opens Android's
  settings", so it is never a surprise.
- The jump goes to the narrowest page there is: a channel's page instead of the app's, kpui's
  own special access page instead of the list, Wi-Fi's panel instead of Wi-Fi's page.
- C rows stay jumps for good: the lock screen and biometrics, accounts, the software update,
  SIM management, setting the time by hand, Samsung's own features, and "All settings" as
  the way out.

Built (2026-12-23). The list has rows for what stays Android's, each with the arrow out of a
box and its own words for the search: SIM cards under Connections, accessibility and the
software update under Phone, and a group "Security and privacy" with the lock screen and
biometrics, privacy and accounts. Each opens the narrowest page Android answers: the list of
SIMs (`ACTION_MANAGE_ALL_SIM_PROFILES_SETTINGS`, the operator's page before Android 12), the
system update (`android.settings.SYSTEM_UPDATE_SETTINGS`, the page about the phone where no
one answers it), security, privacy and the accounts. Do not disturb access opens kpui's own
page of it (`android.settings.NOTIFICATION_POLICY_ACCESS_DETAIL_SETTINGS` with kpui's package,
which AOSP answers) instead of the list of every app, as the other accesses already did, and
each access page is tried, not looked up, since Android 11 hides the settings' activities from
apps. All checked on the emulator (Android 17): every row lands on its page. Privacy has had a page
of kpui's own since 2026-12-29, the check of X5 in [ROADMAP.md](ROADMAP.md). Samsung's own
features stay behind "All settings" until SE0 measures the S24.

## Risks

- **One UI.** Samsung keeps settings of its own beside AOSP's (brightness range, battery
  protection, vibration intensities) and may ignore or override an AOSP key it replaced; a
  One UI update can rename them. SE0 measures, and every value kpui writes is read back: a
  write that does not stick shows the system's page instead of a switch that lies.
- **Android versions.** Each version has closed a route: Wi-Fi's switch for apps in 10, hidden
  settings for apps targeting 12, Bluetooth's switch in 13. The app targets the newest SDK, so
  every new Android needs SE0 again; what stops working falls back to the system's page, never
  to a broken control. Panels may go the same way.
- **The unlocks.** Samsung's Auto Blocker, when on, blocks commands over USB and so B2's
  grant; a reinstall drops `WRITE_SECURE_SETTINGS`. Shizuku stops at every reboot.
- **Power over the phone.** B2 gives the kpui package rights no ordinary app has. Only the
  settings app uses them, each change is one the user made on screen, and nothing runs in the
  background with them.
- **Device owner and root** are not part of the plan: device owner needs a phone without
  accounts and is hard to undo, and root on the S24 trips Knox (Samsung Wallet and secure
  folder are gone for good).
