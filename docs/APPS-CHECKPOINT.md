# Checkpoint of the everyday apps (C1, 2026-12-22)

Item C1 of [APPS-ROADMAP.md](APPS-ROADMAP.md): for each app what works, what the maintainer
uses on the Galaxy S24, and what is left; then the open points of
[FEEDBACK.md](../examples/apps/FEEDBACK.md), grouped by what they ask of the framework and
ordered by how many apps they hold back. It describes `main` at 520bb459. Branches that were
finished but not merged that day are named where they change the picture. C2 takes it from here.
Since then those branches were merged, and the calendar (W12), kpui Health (W13) and the first
points of C2 came in; [APPS-ROADMAP.md](APPS-ROADMAP.md) is up to date, this page is not updated.

## In short

- Every app of the roadmap has a first working part. Ten are in use on the maintainer's phone:
  the launcher, the keyboard and the clock every day, the notes and the weather's widget
  regularly, the camera, the gallery, the phone app, the messages and the calculator when there
  is a reason to.
- What keeps the others from being used is mostly the lack of an occasion. The
  maintainer named no fault and no missing feature that kept an app from being used.
- Of the 248 points in FEEDBACK.md, 133 are open. Another 33 are already fixed in the
  framework and only lack their mark.
- The same few things hold back the most apps: models and tests that run on different clocks, no
  dates and files in common code, a drag without a gesture of its own, boxes that do not know
  their size or what the system's bars cover, and a confirmation dialog that kpui does not have.

## Use on the S24

What the maintainer said on 2026-12-22 about each app. "Every day", "regularly" and "when
needed" count as *in use* in the tables below.

| App | Use | Note |
| --- | --- | --- |
| Launcher | every day | The only launcher used |
| Keyboard | every day | Ever since it was installed |
| Clock | every day | The alarm to wake up |
| Notes | regularly | Notes of all kinds |
| Weather | regularly | Mostly the widget |
| Camera, Gallery | when needed | Has taken photos with it, scans QR codes with it |
| Phone | when needed | The default phone app, calls are placed from it |
| Messages | when needed | Reads what comes in, hardly writes text messages |
| Calculator | when needed | The only calculator used |
| Contacts | hardly | No need so far |
| Files | hardly | Now and then at most |
| Settings | hardly | Not needed often yet |
| PDF reader | not yet | No occasion so far |
| Maps | not yet | A test on the way is next |
| Logs, Database | no | |
| Editor | no | |
| Music | no | A demo, and meant to stay one |

New on the list: **a calendar app**, asked for with this answer. It is being started on a branch
of its own and is not part of this checkpoint. It will meet the open points on dates in common
code (9, 207) first.

## The apps

"Checked" means looked at on the S24 by hand. The integration test before the last release of
branches (2026-12-22) opened every activity on the phone, so each app at least starts there.

### Launcher

- Works: home pages with a grid, folders, drag and drop, widgets, badges, shortcuts, search
  beyond apps, a kids mode (H1 to H3, H5 to H10, H16).
- Left: gestures (H4), the rest of settings and icon packs (H11), motion (H12), developer mode
  (H13), the guide on the first start (H14, finished on a branch), a game mode (H15), resizing
  widgets. After every update Android switches off the service behind the double-tap lock.

### Keyboard (W10)

- Works: an APK of its own without any permission, suggestions, corrections, next words, emoji,
  the caret moved with the space bar, a row for code, fast typing without lost letters.
- Left: swipe typing, a clipboard row, voice input. Four finished branches are not merged:
  where a finger lands on a key, held keys, landscape, the strength of the tick.

### Clock (W1)

- Works: alarms, timer, stopwatch, world clock. Checked, and in use as the alarm clock.
- Left: nothing that is planned.

### Notes (W3)

- Works: Markdown with a reader, tables, checklists, search, pinned notes, export of one note
  and of all to a folder.
- Left: inserting at the caret, columns and databases, ticking inside callouts, the old export
  file of a renamed note. The export and the colours were not checked.

### Weather (W5)

- Works: search and place, hours and days, warnings for Austria, a scene in 3D, widgets. The
  scene costs about half the processor time it did (measured on the phone).
- Left: rain radar, a forecast by the minute, warnings outside Austria.

### Camera (W6)

- Works: photos, videos, zoom, exposure, self-timer, a level, QR codes. QR codes are confirmed by
  real use now, which the roadmap still listed as unchecked.
- Left: a photo while filming, pause, 4K and 60 frames, stabilisation, the flash. It is not
  meant to match the pictures of Samsung's own camera.

### Gallery (G1 to G9)

- Works: all nine items, checked: grid, viewer, videos, albums, trash and favourites, opening
  photos from other apps, selection, search and places, simple edits.
- Left: sharp zoom into very large photos, motion photos, own and hidden albums, undo after
  moving to the trash, writing an edit to the original, filters. A frame of the grid takes 14 ms
  in the middle, the goal is 8.

### Phone (T1 to T6)

- Works: dial pad with suggestions, call log, favourites, filter and search. Checked, and calls
  are placed from it.
- In use, but not checked point by point: kpui's own call screen (T3). kpui is the default phone
  app on the S24, so real calls run through it, which the roadmap still lists as never tried.
  Nobody has noted yet how mute, speaker, hold, the tones and an incoming call on the locked
  phone (most of T4) behave there.
- Left: declining with a message and the ringtone (T4), Bluetooth and wired headsets, a second
  call, conferences (T5), voicemail, blocking, two SIMs (T6).

### Contacts (T7)

- Works: the list, a contact's page, an editor. The editor was opened on the phone.
- Left: saving, checked on the phone; the messages with a contact on their page.

### Messages (S1 to S8)

- Works: reading, writing, delivery, notifications with a reply, blocking and spam, search, two
  SIMs in the code (S1 to S3, S5, S6). Checked, apart from two SIMs. After each test the role of
  the default SMS app went back to Google Messages.
- Left: MMS with a second phone (S4: delivery, voice, video, a group of three), restoring a
  backup on the phone (S7), RCS chats against a real notification (S8), a link preview.

### Files (W4)

- Works: browsing, search, sorting, copying, moving, a trash, sharing, ZIP files, previews.
  Checked, apart from ZIP files, the details and the grid.
- Left: categories from the media library, SD cards and USB, single folders granted by the
  system, archives other than ZIP. [FILES-CONCEPT.md](FILES-CONCEPT.md) has the larger plan.

### Settings (W9)

- Works: the kpui apps' own switches, pages for volume, brightness, Bluetooth, battery, storage
  and more, lists of networks, apps and permissions, and a way into the system's pages. The
  roadmap lists the check of what One UI answers as open.
- Left: sounds, the storage's parts and the font size (finished on a branch), the decision about
  Shizuku (SE5), and what [SETTINGS-ROADMAP.md](SETTINGS-ROADMAP.md) plans after it.

### Calculator (W2)

- Works: the scientific keys, history, converter, programmer mode. The basic part is checked.
- Left: the converter and the programmer mode on the phone.

### PDF reader (W7)

- Works: pages, zoom in tiles, search, links, passwords.
- Left: reading by scrolling down, links for screen readers, tiles and links on the phone.

### Maps (W8)

- Works: a vector map, search, directions by public transport, a journey that goes on, rotation.
  2.5 minutes of a journey took 8.6 mAh.
- Left: turning the map while walking was never checked outside; turning with two fingers, a map
  without a connection, station icons.

### Logs and Database (W11), Music, Chat, Isle, Status bar, Toolbox, Editor

- Logs and Database: built with everything planned, never checked on the phone.
- Music and Chat are demos. The chat becomes real with
  [MESSENGER-ROADMAP.md](MESSENGER-ROADMAP.md).
- Isle, the status bar and the toolbox are showcases and tools beside this roadmap.
- The editor has a roadmap (track E) and a FEEDBACK.md of its own, which is not counted here.

## Open points by what they ask for

Each of the 248 points was read against the code of `main`:

| State | Points |
| --- | --- |
| Marked done in FEEDBACK.md | 47 |
| Fixed, but not marked | 33 |
| Fixed on a branch that is not merged | 3 |
| Notes on what was easy, no request | 24 |
| Not kpui's to fix | 8 |
| **Open** | **133** |

The open ones make 75 topics in nine groups. An app counts as held back when it reported
the point or when its code still carries the workaround, found by searching for it. The number
says how widespread a gap is, not how much it hurts. Apps in **bold** are in use on the S24.
Text, input, layout, testing and platform are the groups the roadmap named; the other four came
out of the points.

Numbers are those of FEEDBACK.md. "launcher 9" is in its launcher section, "top 7" in the
sections before it, and "(second)" is the second of two points with the same number (13, 14 and
15 exist twice).

| Group | Apps held back | of them in use | Points |
| --- | --- | --- | --- |
| [Platform](#platform) | 18 | 10 | 22 |
| [Layout and lists](#layout-and-lists) | 16 | 8 | 19 |
| [Testing](#testing) | 13 | 6 | 23 |
| [Input](#input) | 10 | 7 | 16 |
| [Components](#components) | 9 | 7 | 2 |
| [Pictures and painting](#pictures-and-painting) | 9 | 4 | 24 |
| [Text](#text) | 8 | 6 | 9 |
| [State, motion and frame cost](#state-motion-and-frame-cost) | 8 | 4 | 10 |
| [3D](#3d) | 2 | 1 | 8 |

### Platform

| Apps | In use | What is asked for | Held back | Points |
| --- | --- | --- | --- | --- |
| 9 | 6 | Dates, time zones, decimals and files for common code: without them the apps' common code is the JVM's and cannot go to the browser or to native | **calculator**, **clock**, files, **gallery**, **launcher**, logs, maps, **notes**, **weather** | 9, 207 |
| 4 | 4 | Permission and role requests that hand their answer to the model that asked. `Window.ask` does, the `AccessModel` and `RoleModel` the apps share do not | **launcher**, **messages**, **phone**, **weather** | 3, 15 (second), 62, 91 |
| 4 | 2 | Special accesses (notifications, all files, usage) as one request | files, **launcher**, **messages**, settings | 123 |
| 3 | 1 | Copying with a short "Copied" | db, logs, **messages** | 158 |
| 3 | 1 | Files: save to a place the user picks, read in pieces, write back | db, logs, **messages** | 116, 133 |
| 2 | 2 | Sharing text, and sharing from the desktop | **gallery**, **notes** | 17 |
| 2 | 2 | Notifications: a group's summary, and what a service's notification needs | **clock**, **messages** | 60, 83 |
| 1 | 1 | Badges by the app a notification's shortcut belongs to | **launcher** | 73 |
| 1 | 1 | A file of the app's own that grows (append, replace) | **messages** | 124 |
| 1 | 1 | Android's bitmaps and drawables as an `Image`; what a platform view shows through | **launcher** | launcher 6, launcher 17 |
| 1 | 1 | The view handed to `setKpuiContent`'s block | **camera** | 94 |
| 1 | 1 | A warning when settings fall back to memory in a second process | **keyboard** | 171 |
| 1 | 0 | The status bar's and the navigation bar's signs set apart | isle | 195 |
| 1 | 0 | Windows of one desktop program: to the front, closed, counted | toolbox | 210 |
| 1 | 0 | Texts per language. Reported by one app, true for all of them; the maintainer has put languages off | contacts | 145 |

### Layout and lists

| Apps | In use | What is asked for | Held back | Points |
| --- | --- | --- | --- | --- |
| 8 | 5 | Room for the system's bars, the keyboard and the app's own bottom bar, for things that float; and a `surface` that can be see-through | **camera**, files, **gallery**, isle, **keyboard**, **launcher**, maps, **notes** | 87, 146, 168 |
| 7 | 4 | The size of an element for the code that needs it (`onLayout`, or a builder that gets its room). `windowSize()` is used in its place and is wrong as soon as there are bars, panels or a dialog around | **camera**, **gallery**, isle, **keyboard**, **launcher**, maps, statusbar | 15, 128, 176, 191 |
| 4 | 3 | A share of the free room by weight (`weight(3f)` in place of `grow` and `basis(0)`) | **calculator**, **launcher**, music, **weather** | 44 |
| 3 | 2 | As many grid columns as fit a least width | **gallery**, **notes**, toolbox | 211 |
| 2 | 1 | A list or a scroller that brings an element into view by its key, `uniformList` included | db, **weather** | 147, 151 |
| 2 | 1 | A list that says where it is scrolled to | **gallery**, pdf | 20, 125 |
| 1 | 1 | A short list that sits at its bottom | **messages** | 160 |
| 1 | 1 | Tabs that keep their pages' state | **gallery** | 167 |
| 1 | 1 | An absolute box as wide as its content | **gallery** | 22 |
| 1 | 1 | A word from the Inspector when an element is both `row()` and `col()` | **messages** | 100 |
| 1 | 0 | A sheet that is not modal, with heights it rests at | maps | 196 |
| 1 | 0 | A pager that measures itself again inside a dialog | isle | 179 |

### Testing

| Apps | In use | What is asked for | Held back | Points |
| --- | --- | --- | --- | --- |
| 11 | 4 | One clock for model and window, and a wait for work off the UI thread. Tests set `Kpui.uiDispatcher` or pass `Dispatchers.Unconfined` by hand | **camera**, db, files, isle, **keyboard**, logs, maps, **messages**, **notes**, settings, statusbar | 2, 52, 88, 95, 135, 190, 203 |
| 4 | 3 | `shows` across the lines of one wrapped text | **gallery**, maps, **messages**, **notes** | 57, 61, 85, 104, 194 |
| 2 | 2 | A `settle()` that ends when nothing moves any more | **gallery**, **launcher** | 58 |
| 2 | 2 | Input that goes to what the model shows now, or an error that says it went to an older frame | **gallery**, **notes** | 27, 36, 99 |
| 2 | 1 | Lookups that tell apart: no input, no height, scrolled away; and `find` that says so too | **launcher**, maps | launcher 13, launcher 20, 175, 202 |
| 1 | 1 | A long press by key or by text | **messages** | 67 |
| 1 | 0 | Lookups inside one element (`find(within = ...)`) | db | 136 |
| 1 | 0 | The frame benchmark's core for a JVM-only app | db | 137 |

### Input

| Apps | In use | What is asked for | Held back | Points |
| --- | --- | --- | --- | --- |
| 8 | 5 | A drag as one gesture: start, delta, position in the element, and no click after it (the velocity at the lift is there). Every app keeps its own flags and `isDragging` checks today; a public `claimPress` would already remove some of them | **camera**, **gallery**, isle, **launcher**, maps, **messages**, **phone**, statusbar | 14, 21, 80, 118, 131, 188 |
| 1 | 1 | Drag and drop with targets, and an order of enter events to rely on (K1) | **launcher** | launcher 9, launcher 16 |
| 1 | 1 | An element that takes no input while it fades (`pointerEvents(false)`) | **launcher** | launcher 12 |
| 1 | 1 | A container that takes taps and still shows its children to a screen reader | **launcher** | 154 |
| 1 | 1 | A touch area larger than the box, so that gaps between keys belong to someone | **keyboard** | 221 |
| 1 | 1 | An `onBack` that can hand the gesture back to the system | **gallery** | 18, 43 |
| 1 | 1 | Taps: a confirmed single tap, and counting beyond two | **gallery** | 25, 41 |
| 1 | 1 | The typed character and the number pad on `KeyEvent` | **calculator** | 48 |

### Components

| Apps | In use | What is asked for | Held back | Points |
| --- | --- | --- | --- | --- |
| 8 | 7 | A confirmation dialog and the drop-shaped corner in kpui. The apps share helpers for both, and the keyboard's module had to copy them | **calculator**, **clock**, files, **gallery**, **keyboard**, **notes**, **phone**, **weather** | 172 |
| 1 | 0 | An editable list of labelled values | contacts | 141 |

### Pictures and painting

| Apps | In use | What is asked for | Held back | Points |
| --- | --- | --- | --- | --- |
| 5 | 2 | Icons of several paths and colours, filled or stroked, whose line width a theme can set | **gallery**, isle, statusbar, toolbox, **weather** | top 7, 92, 121, 212 |
| 3 | 1 | A picture drawn with a tint, a colour matrix or a source rectangle, and the screen's density to choose one by | **gallery**, pdf, statusbar | 13, 153, 187 |
| 2 | 1 | Only the visible part of a zoomed picture loaded, in tiles | **gallery**, pdf | 126, 157 |
| 2 | 1 | A failed picture that redraws its element and can be asked for again, and a second request shown until the first has come | **gallery**, maps | 28, 129, 130 |
| 2 | 1 | A `canvas` with an id, state and a role | maps, **weather** | 109, 174 |
| 2 | 0 | A `canvas` that can turn, clip, keep a drawing, and paint pictures and gradients | isle, maps | 182, 197, 209 |
| 1 | 1 | A blur of what lies behind | **weather** | 177 |
| 1 | 1 | A colour times a number | **weather** | 150 |
| 1 | 1 | Icons on menu items | **launcher** | launcher 8 |
| 1 | 1 | A slider's colours per instance, and `objectFit` as a second name of `fit` | **messages** | 74, 78 |
| 1 | 0 | Children laid out over a fitted picture | pdf | 152 |
| 1 | 0 | Something upright on turned ground | maps | 204 |

### Text

| Apps | In use | What is asked for | Held back | Points |
| --- | --- | --- | --- | --- |
| 2 | 1 | A field without the component's own look (background, border, focus ring) | chat, **messages** | 117, 143 |
| 1 | 1 | The caret and the selection of a field, read and set from the app's code | **notes** | 51 |
| 1 | 1 | The character under a finger in a `Text` | **calculator** | 49 |
| 1 | 1 | Figures of one width (tabular numbers) | **clock** | 79 |
| 1 | 1 | `ellipsis()` that keeps the `maxLines` given before it | **phone** | 139 |
| 1 | 1 | A text area that centres a single line | **messages** | 69 |
| 1 | 1 | A fallback font for symbols on the desktop | **keyboard** | 170 |
| 1 | 0 | An outline around text (a halo) | maps | 200 |

### State, motion and frame cost

| Apps | In use | What is asked for | Held back | Points |
| --- | --- | --- | --- | --- |
| 3 | 2 | An `animate` that says when it has arrived. Apps wait its length with `delay` | **gallery**, **launcher**, statusbar | 26 |
| 3 | 1 | Springs, a fling's decay, and a name for "run this block in every frame" | isle, **launcher**, maps | launcher 19, 198, 199 |
| 2 | 2 | Views that depend on a property, not on the whole entity | **keyboard**, **launcher** | launcher 15 |
| 2 | 2 | A render node per kept view on Android, so that one moving part does not redraw the page | **gallery**, **weather** | 14 (second), 38, 217 |
| 1 | 1 | A gesture's step that does not render the whole app | **gallery** | 35 |
| 1 | 0 | A saved value that does something when it changes | settings | 156 |

### 3D

| Apps | In use | What is asked for | Held back | Points |
| --- | --- | --- | --- | --- |
| 2 | 1 | Depth that sorts small and close things without layers set by hand | isle, **weather** | 110, 111, 149, 180, 184 |
| 1 | 1 | A camera that frames a scene | **weather** | 148 |
| 1 | 1 | Triangle counts said in the documentation of the shapes | **weather** | 185 |
| 1 | 0 | A mesh tinted or faded as it is drawn | isle | 181 |

## What C2 could start with

A suggestion, from the counts, the use and the size of the work:

1. **A drag as one gesture** (input). Eight apps have written it by hand, each a little
   differently, and five of them are in use. A public `claimPress` is the small first step,
   `onDrag` the real one. It also prepares the launcher's gestures (H4) and drag and drop (K1).
2. **The size of an element and the room for floating things** (layout). Two topics that answer
   the same question, "how much room do I have?", in most apps with a full-screen view.
3. **One clock for models and tests, and `settle()`** (testing). It holds back no user, but every
   new app loses time to it, the calendar next.
4. **Confirmation dialog and drop corner** (components). Eight apps share a helper that belongs
   into kpui; mostly moving code.
5. **Dates and time zones in common code** (platform). Needs a decision first: a new dependency
   (`kotlinx-datetime`) or a service of the host. The calendar app makes it urgent.

Small ones that can go along at any time: a `suspend` request in `AccessModel` and `RoleModel`,
`ellipsis()` keeping `maxLines`, `Color` times a number, `objectFit` as a second name, a weight
for flex children, and the missing sentences in the KDoc of `animate`, `PlatformView`,
`setKpuiContent` and `roundedBox`.

## For C2's bookkeeping

Fixed in the framework and marked *Done* in FEEDBACK.md after this checkpoint, on 2026-12-23. A
few are fixed in the part that held the app back, not in every wish of the text; their mark says
what is still open (30, 102, 134 and 208 among them):

launcher 4, launcher 5, launcher 10, launcher 14, 1, 4, 10, 6, 8, 12, 75, 101, 46, 56, 66, 81,
155, 13 (second), 16, 19, 24, 30, 39, 65, 84, 98, 102, 108, 134, 140, 178, 208, 206

Fixed on branches that were not merged on 2026-12-22, and are now: 213
(`fix/swing-dialog-scale`; choosing a folder and a dialog of kpui's own are still open), 218
(`perf/scene3d-still-order`) and 220 (`fix/android-focus-before-window`).

Not kpui's to fix, or solved by the app: 5, 11, 45, 63, 72, 90, 169, 201.

Notes on what made something easy, with nothing to do:

launcher 21, 23, 29, 34, 37, 42, 47, 54, 59, 64, 68, 71, 77, 82, 86, 89, 93, 96, 97, 103, 120,
132, 138, 142

The counts above are those of the checkpoint, before the marks.
