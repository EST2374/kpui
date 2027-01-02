# Checking the apps' Android side

The example apps are tested in four places. Each is the cheapest one that can still show the
thing in question; a check goes to the first place in this list that can answer it.

| Where | Command | Takes | Shows |
| --- | --- | --- | --- |
| 1. kpui's own windows without a screen (`HeadlessWindow`) | `./gradlew :examples:apps:desktopTest` | seconds | Everything in common code: models, views, what a tap does, pictures. No Android at all. |
| 2. Simulated Android on the JVM (Robolectric) | `./gradlew :examples:android-shared:testDebugUnitTest` | seconds | What the Android side asks of the system and what it makes of the answers. |
| 3. An emulator | `/android-device-check`, `examples/android/scripts/phone_check.py` | minutes | The real system services of a plain Android: Telecom, the providers, notifications, a real app start. |
| 4. The phone (Galaxy S24) | the same, with the phone's serial | minutes, and the phone | The maker's Android, real radios and sensors, speed and battery. |

Most of an app is in common code and is checked in the first place. This page is about the
rest: the Kotlin in `examples/android/src/main`, which translates between an app's model and
Android.

## What the simulation is good for

Robolectric runs Android's own framework classes on the JVM and stands in for the system
behind them. The test decides what that system holds (which apps are installed, which SIMs, what
a provider answers, which permissions are granted) and afterwards asks what the app did to it
(which activity it started, which alarm it set, what it showed in a toast). That fits code whose
whole job is such a conversation:

- **Intents to other apps:** which one is started, in which order they are tried, and what the
  user is told when none answers (`OtherAppsTest`).
- **Alarms and jobs:** what is set, when, of which kind, and that it is taken back
  (`ClockAlarmsTest`).
- **Providers:** contacts, the calendar, the call log, blocked numbers; rows in, the app's own
  types out, and a refusal read as the app means it (`CallLogAndContactsTest`, `CalendarsTest`,
  `SimsAndBlockedNumbersTest`). Robolectric brings no contacts or calendar store: the test
  makes one up with `Tables`, which answers each path with the rows it was given.
- **Files between apps:** which files an intent brings, whose they are, and what the app's own
  provider hands out and refuses (`SharedFilesTest`).
- **Notifications:** the words, the channel, the number they are posted and taken back under
  (`AppNotificationsTest`).
- **Writing to the stores:** the rows and values a new contact and a new event are handed over
  with (`WritingTest`; `Tables` writes down what is inserted and deleted). What the real store
  makes of them stays with the devices.
- **Permissions and roles:** what the app does while one is missing; who holds a role
  (`PhoneSettingsTest`).
- **The phone's settings:** quiet hours as Android's rules and back, values read from
  `Settings` and from sticky broadcasts (`PhoneSettingsTest`).
- **Widgets:** that the home screen gets a picture and when the widget asks to be woken
  (`WidgetsAndChosenAppsTest`); how the picture looks is `HeadlessWindow`'s and the phone's.
- **Apps the user chose:** in which app an intent opens (`WidgetsAndChosenAppsTest`). The
  shadow fails on an intent for a package that is not installed: keep to installed ones.
- **The wallpaper:** where the launcher puts it for a page, the taps and drops it passes on,
  the blur it asks of its window, the tone it reads from Android's colours
  (`SystemWallpaperTest`; Robolectric keeps the commands, a shadow of the test's own the
  offsets). That a picture moves, a live wallpaper answers and a phone blurs is the devices'.

## What stays with the emulator and the phone

The simulation answers what the test told it to. Where the question is what Android really
does, it cannot help:

| What | Why not simulated | Where |
| --- | --- | --- |
| Calls: Telecom, `InCallService`, call screening, audio routes | Telecom's own rules are the thing in question | emulator (`adb emu gsm ...`), then the phone with real calls |
| SIMs that send and call, the mailbox, MMS | operators | the phone |
| Camera, video codecs, export | hardware and its drivers | emulator for the flow, the phone for the result |
| The keyboard as an input method | the conversation with real text fields of other apps | emulator (`typing_check.py`), the phone |
| The launcher's accessibility service, the status bar overlay, notification listeners | system services bound by the system | emulator, the phone |
| Drawing: `KpuiView`, GPU, 3D, insets, the system bars | pixels and the compositor | `HeadlessWindow` for kpui's pixels, a device for Android's |
| Start time, frames, memory, battery | measurements | the phone, always with the battery number |
| Samsung's (or any maker's) own behaviour | not in Robolectric's Android | the phone |

A feature usually has both kinds: the translation is simulated, and one run on a device shows
that Android takes it. The pull request says which was done.

## Writing a simulated test

The tests are in `examples/android-shared/src/test/kotlin`, in the package of the code they
test (`dev.kpui.examples.android`), so they reach what is `internal`.

```kotlin
@RunWith(RobolectricTestRunner::class)
class ClockAlarmsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))

    @Test
    fun theNextAlarmIsAnAlarmClock() {
        AndroidClockPlatform(app).wakeForAlarm(at)
        assertEquals(at, alarms.peekNextScheduledAlarm()!!.triggerAtMs)
    }
}
```

- The Android version is set in `src/test/resources/robolectric.properties`; a test about
  another version says `@Config(sdk = [...])`. Robolectric downloads its copy of each version
  from Maven Central on the first run (about 200 MB each, kept in `~/.m2`). Where Maven Central
  refuses, `-Pkpui.robolectricRepo=https://...` names another mirror of it.
- Test the classes that translate (`AndroidSims`, `AndroidClockPlatform`, `startOrTell`), not
  activities with a `KpuiView`: what a view shows is checked without Android, in common code.
- Say in the test's comment what is left for a device, so nobody takes a green simulation for
  a check on a phone.
- Where Robolectric has no stand-in for a provider, give its rows to `Tables.at(authority)`,
  in the order the real one would return them (it neither filters nor sorts); where the app
  also writes or calls, write those few calls as a `ContentProvider` in the test (`PhoneList`),
  with the refusals of the real one.
