# Updates roadmap

How people who use the launcher and the apps get them and their new versions, and what an update
must keep; the Linux shell too (R13). Planned 2026-12-19; what is built is marked in each item.

## Where things stand

As of 2026-12-30, three apps are out through the project's own F-Droid repository: the calculator
(0.1.0), the clock and the photos (both 0.1.0 on 2026-12-29 and 0.1.1 a day later, the first
update and the first release that ran from the merge of its pull request to the repository with
one approval as the only step by hand). The launcher is next and waits for the move of the
maintainer's own phone (R4); the calendar, the maps and the notes are built, and when they come
is not decided. The development APK is still what runs on that phone.

Not every example becomes an app people install: the animation viewer, the music player, the log
viewer and the database tool are there to try and to measure kpui, and are never released or
packaged (the maintainer's decision of 2026-12-30).

How it stood when this was planned (2026-12-19), which says why each item is there:

- Every app is an activity of one APK, `examples/android`, with the id
  `dev.kpui.examples.gallery` ([APPS-ROADMAP.md](APPS-ROADMAP.md), "Where the code goes").
- `versionCode` is `1` and `versionName` `0.1.0`, and neither ever changes.
- The release build is signed with the debug key of the machine that built it, "an example is
  never published" (`examples/android/build.gradle.kts`). A build from another machine (the
  cloud, CI, a second laptop) has another key, and `adb install -r` refuses it with
  `INSTALL_FAILED_UPDATE_INCOMPATIBLE`; the only way past that is to uninstall, which loses the
  home screen, the settings and the roles.
- The only way a new version reaches a phone is `adb install -r` from a developer's machine.
  The release workflow and [RELEASING.md](RELEASING.md) publish the libraries to Maven Central
  and nothing for Android.
- What is already right: the launcher's layout is saved under a version line and reads its
  older versions (H1, `LauncherLayout`); the clock arms its alarms again on
  `MY_PACKAGE_REPLACED`; H14's first-start guide does not come back after an update.

X1 ([ROADMAP.md](ROADMAP.md), track X) says where the apps should go: F-Droid, one package per
app, a signed release per tag, and a repository of the project's own until F-Droid has accepted
them. This roadmap is the way from the one test APK to that, and the rules an update follows
once people other than the maintainer depend on the apps.

## Rules for every update

1. **Never at the cost of data.** An update installs over the installed app, never after an
   uninstall. Android allows that only with the same signing key and a higher `versionCode`,
   so the key and the version numbers are guarded like the data itself (R1).
2. **The phone stays usable during the update.** The launcher's process ends while it is
   replaced; Android starts the default home again. The messages and phone apps are not
   replaced during a call, and a message that arrives during an install must not be lost (R5).
3. **What Android keeps is kept.** Roles (home, SMS, dialer), permissions, bound widgets,
   pinned shortcuts, notification channels, alarms and jobs survive an update. Each app still
   arms its alarms and jobs again on `MY_PACKAGE_REPLACED`, as the clock does, since a new
   version may schedule differently.
4. **Forward only.** Android refuses a lower `versionCode` without an uninstall, so a broken
   release is fixed by the next one, never by going back. Stored formats are migrated forward,
   and the file before a migration is kept once as `<name>.v<old>`.
5. **Older code never destroys newer data.** A store that finds another version than its own
   (a newer one after a debug build installed with `-d`, a restored backup) or a text it cannot
   read keeps a copy of it once before it first writes over it, and a file that is only added to
   is never written afresh in another version's place. It reads what it understands meanwhile.
6. **No update check without the user (X4).** The apps make no request to learn about updates.
   F-Droid's client does that; an update check inside a kpui app (R8) is off
   until the user turns it on.
7. **One signature everywhere.** The project's own repository, GitHub Releases and F-Droid's
   main repository serve APKs with the same signature (R2, R10), so a person can switch between
   them without uninstalling.

## Status

- [x] R0 A project debug key, so that builds from every machine install over each other
- [ ] R1 Release identity: application ids, the release key, version numbers · Depends on: — · built for the first four apps, the calendar, the maps and the notes
- [x] R2 Signed, reproducible release builds from CI per tag · Depends on: R1
- [ ] R3 The project's own F-Droid repository, and GitHub Releases · Depends on: R2 · in use since 2026-12-29; adding it in F-Droid's client on a phone is left
- [ ] R4 From the test APK to the released apps, without losing anything · Depends on: R1, H11 · built for the first four apps, to be done on the maintainer's phone
- [ ] R5 Inside the apps: migrations, "What's new", re-arming · Depends on: R1 · begun
- [x] R6 Upgrade checks: every release installed over the one before · Depends on: R2, R5 · the messages and phone apps get theirs with their release
- [ ] R7 A beta channel · Depends on: R3
- [ ] R8 An update check in the launcher (maybe) · Depends on: R3, H11
- [ ] R9 Apps and the backend: versions that stay compatible · Depends on: backend B4 · built, a look at it on a phone is left
- [ ] R10 F-Droid's main repository (completes X1) · Depends on: R2, R3, X4 · prepared, waits for F-Droid's six months in public
- [ ] R11 Google's developer verification: the apps registered before it reaches Europe · Depends on: R1, R2
- [ ] R12 The apps from a computer, over the cable · Depends on: R3 · the web page is out, the program is a prototype
- [ ] R13 The Linux shell through the distributions' package managers · Depends on: — · put off by the maintainer on 2026-12-30; the toolbox and the editor get packages too when it comes

Work order: R0 at once, it is small and stops the reinstalls between machines. R1 needs the
maintainer's decisions (below) and comes before any public build, since application ids and
keys cannot change later. Then R2, R3 and R5 together, R6 before the first release that someone
other than the maintainer installs, R4 when the maintainer moves their own phone over. R7 to
R10 follow. R12 is needed before Google's check reaches Europe in 2027, since it is then the way
onto most phones without registering (R11); R13 can start at any time.

## Decisions for the maintainer (R1)

These cannot be changed once a build is out, so they are made before the first one.

- **Application ids.** Decided on 2026-12-20: `dev.kpui.<app>`, so `dev.kpui.launcher`,
  `dev.kpui.photos`, `dev.kpui.messages`, `dev.kpui.phone`, `dev.kpui.clock`, ... (the code's
  package, short). The alternative was `io.github.est2374.kpui.<app>`, the Maven namespace.
  `dev.kpui.examples.gallery` stays the development APK with every app inside.
- **One version per app or one for all.** Decided on 2026-12-21: one version per app
  (`launcher-v1.2.0`), by the maintainer's rule: one version for apps that depend on each other
  and change together, one per app for apps that are used on their own, grow at different
  speeds or are released on different cycles. The kpui apps are installed one by one (X1), each
  has its own roadmap and pace, and the messages and phone apps are released later and more
  carefully than the launcher (APPS-ROADMAP.md's risk order). What they share (kpui, the code
  in `examples/apps`) does not tie them together: an app is released when its own changes are
  ready, with whatever kpui `main` holds then. F-Droid keeps versions per app too. Tags of this
  form do not match the libraries' `v*` trigger. The development APK keeps `kpui.version`.
- **Which apps go first.** Decided on 2026-12-21, after the risk order of APPS-ROADMAP.md:
  launcher, calculator, clock, photos; messages and phone once they have been the maintainer's
  defaults for some weeks without a lost message or call.
- **Where the apps are offered.** Decided on 2026-12-28: at first only through F-Droid, that is
  the project's own repository (R3) and later F-Droid's main one (R10). The GitHub Releases stay,
  as the place the repository and F-Droid take the APKs from, but the site does not offer them
  for download, and the apps' page names F-Droid's clients only. A computer that installs over
  the cable (R12) takes its APKs from the same repository.
- **Where the release key lives.** Decided and done on 2026-12-21: the maintainer made it once
  on their own machine, never in a cloud session or CI. One key for all apps (it lets them trust
  each other with signature permissions later): a PKCS12 keystore, alias `kpui-release`, RSA
  4096, valid 10,000 days. Its password is in the maintainer's password manager, the keystore
  file is attached to the same entry and kept in an offline copy, and CI gets both as the
  secrets `ANDROID_RELEASE_KEYSTORE` (base64) and `ANDROID_RELEASE_KEYSTORE_PASSWORD` once R2's
  release workflow needs them. Every release is checked against the certificate's SHA-256:

  `B8:5C:51:BB:24:56:3E:F5:2A:8D:2D:7F:50:AF:46:0B:38:7C:CD:FD:A4:1F:F9:E4:15:B7:7C:F1:16:81:5A:21`

  Losing the key means no update ever again for everyone who installed.

## Items

### R0 · A project debug key

- One key signs the development APK's debug and release builds on every machine: the laptop's
  `~/.android/debug.keystore`, which signed the maintainer's current install, so that the next
  build from the cloud or CI installs over it.
- It is not committed. A debug key is harmless for most apps, but this APK holds the SMS and
  phone roles on a daily phone, and whoever has its key can build an update that replaces them.
  Each machine gets it as a file or a secret instead.
- The scripts say what to do when the phone's install has another key, instead of leading to
  an uninstall.
- **Done** (2026-12-20). `examples/android/build.gradle.kts` signs with `KPUI_DEV_KEYSTORE` (a
  path; also `kpui.devKeystore` in `local.properties` or as a Gradle property, `~` allowed) or
  `KPUI_DEV_KEYSTORE_BASE64` (the file itself, for a cloud environment's secret), with a debug
  keystore's password and alias unless `KPUI_DEV_KEYSTORE_PASSWORD`, `KPUI_DEV_KEY_ALIAS` and
  `KPUI_DEV_KEY_PASSWORD` say otherwise. Without them a build uses the machine's debug key, as
  before. `phone_check.py` stops on `INSTALL_FAILED_UPDATE_INCOMPATIBLE` and names the setting.
  Checked: the APK's certificate (`apksigner verify --print-certs`) is the given keystore's for
  each of the three ways, for debug and release, and the machine's again without them.
- Left for the maintainer: nothing changes on the laptop, whose debug key is the key. The
  cloud environment gets `KPUI_DEV_KEYSTORE_BASE64` (the output of `base64 -w0
  ~/.android/debug.keystore` on the laptop) as a secret, and CI the same once it builds APKs.

### R1 · Release identity

- One Gradle module per released app (`apps-android/launcher`, ...) or one module with product
  flavors, each with its own `applicationId`, manifest (only the activities and permissions of
  that app) and icon. Shared Android code moves out of `examples/android` into a library module
  so both the development APK and the released apps use it.
- `versionCode` from the version: `major * 1_000_000 + minor * 1_000 + patch * 10`, the last
  digit for betas (R7). A build check fails when it is not above the last released one.
- The release signing config reads the keystore from environment variables in CI and from
  `local.properties` on the maintainer's machine; nothing of it in the repository. APK signature
  scheme v2 and v3, so that the key can be rotated later (`apksigner rotate`, a lineage) without
  breaking updates.
- `dependenciesInfo { includeInApk = false; includeInBundle = false }`: F-Droid rejects the
  encrypted dependency block that AGP adds for Google Play.
- The kpui version and the app's version reach the feedback report (`Feedback.version`).
- **Begun** (2026-12-21) with the development APK: its `versionName` is `kpui.version` and its
  `versionCode` comes from it by the rule above (`0.2.0-SNAPSHOT` is 2000; it was 1, so the
  first such build installs over the phone's), and the feedback reports name that version on
  Android and the desktop instead of a fixed "0.1.0". `phone_check.py` explains
  `INSTALL_FAILED_VERSION_DOWNGRADE` (a checkout older than the install) instead of leaving an
  uninstall as the way out.
- The keyboard (APPS-ROADMAP.md, W10) is the first app with an id of its own,
  `dev.kpui.keyboard`, in its own module `examples/keyboard-android`: a permission belongs to a
  whole package, and the keyboard must have none. It still builds with the development key; the
  versionCode rule and that key are shared with the gallery APK in
  `gradle/android-dev-app.gradle.kts`, where the release config of this item can join them.
- **Built** (2026-12-22) for the first four apps: `examples/released-apps`, one module with a
  product flavor per app, gives `dev.kpui.launcher`, `dev.kpui.calculator`, `dev.kpui.clock` and
  `dev.kpui.photos`.
  - The code and the resources are the development APK's: `examples/android-shared` builds
    `examples/android/src/main` as a library that both use. The files stay where they are, since
    moving them would conflict with every branch that changes them.
  - `src/<app>/AndroidManifest.xml` has only that app's activities and permissions. None of the
    four asks for `INTERNET`; the calculator asks for nothing. `check<App>ReleasePermissions`,
    part of every build, fails when a library brings a permission in or when an activity differs
    from the one in the development APK's manifest; since 2026-12-31 also when an app whose store
    text promises no internet access has `INTERNET` from anywhere, when a permission's
    `maxSdkVersion` is not the one written, and when a library exports something to other apps.
  - R8 takes out what an app cannot reach (names are kept, so crash reports stay readable): the
    APKs have 260 to 390 KB, and the calculator holds no SMS code.
  - `src/<app>/version.properties` has the app's `versionName` and `versionCode`; the build
    checks the rule above. Feedback reports name kpui's version and the app's.
  - A release build is unsigned, unlike planned above: the key never gets near Gradle, which runs
    the code of every plugin and dependency. `apksigner` signs the finished APK (R2). A debug
    build has the id `dev.kpui.<app>.dev`, so that it never takes the place of a release.
  - What an app leaves out works without it: the launcher's clock opens the kpui clock where it
    is installed and the phone's otherwise, and the status bar's gear opens Android's settings.
    Without the right to manage all files the launcher knows the wallpaper's tone only as a
    whole, not behind the status bar.
- **Built** (2026-12-24) for the calendar, the maps and the notes: `dev.kpui.calendar`,
  `dev.kpui.maps` and `dev.kpui.notes`, in the same way. When they are released is not decided.
  - They are the first with `INTERNET`: the maps for the map, the search and the routes; the notes
    and the calendar for the user's own kpui server, and the calendar for calendars from the web.
    The notes and the calendar ask no server for anything before the user adds one.
  - The calendar rings by itself. An event that rings like an alarm goes through the clock's code,
    so the ringing screen, its service and the receiver that arms it again after a reboot are in the
    calendar's APK too, without the clock's own screens. With `dev.kpui.clock` beside it, each
    rings what was set in it.
  - It opens a place in the maps app chosen in the launcher, else in `dev.kpui.maps`, else in any
    other; and the released launcher's date opens `dev.kpui.calendar` before the phone's calendar.
  - The notes and the calendar each sign in to a kpui server for themselves. The contacts of a
    server come with the contacts app, not with these.
- Left: the keyboard moves in here with a version of its own (it has no permissions to
  lose), and the other apps when their turn comes.

### R2 · Release builds from CI

- A workflow `apps-release.yml` on tags `<app>-v*`: the app's tests, `assembleRelease`, signing,
  `apksigner verify --print-certs` against the certificate's SHA-256 pinned in the repository.
- Reproducible: pinned JDK, Gradle and SDK build tools, no timestamps or machine paths in the
  APK. A second build in the same workflow must give the same unsigned APK (`apksigcopier
  compare`); F-Droid needs that to ship the project's signature (R10).
- **Begun** (2026-12-20) with the development APK: two builds of the same commit, one of them
  in a fresh worktree elsewhere and neither from Gradle's build cache, differed only in
  `META-INF/version-control-info.textproto`, where AGP writes the commit (or "no valid git found"
  in a worktree or a source tarball). The release build leaves it out (`vcsInfo.include =
  false`) and the dependency block for Google Play is off (`dependenciesInfo`); since then the
  two APKs are the same byte for byte. `examples/android/scripts/reproducible_check.py` does
  that comparison and CI's `android-reproducible` job runs it on every pull request.
- A GitHub Release per tag with the APK, its SHA-256 and the changelog of that version.
- Changelogs and store texts in the fastlane layout F-Droid reads:
  `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt`, in English and German.
- **Built** (2026-12-22): `.github/workflows/apps-release.yml` runs on `launcher-v*`,
  `calculator-v*`, `clock-v*`, `photos-v*` and those of the later apps; started by hand on a
  branch it tries a release without the key.
  - The first job checks the tag against `version.properties`, that the `versionCode` is above
    every released one, and the texts of both languages with their lengths; it refuses a commit
    that is not on `main`, runs the tests, and builds the APK twice without any cache. The two
    must be the same file, byte for byte.
  - The second job alone has the key, as secrets of the environment `apps-release`, and runs no
    part of the build. `scripts/release.py sign` signs with schemes v2 and v3 and checks id,
    version and certificate against `release-certificate.sha256`; then it makes the GitHub Release
    with the APK, its SHA-256 and the changelog in both languages.
  - `reproducible_check.py` compares the released apps too, so CI does on every pull request.
  - The texts are in `examples/released-apps/src/<app>/fastlane/metadata/android/<locale>`.
  - Checked with a key made for it: signing works, and the wrong certificate is refused.
- **Automated** (2026-12-29), since the first release had too many steps by hand: the maintainer
  decides what goes out and approves the signing, and nothing else is done by hand.
  - `release.py bump <app> major|minor|patch|<version>` (several apps at once) starts the branch,
    sets both lines of `version.properties` by the rule and writes the changelogs as drafts from
    the app's commits since its last tag; `check` refuses a release while a `[draft]` line is
    left. `release.py pr` checks, commits, pushes and opens the pull request. Tests in
    `scripts/test_release.py`, which CI runs.
  - CI checks a pull request that raises a version as the tag will be (`apps-release-check`) and
    runs the upgrade check of R6 on an emulator (`apps-upgrade`). That and the two builds of the
    release run replace the rehearsal by hand.
  - `.github/workflows/apps-tag.yml` makes the tag `<app>-v<version>` on the merge commit when a
    merge to `main` raises an app's version, and starts `apps-release.yml` on it with
    `gh workflow run --ref <tag>`. A tag pushed with the workflow's own token starts no workflow;
    a dispatch is the exception, and it runs on the tag, so the environment's tag rules hold. A
    reusable workflow or `repository_dispatch` would run on `main`, which the environment refuses,
    and a token of the maintainer's kept as a secret is what this avoids. Started by hand with
    the names of apps it tags their versions on `main`, for a first release.
  - The environment's approval stays: no key is used without the maintainer's click. Every job
    can be run again; the tag is not made twice and a release that is out is left as it is.
- **In use** since the first release (`calculator-v0.1.0`, tagged by hand on 2026-12-29); the clock's
  and the photos' 0.1.1 were tagged and started by the merge of their pull request. Two different
  machines give the same APK: both were built again from their tag on a laptop (Arch-based, JDK
  21.0.13) and compared with the released files, which CI had built on Ubuntu. Everything before
  the signature is the same byte for byte.

### R3 · The project's own repository

- `fdroid update` from `fdroidserver` in the release workflow writes a repository (index signed
  with a repository key of its own, kept like the release key) under the site, `/fdroid/repo`,
  which `pages.yml` already publishes.
- A page on the site with the repository's link and QR code, and how to add it in F-Droid,
  Droid-ify or Neo Store; Obtainium can follow the GitHub Releases instead.
- F-Droid's client (1.19 and later) installs updates of the apps it installed without asking,
  on Android 12 and later, once its automatic updates are on. So the apps get unattended updates
  with no code of their own.
- Android 14 and later remember which installer owns an app's updates; installing from another
  source asks the user once. The page says so.
- **Built** (2026-12-22): `examples/released-apps/scripts/fdroid_repo.py` makes `/fdroid/repo` and
  the page `/apps/` (link, QR code, F-Droid, Droid-ify, Neo Store, Obtainium), and `pages.yml`
  runs it each time the site is published; a release starts that. It keeps nothing between runs:
  the last five versions of each app come from the GitHub Releases, the texts and icons from
  `src/<app>/fastlane`, the dates from the releases. An APK with another certificate than the
  release key's stops it, and so does one that `fdroid` left out of the index.
  - Checked with a key made for it: the index has the four apps with their texts in both
    languages, changelogs and icons, and the page works at phone and desktop width. Without a
    release the site stays as it is, with neither page nor repository.
- **In use** since the first release (2026-12-29): the index has the three released apps with their
  texts and changelogs, the site's front page and the guide lead to `/apps/`, and by the decision
  of 2026-12-28 (above) the page names neither Obtainium nor the GitHub Releases. The APKs of the
  first update were fetched from it again: hashes, versions and certificate are right.
- Left: adding the repository in F-Droid's client on a phone, and an update through it.

### R4 · From the test APK to the released apps

The maintainer's Galaxy S24 runs `dev.kpui.examples.gallery` as home, SMS and dialer app. The
released apps have other ids, so they start empty; nothing may be lost on the way.

- "Export everything" in the development APK's settings (H11): one archive of the launcher's
  layout, every app's `SettingsStore`, notes, the kids mode and whatever else the apps keep in
  their own files, written through `ACTION_CREATE_DOCUMENT`.
- On their first start the released apps offer "Import from the kpui test build" with
  `ACTION_OPEN_DOCUMENT` and take their part of the archive. Messages, calls, contacts and media
  live in Android's own stores and need nothing (X2); blocked numbers live in the system's list.
- Then the roles move (home, SMS, dialer) through U1's role requests, the widgets are bound
  again in the new launcher, and the development APK stays installed under its own label for
  development, without roles.
- A checklist in this item of what was moved and checked on the phone, done once by the
  maintainer before anyone else is asked to switch.
- **Built** (2026-12-23) for the first four apps: `Moving.kt` in `examples/apps`. The launcher's
  settings in the test build end with "Move to the new apps", which writes the settings of the
  launcher, the calculator, the clock and the photos into one text file (`MoveFile`, with a
  version line and a fixture as in R5) where the user says. A released app that finds the test
  build on the phone offers to take its part of the file over, in the place of "What's new" and
  until it is done or closed. What the app had set before is kept once in
  `<store>-before-move`; then the app starts afresh. The launcher's icons of the test build's
  calculator, clock and photos become those of the released apps that are installed
  (`movedLayout`), so install these first. Android ties widgets and pinned shortcuts to one
  launcher: they leave their places free, and the settings say how many to add again. The clock
  says that both builds ring until the alarms are turned off in the test build.
- The file is plain text: delete it afterwards, as the row says since 2026-12-31. The kids mode's
  PIN is left out of it, though the launcher's layout has it; the apps chosen for the mode are
  there, and it asks for a new PIN whenever it is turned on.
- Checked on an Android 11 emulator (2026-12-23): exported from the test build, taken over in all
  four apps. The alarm was set with the system, the calculator's history was there, the home
  screen had its clock, dock and settings; the photos had nothing saved and said so.
- **Built** (2026-12-24) for the calendar, the maps and the notes. The export also holds the notes,
  those in the trash too, and the calendars from the web (`MovedFiles`); the notes come beside
  those the new app already has. What is on a kpui server comes back when signing in there, and the
  phone's calendars are Android's. The export now has the notes in plain text: one more reason
  to delete it afterwards.
- Left: the chats, messages and phone, whose files join the export when these apps are
  released; the roles; and the checklist on the maintainer's phone:
  - [ ] the four released apps installed beside the test build, the file exported and taken over
  - [ ] home screen: every page, folder and hidden app, kids mode, then the widgets added again
  - [ ] alarms ring once, from the released clock, with the phone locked
  - [ ] home role with `dev.kpui.launcher`, the test build without any role, the file deleted

### R5 · Inside the apps

- Every file an app writes starts with a version line, as `LauncherLayout` does. The reader
  knows every older version and writes only the newest; rule 4 and rule 5 above.
- Tests: for each older version a fixture file in the test resources, written by that version
  and never edited afterwards, which the current reader must load with nothing lost.
- "What's new": after an update an app shows the changelog of its new version once, as a
  dismissible line at the top of its first screen (the launcher: in its settings, never over the
  home screen). The last version seen is saved in `SettingsStore`. A new gesture gets one step
  of H14's guide instead.
- One `MY_PACKAGE_REPLACED` receiver per app that arms its alarms and jobs again.
- **Begun** (2026-12-20): the launcher's layout and the captured chats, the two formats with a
  version line. `LauncherStore.keep(name, text)` keeps a copy (`layout.v1`, `layout.v7`,
  `layout.unreadable` in the preferences) before the first save writes over a layout of another
  version or an unreadable one; `ChatCapture` writes its file afresh only when it is of its own
  version and otherwise only adds to it. `FormatsTest` loads the fixtures in
  `examples/apps/src/desktopTest/resources/formats/` (the launcher's versions 1 to 3, the
  later ones with every kind of line).
- **The notes, the calendar and the maps** (2026-12-30), before their first release. Their settings
  stores say their version in a value of their own (`format`, `SavedFormat` in `examples/apps`):
  none means 1, and a store of another version or without a readable one is kept once as a whole
  (`kept.v7`, `kept.unreadable`) before this version of the app writes into it. What syncing
  remembers (`SyncState`) said its version already, and is now kept the same way beside its file. The
  notes themselves (Markdown) and the calendars (iCalendar files in folders, as vdirsyncer keeps
  them) are other programs' formats too and carry no line of ours. `FormatsTest` loads a store of each
  app and a folder of notes and of calendars, written by the code of that day.
- Left: the settings of the calculator, the clock and the photos, which are released without a
  version (none means 1 there too, once one of them needs a second).
- **"What's new" built** (2026-12-22): `WhatsNew.kt` in `examples/apps`, one line for the
  calculator, the clock (over the alarms), the photos, the calendar, the maps, the notes and the launcher's settings. The text is the
  English changelog of F-Droid's texts; `examples/released-apps` puts the one of its versionCode into
  the APK (`assets/whats-new.txt`), so there is one text to write per release. It shows after an
  update until it is closed, never after an install, and never in the development APK, whose
  version is kpui's. The receiver the clock needs is there since W1 (`MY_PACKAGE_REPLACED` in
  `ClockAndroid.kt`), and the calendar has it too; the others arm nothing.
- On the phone, once per app with a role: update during an incoming SMS and MMS (nothing lost),
  update of the launcher while it is the home app (One UI starts it again, the layout is there),
  update of the phone app (never during a call when R8 or F-Droid install; checked by hand).

### R6 · Upgrade checks

- `examples/released-apps/scripts/upgrade_check.py`, built on `phone_check.py`: installs the previous
  release of an app from GitHub Releases on an emulator, fills it with data through its UI, installs
  the new build over it with `adb install -r`, and checks the data, the roles and the alarms.
- Run before every release: in CI on the pull request that raises the version, and in the release
  run on the APK about to be signed (`.github/workflows/apps-upgrade-check.yml`, an Android 11
  emulator); an app without an earlier release passes. Not a step by hand any more (2026-12-29).
- **Built** (2026-12-22) and part of RELEASING.md. It signs both APKs afresh with a key of the
  run, so it needs no release key and works before the new version is signed. Checked on an
  Android 11 emulator with two trial versions of each app (0.1.0 and 0.1.1): the calculator's
  history, the clock's alarm (armed before anyone opens the app), the access to the photos, the
  launcher's settings, dock and place as the home app all outlive the update, and "What's new"
  shows until it is closed.
- **In use** since 2026-12-30: the clock's and the photos' 0.1.1 were installed over their released
  0.1.0 in CI, on the pull request and again in the release run, before anything was signed. The
  messages and phone apps get their part when they are released (an SMS during the update, R5).

### R7 · A beta channel

- A second repository, `/fdroid/beta`, with the versions `-beta.N` (last digit of the
  `versionCode`). Testers add both; F-Droid offers the newer one. The stable repository never
  lists a beta.
- To weigh first (seen 2026-12-22 while building R3): `fdroid` marks every version above an app's
  `CurrentVersionCode` as belonging to the channel "Beta", which the client offers only to
  someone who turned beta versions on for that app. That would do it with one repository.

### R8 · An update check in the launcher (maybe)

Only if users ask for it; the F-Droid client already does the job.

- Off by default; turning it on says plainly that the launcher then installs apps itself and
  bypasses F-Droid's checks (F-Droid's inclusion policy demands that wording, and that saying no
  is as easy as saying yes). Not in the F-Droid build at all, a build flavour without
  `REQUEST_INSTALL_PACKAGES`.
- It reads the project repository's signed index for the kpui apps that are installed, shows an
  update on the app's icon and in the launcher's settings, and installs through a
  `PackageInstaller` session: without a prompt on Android 12 and later where the launcher
  installed the app, and with `InstallConstraints` (Android 14 and later) so that nothing is
  replaced while it is in front or during a call.

### R9 · Apps and the backend

Once notes and tasks sync (backend B4), an app and the server can be at different versions.

- Each request names the app, its version and the contract version it was built against.
- The server serves the current contract and the one before for at least six months; within a
  contract version, changes only add.
- An app that is too old gets a clear answer (HTTP 426 with the oldest version allowed); it keeps
  working offline with its local data, pauses sync and shows "Update to keep syncing" with a
  link to its repository. It never deletes local data because of it.
- The server is updated before the apps that need its new version are released.
- **Built** (2026-12-23) for the notes, the calendar and the contacts, and in the server
  (kpui-backend, contract 0.21.0):
  - Every request names the contract its app was written for (`Kpui-Contract`, `CONTRACT` in
    `examples/backend-client`, which a test compares with the copy of the contract beside it) and
    the app (`User-Agent: kpui-notes/1.0.0 (Android)`; the platform's own line named the phone's
    model). Every answer names the server's contract.
  - **The app is too old:** the server answers 426 `client.outdated`, and the rounds stop until the
    app starts again or its user taps "Sync now". Signing out, removing a device, exporting and
    erasing stay open. The server refuses nothing yet: `ContractVersion.OLDEST` is 0.1.0, and
    is raised there no sooner than six months after the apps moved on.
  - **The server is too old**, which is the likelier case where people run their own: it says
    `sync.unknown_collection`. The change stays in the queue, where it used to count as sent and
    never went up, and the app tries again on its timer until the server is updated.
  - Both show a note on the app's first screen as well as in its account, with the two versions
    and, for the app, a button to where its update is: the apps' page for Android, the
    repository for the desktop. Local data is never touched.
  - Checked with real servers one after the other on the same data: the server's `main` of
    2026-12-23 (without calendars), the new one, one that refuses this app, and the new one again.
    Everything written meanwhile reached a second device.
- **Left:** a look at it on a phone. The button's page is there from the first release of an app on.

### R10 · F-Droid's main repository

- Metadata in `fdroiddata` per app with `Binaries:` pointing at the GitHub Release and
  `AllowedAPKSigningKeys` set to the release certificate, so F-Droid builds from source,
  compares with the project's APK and ships the project's signature (rule 7).
- Requires X4's audit (no proprietary libraries, no tracking) and R2's reproducible builds.
- When it is in, X1's checkbox is ticked.
- **Prepared** (2026-12-23) for the first four apps; nothing has been sent to F-Droid.
  - `examples/released-apps/scripts/fdroiddata.py clock-v1.0.0` writes the app's file for
    `fdroiddata` from its tag. It is needed once per app: F-Droid's bot finds the later tags and
    reads their versions from `version.properties`.
  - F-Droid's scan finds fastlane texts only at a repository's root or under a root-level
    `src/<flavor>`. The link `src` at the root leads there, so the texts, icons and changelogs
    stay in one place and come along with each release instead of being copied into `fdroiddata`.
  - Two things in the source stopped F-Droid's scanner: the build's own publishing repository,
    written so that it looked like one to download from (now in one call), and the `.bin` of a
    test asset (the recipe has `test-assets` deleted; no app needs it).
  - Checked with F-Droid's own tools (fdroidserver 2.4.6) on a throwaway copy with tags: `lint`,
    `rewritemeta`, the schema of `fdroiddata` and `scanner` find nothing; `fdroid build` builds all
    four with JDK 21 alone and Gradle 9.7.1; the APKs are the same byte for byte as those of a
    build in another folder, and a signature made with `release.py`'s settings fits onto F-Droid's
    APK (its `verify_apks`), which is how it ships ours; `checkupdates` adds the next tag by itself
    and leaves other apps' tags alone; `update` shows both languages, the icon and the changelog.
- What the four apps bring along and what they send (their part of X4's audit, 2026-12-23):
  - Libraries: Kotlin's standard library and coroutines, and ZXing (the camera app's QR codes, in
    the shared code), all Apache 2.0. None of F-Droid's signatures of proprietary or tracking code
    matches the APKs.
  - None of them has the `INTERNET` permission, so none can make a request; the build stops when a
    library's manifest brings it in. Two things open a page in the browser, on a tap: "Send
    feedback" (the project's issues on GitHub) and the launcher's web search, which goes to the
    search engine chosen in its settings, Startpage unless someone changes it.
    (The calendar, the maps and the notes, added on 2026-12-24, have it; R1 says what for, and
    their store texts say which servers learn what.)
  - One thing can leave the phone without that permission, and only once the user turns it on:
    with "Show town names" in the photos' search, the places of the pictures go to Android's own
    `Geocoder` (`AndroidMedia.townAt`). On most phones that is Google's and asks its server. No
    picture goes there. The switch is off at first and says so, and so does the store text.
- What F-Droid asks for beyond the build
  ([inclusion policy](https://f-droid.org/en/docs/Inclusion_Policy/), read on 2026-12-23):
  - **Six months of development in public**, unless the app is known to have users. The repository
    was made on 2026-11-28, so the merge requests make sense from June 2027. The project's own
    repository (R3) serves until then, with the same signature, so nobody has to reinstall.
  - An application id that stems from a domain the developer owns is advised, not required.
    `dev.kpui` stems from `kpui.dev`. The maintainer registered that domain on
    2026-12-30 and keeps it, since an id cannot change later.
  - Reproducible builds have to be there from the first version: an app that starts with F-Droid's
    signature cannot move to the project's.
  - Apps written with the help of AI are not ruled out; whether they get a mark is an open
    question there ([admin issue 641](https://gitlab.com/fdroid/admin/-/work_items/641)).
- Left: the wait, and one merge request per app by the maintainer
  (docs/RELEASING.md). Not checked: F-Droid's own build
  machine.

### R11 · Google's developer verification

Looked into on 2026-12-21. From 2026-09-30 in Brazil, Indonesia, Singapore and Thailand, and
everywhere from 2027, a certified Android phone (8.0 and later, so the maintainer's Galaxy S24
and most phones people buy) installs and updates an app from outside Google Play only when its
package name and signing key are registered with Google by a verified developer. Otherwise only
`adb install` works, or the user's "advanced flow": developer options, a check that nobody is
coaching them, a restart, a one-time wait of a day, then unverified apps for 7 days or for good,
with a warning on each install. Updates of an unregistered app fail while that flow is off.
Phones without Google's certification (GrapheneOS, LineageOS and /e/OS without Google's apps,
X6) are not affected. Sources: Google's FAQ
(https://developer.android.com/developer-verification/guides/faq), F-Droid's open letter
against it (https://f-droid.org/en/2026/02/24/open-letter-opposing-developer-verification.html).

What it means here:

- **Development is not touched.** `adb install` is exempt: `phone_check.py`, the device checks,
  emulators and CI keep working, and the development APK `dev.kpui.examples.gallery` with its
  debug key stays unregistered. An APK handed to a phone as a file (a download, the project's
  files) needs adb, the advanced flow, or a limited distribution account (below).
- **The released apps would be blocked for most users.** Installs and updates through the
  project's repository (R3), Obtainium, a browser download or the launcher's updater (R8) all go
  through the check; F-Droid's unattended updates would fail. The project's target users
  include people who are not technical, and the advanced flow is not something to ask of them.
- **The setup already fits registration.** One release key whose fingerprint is known (R1), one
  package name per app (`dev.kpui.<app>`), and reproducible builds that let F-Droid ship the
  project's own signature (R2, R10): registering each package with that one key covers every
  channel. So reproducibility stays a must: an APK signed with F-Droid's key would not be
  registered, and F-Droid does not register with Google.
- **Package names are claimed per key.** Google prefers the developer whose build has the most
  installs when two claim one name. Registering `dev.kpui.<app>` before the first public
  release keeps the names ours. Losing the release key would make registering impossible.

**Decided on 2026-12-21: no account with Google for now.** The apps exist to get away from
Google, and their first users are people who are at home with technology or run a phone without
Google (X6), whom the check does not reach. Registering means giving Google the developer's
identity, which F-Droid asks developers to refuse; it is weighed again when the apps are released
broadly to people who are not technical, who could not be asked to go through the advanced flow.
Until then nothing may make registering impossible later: the release key is kept safe and the
builds stay reproducible. The page for users below comes with the first public release either
way.

Steps, if the apps are registered then:

- An account in the Android Developer Console: a full distribution account (identity check, a
  one-time fee of 25 US dollars) for public releases. A limited distribution account (free, an
  email address, a set number of devices: 50 in the FAQ of 2026-12, 20 when announced) is
  enough for testers until then. The maintainer decides which, since the full one costs an
  identity check with Google, which F-Droid asks developers to refuse.
- Each released package registered with the release certificate (R1's fingerprint).
- A page on the site for users: which phones are affected, that kpui's apps are registered, and
  how the advanced flow works for anyone who installs a build that is not.

### R12 · The apps from a computer, over the cable

Asked for on 2026-12-28. From 2027 a certified phone installs and updates an app that is not
registered with Google only through `adb` (R11), and `adb` is what a computer speaks to a phone
over a USB cable. So a program on the computer can bring the apps onto most phones without
Google's check and without the advanced flow, and the decision not to register (R11) does not
keep people from the apps. Google names `adb` as the way for developers; should it close it, R11's
registration is the way that is left.

- **The program**, drawn with kpui: on Linux a native program that comes with the packages of
  R13, on Windows and macOS a JVM program with its runtime packed in (`jpackage`). Its name and
  where it lives in the repository (a module of its own, or a page of the toolbox) are decided
  when it is built.
- **What the user does, once.** Turns on the developer options (seven taps on the build number)
  and USB debugging, plugs the phone in and allows the computer at the phone's prompt. The program
  shows each step with pictures of the phone's own settings, sees which step is missing (no
  phone, not allowed, blocked) and says what to do. Samsung's Auto Blocker blocks commands over
  the cable and has to be off; some makers (Xiaomi) have a switch of their own for installing over
  USB. The page names these per maker, as X5 does for the privacy switches.
- **What it does.** It reads the signed index of the project's repository (R3), checks the index
  against the repository key it was built with and each APK against the SHA-256 in the index,
  lists the apps with their texts and icons, and installs those chosen with `adb install -r`. It
  never uninstalls and never installs a lower version (`-d`); on
  `INSTALL_FAILED_UPDATE_INCOMPATIBLE` it explains instead of offering to uninstall (rule 1).
  Afterwards it leads to the roles on the phone (home, SMS, dialer), which it cannot set itself.
- **Updates.** On a certified phone F-Droid's client cannot update these apps from 2027 either,
  so they come the same way: whenever the phone is connected, the program shows which of its kpui
  apps have a newer release and installs them on a click, never during a call, and the launcher
  only after saying that the home screen goes away for a moment (rule 2). With wireless debugging
  (Android 11 and later, paired once by a QR code) the cable is needed only the first time;
  Android turns it off when the phone leaves the network or restarts, and the program says how to
  turn it on again. Until the check reaches a phone, and on phones without it (X6), F-Droid's
  client may take the updates over; Android 14 and later asks once.
- **USB debugging afterwards.** Left on, whoever has the unlocked phone and a computer it trusts
  can install anything. The program says so after the install and leads to the switch in the
  developer options, which `adb` cannot turn off itself; the next update asks for it again.
- **`adb` itself.** On Linux the packages depend on the distribution's (`android-tools`, `adb`).
  On Windows and macOS it comes along, as scrcpy brings Google's platform tools; whether their
  licence allows that, or whether `adb` is built from AOSP's sources (Apache 2.0), is checked
  first. Most phones need no driver on Windows 10 and later; where one does, the page links the
  maker's.
- **Privacy (X4).** The program asks only the project's repository, and only while it is open;
  nothing about the phone leaves the computer.
- Checked on an emulator and on a real phone: a first install, an update over it with the data
  kept (as R6 checks it), a computer the phone has not allowed, Auto Blocker on, and wireless
  pairing.
- **The prototype** (2026-12-29): `./gradlew :examples:desktop:runInstaller`, "Apps to your phone" in
  the toolbox, code in `examples/apps/.../installer`. It is a JVM program for now. It finds the phone
  and says what is missing before one can take an install, installs and updates from a checkout's
  build or from a repository in F-Droid's format with every signature and hash checked, waits for the
  end of a call, puts the launcher last and asks before it replaces one, and leads to the phone's
  choice of the home app. *Left:* pictures of the phone's settings, wireless pairing, the program's
  packages for each system with `adb`, the native program on Linux, the project's repository itself
  (R3), and the check on a real phone.

- **In the browser** (designed on 2026-12-29). The same page as a web page of the project site,
  `/try/?app=installer`, a page of `examples/isle-web`: nobody has to install a program, and not
  `adb` either, since the page speaks to the phone itself. Tango (ya-webadb) and GrapheneOS's web
  installer show that this holds up. The program above stays for the other browsers and for Wi-Fi.
  - *Browsers.* WebUSB is only in Chrome, Edge and other Chromium browsers. Firefox and Safari have
    turned it down, so there the page says at once that it cannot reach a phone and names browsers
    that can. It also needs HTTPS (or `localhost`) and one click: the browser shows its own list, and
    the page sees only the phone picked there, later without asking again.
  - *Protocol.* The page is what the `adb` server is otherwise: packets of 24 bytes and their
    content over the two bulk endpoints of the interface with class 255, subclass 66, protocol 1.
    `CNXN` opens; the phone answers with `AUTH` and 20 random bytes, which the page signs; a phone
    that does not know the key gets it (`AUTH` 3) and asks its user; `CNXN` from the phone ends it.
    Then `OPEN` starts a service, `WRTE` carries its bytes, each answered with `OKAY`, and `CLSE` ends
    it. One service at a time is enough here.
  - *The key.* RSA 2048 from WebCrypto, kept in an IndexedDB database of its own, never in the
    page's backup file. ADB signs the 20 bytes as if they were a SHA-1 already, which WebCrypto cannot
    do (it hashes what it is given), so the signature is one modular power with JavaScript's `BigInt`,
    and the key has to be readable by the page. Every page under `est2374.github.io` shares that
    storage: no script of anybody else may be put there. Without the user picking the phone in
    the browser's list, the key opens nothing.
  - *Installing.* The APK is streamed into `exec:cmd package install -r -S <size>`, as `adb install`
    does since Android 7; the sync service would need a copy on the phone and a second step to take it
    away again. The rules above hold: never `-d`, never an uninstall, the same words for every
    failure, not during a call, the launcher last and after a question.
  - *Where the APKs come from.* From the F-Droid repository (R3). It is published by the same
    workflow under the same address, `/fdroid/repo` beside `/try/`, so for the page it is not even
    another origin, and GitHub Pages sends `Access-Control-Allow-Origin: *` besides (checked on
    2026-12-29), so a page served from `localhost` reads it too. GitHub's release assets send no such
    header (checked), nor does f-droid.org. Nothing has to be published twice.
  - *Verification*, as the program does it, with WebCrypto's hashes and RSA: the certificate in
    `entry.jar` has the SHA-256 the page was built with, it signed the `.SF` file, that names the
    manifest's hash, the manifest that of `entry.json`, and this the index's; icons and APKs have the
    hashes of the index. The page and the repository come from the same server, so this does not help
    against somebody who can change the site; it does against a repository that is broken, half
    published or signed with another key. The address `?repo=...&fingerprint=...` names another repository only
    on `localhost`, for trying it out: on the site, a link must not be able to choose what is installed.
  - *The adb server.* Only one program can hold the phone's interface. Where `adb` runs (Android Studio
    starts it), the page cannot take it, says so, and names the way out: close that program and run
    `adb kill-server`. On Linux the browser needs the same udev rules as `adb`; on Windows some phones
    need the maker's driver.
  - *Offline.* The page opens without a network as the others there do. The signed entry, the index,
    the icons and the APKs read last stay in the browser (Cache Storage) and are used when the
    repository does not answer, after the same checks.
  - *Dependencies: none.* What is needed of ADB is six kinds of packets and one signature, a few hundred
    lines of Kotlin that the tests can hold against recorded bytes. Tango's npm packages would bring
    streams, sync, scrcpy's needs and a daemon this page has no use for, a second language into the
    one program that installs others, and updates to follow in exactly the place that has to be read
    most carefully. The packets and the connection are common code (`examples/apps/.../installer/adb`); only
    WebUSB, WebCrypto and the storage are the browser's.
  - *Built* on 2026-12-29: the page, its tests against what the real `adb` sent, and the same model
    and view as the program's. In Chromium on Linux it put two `.dev` builds onto a Galaxy S24 (Android 17)
    and connected again by itself after the page was loaded anew. The repository's key is in
    `PROJECT_REPOSITORY_KEY` since the first release, and `/apps/` and the guide lead to the page
    since 2026-12-30. *Left:* the browser's own list of phones tried by hand, and a look at it on
    Windows and macOS.

### R13 · The Linux shell through the distributions' package managers

Asked for on 2026-12-28. Today the shell (`examples/shell`) is installed from a checkout with
`install/install.sh`, which builds it with Gradle. People are to get it and its updates like any
other program of their system: with `pacman` or an AUR helper, `apt`, `dnf`.

- **A release per tag** `shell-v<version>`, with a version of its own like each app (the tag
  matches neither `v*` nor the apps' tags). A workflow builds it from the tag in a container of
  each distribution, so that it links the libraries that distribution has: SDL3, FreeType,
  HarfBuzz, fontconfig, ICU, libsystemd, PAM. ICU's version is in the name of its library, so one
  build cannot serve them all. wgpu-native and AccessKit go into the package's own folder, as
  `install.sh` puts them beside the program.
- **Where it goes**, by how many people use a distribution and what it lets a project do:
  - Arch and its relatives (CachyOS, EndeavourOS, Manjaro): `kpui-shell-bin` in the AUR, whose
    `PKGBUILD` takes the release's archive; later perhaps a `kpui-shell` that builds from source.
  - Debian and Ubuntu: `.deb` packages in an apt repository of the project's own under the site,
    signed with a key of its own that is kept like the F-Droid repository's, and a page with the
    lines that add it. Ubuntu 24.04 has no SDL3 package, so its build brings SDL3 along.
  - Fedora: Copr, which builds from a source package and can be allowed the network, or `.rpm`
    packages in a dnf repository beside the apt one, whichever keeps the build the same as the
    others.
  - openSUSE and others later, through the Open Build Service, which builds `.deb` and `.rpm` too.
  - Not Flatpak or Snap: a shell needs the compositor's layer protocol, the system's D-Bus, PAM
    for the lock screen and the desktop's tools (`pactl`, `nmcli`, `brightnessctl`), which a
    sandbox keeps from it.
  - Not the distributions' own repositories for now: they build without a network, and
    Kotlin/Native fetches its compiler and toolchain from JetBrains. That gets an item of its own
    once people ask for it.
- **What a package holds.** `/usr/bin/kpui-shell` (the script that starts it again after a crash),
  the program and its two libraries in `/usr/lib/kpui-shell/`, a PAM file `/etc/pam.d/kpui-shell`
  that includes the distribution's own stack (`system-auth` on Arch and Fedora, `common-auth` on
  Debian), which the lock screen already looks for first, a systemd user unit for sessions that
  start it that way, and `install/hyprland.lua` as an example in `/usr/share/doc/kpui-shell/`.
  The compositor's configuration is not touched, as with `install.sh`.
- **Dependencies.** What it needs to start is required. The tools it leaves out where they are
  missing (`pactl`, `brightnessctl`, `ddcutil`, `nmcli`, `wl-clipboard`, `curl`, `grim`, `slurp`,
  `satty`, `hyprpicker`, `magick`, `rsvg-convert`) are optional (`optdepends`, `Recommends`, weak
  dependencies), so that a small install still works.
- **Updates.** The package manager replaces the files; the running shell goes on with the old
  program until it is started anew. It notices the new version on disk and offers to restart in
  the control center, saying that the notifications and the clipboard's history, which live only
  in memory, are emptied then.
- **ARM64.** The program already cross-compiles for `linuxArm64` (M11); its packages follow once
  the shell has run on such a machine.
- Checked in a container of each distribution: the package installs, the program starts in a
  nested compositor, the lock screen finds its PAM service, and an update over the version before
  keeps the settings in `~/.local/state/kpui-shell`.

## Not planned

- **Google Play.** Play signs apps with its own key, so a Play install could not take updates
  from F-Droid or the project's repository, and the apps avoid Google (X4).
- **Code loaded at run time** (plugins, hot updates): every change comes as a signed APK.
- **Desktop and web**, apart from the shell (R13) and the installer of R12. The web gallery
  updates with the site; the desktop and native editor get an item of their own when people use
  them outside the project.
