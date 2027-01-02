# Working on the example apps

The example apps, a folder each in `src/commonMain/kotlin/dev/kpui/examples/apps`, written the
way an app developer would use kpui (KMP; hosted by `examples/desktop` and `examples/android`):

- on a phone every day: `launcher`, `phone`, `contacts`, `messages`, `gallery` (kpui Photos),
  `camera`, `notes`, `files`, `calculator`, `clock`, `calendar`, `health` (with `steps`),
  `weather`, `maps`, `pdf`, `settings`, and `statusbar` (part of the launcher)
- demos: `chat`, `isle`
- tools: `logs`, `db`, `viewer`, and `toolbox`, which opens them all

The root `AGENTS.md` applies; besides it:

- **Write down friction.** These apps exist to find where kpui is hard to use. When something
  needs a workaround, a guess or a look into the framework's code, add a numbered point to
  `FEEDBACK.md` (where it came up, the workaround, what would have helped); when a framework
  change resolves one, mark it *Done* there instead of deleting it.
- **Say what went wrong, and what now.** A message is for somebody who does not know what
  `ENOSPC` is: what did not work, then `reasonOf(e)` (`Reasons.kt`), never `e.message`; a failure
  whose words the app writes itself is a `SaidException`. A tap never does nothing in silence: on
  Android `startOrTell` (`OtherApps.kt`) starts another app or says that there is none. An empty
  page says what will come there or how to add the first one (`emptyPage`), and where trying again
  can help there is a button for it.
- **Nothing is lost by a stray tap.** What can be put back offers "Undo" for a few seconds
  (`snackbar`), without a question before. What cannot is asked first (`confirmDialog`): deleting for
  good, blocking somebody, signing out, a recording not sent. An editor that does not save by
  itself asks before it is left with changes, on the back swipe too (`discardChanges`).
- **The keyboard** (W10) is a module of its own, `examples/keyboard`, with its Android app in
  `examples/keyboard-android`, so that its APK carries no permission; its friction goes in this
  `FEEDBACK.md` too, its tests run with `./gradlew :examples:keyboard:desktopTest`.
- **Roadmaps.** The launcher has `docs/LAUNCHER-ROADMAP.md`, the messenger
  `docs/MESSENGER-ROADMAP.md`, the settings `docs/SETTINGS-ROADMAP.md`, the rest
  `docs/APPS-ROADMAP.md`. How releases and updates reach people is `docs/UPDATES-ROADMAP.md`.
- **Users read about the apps** in `site/guide/index.html`, most of them no developers: a new
  app, a new permission or a new server that an app asks belongs there too, in plain words.
- **Tests** are in `src/desktopTest` per app (`./gradlew :examples:apps:desktopTest`); drive
  them through `HeadlessWindow` by what is shown (`clickText`), not by coordinates.
- Run one on the desktop with `./gradlew :examples:desktop:runNotes`, `runLauncher`, `runMaps`
  and so on (the list is in `examples/desktop/build.gradle.kts`), or all of them from the toolbox, `runToolbox`; on a phone,
  `/android-device-check`.
- **A new app** gets a branch in `openApp` of `examples/desktop` (`Main.kt`), which returns its
  window, and a line in `ToolboxApps` (`toolbox/Toolbox.kt`) with its icon in `ToolboxIcons`,
  the drawing of its Android icon once more. In the toolbox it is one window among others of
  the same program: it must not end the program or count on being alone in it, and it ends
  what it started when its window closes (`whenClosed` in `openApp`: `pause()` where the model
  has one, then `release()`). The toolbox itself runs once per session: a second start hands
  over to the first, which shows its page again.
- **Isle** (`isle/`) is a second launcher, made to show what kpui can do: its own Android
  package (`examples/isle-android`), no home app, nothing shared with the launcher but the
  `AppCatalog` interface.
- **Off Java's classes** (roadmap M11, part 5). The apps in `movedApps` of the build file (the notes,
  the weather, the calculator, the clock, the calendar, the log viewer, the files, and the phone with its contacts, the
  messages with what reads a link's page, the camera, the PDF reader, the settings, the database client, the
  status bar, the health app and the step counter) and the files beside the apps' folders are common code: they take what they need of a
  system from `examples/platform` (files, requests, unpacking, work in the background, the clock, decimal
  numbers as `Decimal`, time zones as `Zone`, text in the web's encodings) and are built for Linux
  without a JVM too, where `examples/apps-native` has their programs. The compiler refuses `java.*`
  there; the few files of such an app that need the JVM lie in `src/jvmMain`. `movedFiles` names the single
  files of an app that has not moved which one that has needs (the maps' tiles under the weather's
  radar, the launcher's large clock, the store of folders under the
  calendars and the contacts' cards). A view of a moved app names what stays with the JVM by an
  interface (`CalendarAccount` for the calendar's sync, as `NotesAccount` for the notes'). The calendars
  from the web are common (`SubscribedCalendars`, fetched by `WebCalendarFetch` on `examples/platform`'s
  `httpGet`); only the client the JVM's desktop app and Android fetch them with stays there (`UrlCalendarFetch`). What reminds of
  events on a computer is common as well (`FolderReminders`, over `examples/platform`'s `Programs` and `HeldFile`), for
  the calendar with a JVM and the one without, which may have the same folder: the files in it, the lock and
  the words one start tells another (`CalendarStart`) are the same for both. The files' storage on a disk is common too
  (`DiskFiles`, on `examples/platform`'s `Disk`), and with it the rules: no path, link or zip entry leads out of
  the folder, a zip leaves room on the disk, the trash's layout. A new rule gets its test in `DiskFilesTest`, which
  runs over every `Disk` and both kinds of `Zips`. Only zip files are written and read twice, by Java's classes
  (`JavaZips`) and by `examples/apps-native/src/zip` (`OkioZips`), which this module's tests compile too, to hold
  it against Java's (`ZipTest`); what is wrong with a zip is said by both in `ZipTrouble`'s words. That a tapped
  file is never started is each host's to keep (`startsWhenOpened`). To move an app, add it
  to `movedApps`, give `examples/platform` what is missing with an adapter for every system, and
  add its program, or, where Linux has nothing yet to give it (calls, messages, a camera), a test in
  `examples/apps-native`'s `MovedAppsTest` that opens it there on what it makes up. Its tests that drive a window stay in `src/desktopTest`; those of its model alone
  go to `src/commonTest`, which runs on Linux and, through `examples/isle-web`, in a browser too
  (`ClockModelTest`, `CalculatorSumsTest`, `StepLogTest`, `ScreenTimeTest`, `CalendarOnEverySystemTest`, `WebCalendarsOnEverySystemTest`, `WebPagesTest`, `FilesOpenedTest`). What neither can see, the files and the
  drawing on Linux, is tested in `examples/platform` and `examples/apps-native`. `Decimal` and `Zone`
  are Java's `BigDecimal` and `TimeZone` on the JVM (`actual typealias`), so an app that has not moved
  hands its own to one that has; elsewhere they are written in Kotlin, and `examples/platform`'s tests
  hold them to Java's answers (`PlainDecimalAgainstJavaTest`, `ZonesAgainstJavaTest`).
- **The browser.** This module is a library for the JVM, yet `examples/isle-web` compiles part
  of it for the browser: the sources its build file lists (`appSources`), with stand-ins for
  the few classes of Java's library they use (`examples/isle-web/src/commonMain/kotlin/java`).
  A change that brings another Java class into one of those sources fails
  `./gradlew :examples:isle-web:compileKotlinWasmJs`: use Kotlin's own library there, or add
  to the stand-ins what is small and exact (`JavaStandInsTest` holds them to
  the JVM's answers; `java.math.BigDecimal` and `java.util.TimeZone` there are only other names for
  `examples/platform`'s `Decimal` and `Zone`). A new app gets an entry in its `WebApps.kt`, and with that a page of its own.
  Files below `/home` stay in the browser (`KeptFiles`); the rest of its `java.io.File` is the
  page's memory.
  The PDF reader's real documents there are drawn by PDF.js (`WebPdf.kt`, `kpui-pdf.mjs`), which
  `gradle/pdfjs.gradle.kts` fetches by version and checksum and no bundler touches: a new
  version means both lines there, a look at what `kpui-pdf.mjs` calls, and `WebPdfTest`.
- **The installer** (R12) reaches a phone in two ways behind `PhoneBridge`: `AdbBridge` runs the
  `adb` program, `DirectBridge` (`installer/adb`) speaks its protocol itself, in the browser over
  WebUSB. A change to the packets is held against what the real `adb` sent (`src/recordedTest`, run by
  `AdbProtocolTest` on the JVM and `WebInstallerTest` in the browser). Neither way ever uninstalls
  an app or installs a lower version.
- **Skins** (`kpui-skin`, `docs/SKINS.md`). All of the calculator's screens are drawn by the engine from
  a manifest, its own look too (`OWN_LOOK` in `CalculatorSkins.kt`). A new key gets a slot in
  `CalculatorContract`, whose version goes up, a line in `bind` and a place in every manifest that
  arranges its screen. The keys' ids are the slots' (`keypad.digit.7`, `tools.history`), also within the
  parts the app draws itself. `SkinTest` measures every skin in every mode.
  The phone's dial pad and call pages are the same (`PhoneSkins.kt`, `PhoneContract`): a new button of
  a call gets a slot, or takes another's place with `insteadOf`, and every skin is measured again by
  `PhoneSkinTest`. On Android the phone, its calls and the call page share one `SkinHost` (`PhoneCalls.skins`).
  The notes' list and an open note too (`NotesSkins.kt`, `NotesContract`, `NotesSkinTest`): what the app draws in
  a part takes its look from a role (`lookOf("card")`), and what hangs from a button goes into `holds`.
  The launcher's home screen, its edit mode and all apps too (`LauncherSkins.kt`, `LauncherContract`,
  `LauncherSkinTest`): it lies on the wallpaper (`behind`, `ink`, `veil`, `alpha`). The pages are ordered by
  numbers, so ask `LauncherView` for its boxes (`homeBox` and its like) and do not count heights by hand: a
  skin may have the dock at the side. Hosts take the colour of the status bar's signs from the view (`darkSigns`),
  not from the model.
- **Launcher on a real device.** The launcher may be someone's home screen: install with
  `adb install -r` only, never `pm clear` the package (its prefs hold the dock), and never
  switch the home app away without switching it back.
