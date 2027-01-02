# Launcher roadmap

The launcher in [examples/apps](../examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/launcher)
is a phone's home screen built on kpui. On Android, `LauncherActivity` is a real home app over
the user's wallpaper. It has pages of apps with folders and widgets, a dock of five apps, an app
drawer, a search that finds more than apps, shortcuts and badges, drag and drop with an edit
mode, a guide on the first start, a kids' mode, and a status bar of its own for whoever turns it
on. This roadmap says how it got there and what is left: resizing widgets, icon packs, more
motion, the developer mode and a game mode.

It has two purposes. The launcher becomes an app worth using. More importantly, every item tests
kpui on something a real app needs. What is missing in the framework goes into
[FEEDBACK.md](../examples/apps/FEEDBACK.md) and into a framework item below, never into a
workaround in the example that hides the gap.

## Status

- [x] H1 Saved layout and a full dock
- [x] H2 Bars and text that read on any wallpaper
- [x] H3 App shortcuts and a fuller app menu
- [ ] H4 Gestures · Depends on: I4
- [x] H5 Home pages with an icon grid (ahead of I4)
- [x] H6 Drag and drop (ahead of K1)
- [x] H7 Folders · Depends on: H6
- [x] H8 Widgets · Depends on: H5, K2 (H6 for moving them)
- [x] H9 Notification badges
- [x] H10 Search beyond apps
- [x] H11 Settings and icon packs · Depends on: H1, H5 · gaps in the drawer still open
- [x] H12 Motion and transitions · Depends on: I4 · the work profile not yet tried on a phone
- [ ] H13 Developer mode: commands, terminal and an assistant · Depends on: H10, H11 (H13c: K14)
- [x] H14 A guide on the first start · Depends on: H1 (best after H4, H5 and H11)
- [ ] H15 A game mode · Depends on: H11 (a draft: what it should do is still open)
- [x] H16 A kids mode (a comfort lock, not a device policy)
- [ ] H17 A status bar of kpui's own (a prototype, off by default)
- [ ] H18 Which app does what: kpui's or the phone's own · Depends on: H11, H14 (built; tried on an Android 11 emulator, not yet on a phone)
- [ ] H19 A wallpaper that moves with the pages, hears taps and blurs behind the drawer · Depends on: H2, H5 (built; tried on an Android 12 emulator, not yet on a phone)

Work order: H1 to H3 need nothing new from the framework, so they come first. I4 (touch
gestures, [ROADMAP.md](ROADMAP.md), input track) unlocks most of the rest and is worth doing
next for every kpui app (done since 2026-12). H9 and H10 can run in parallel at any time. H13 is a draft and starts
after H10, whose search it extends.

## Framework work this needs

These are framework items. Each gets a branch of its own and lands in the framework with tests,
not inside the launcher. Once one starts, it moves into [ROADMAP.md](ROADMAP.md).

- **I4 · Touch gestures in common code** (already in ROADMAP.md): long press, drag against
  scroll, fling. It replaces the launcher's hand-made long press and swipe (FEEDBACK, launcher
  points 1 to 3), and H4, H5 and H12 need it.
- **K1 · Drag and drop.** An element starts a drag (after a long press on touch, after a few
  pixels with the mouse). A picture of it follows the pointer in the overlay layer (I3). Drop
  targets hear when the drag enters, moves, leaves and drops, with the position, and a drag near
  a scroll container's or pager's edge scrolls it. Tests in `WindowTest`.
- **K2 · Platform views.** An element that reserves a box and places a native view there: on
  Android a `View` child of `KpuiView` (which becomes a `ViewGroup`), placed after each layout
  and clipped to the element's visible bounds. Input inside the box goes to the native view.
  Popovers cannot cover a native view, the same limit `AndroidView` has inside a `SurfaceView`;
  the API states this. Desktop and native hosts have no such views; there the element shows
  what the app paints in its place. **Done**, see K2 in [ROADMAP.md](ROADMAP.md): the native
  view is hidden while anything painted later covers it.
- **K3 · Text shadow** (FEEDBACK, launcher point 5): `textShadow(...)` on text, drawn by every
  renderer, so that a clock reads on a light wallpaper. **Done:** `textShadow(color, blur,
  offsetX, offsetY)` cascades like the text colour (`TextShadow.None` switches it off) and
  becomes a `GlyphShadow` operation before the glyphs. Skia and Android's canvas blur it; the
  GPU renderers draw each glyph's shadow from a blurred tile of their atlas (at first they
  kept the default of `SceneVisitor.glyphShadow`, 17 faint copies, which under small text
  with a wide blur read as copies of the text). A text laid
  out by the platform (Android below 12) has none. The launcher's home screen uses it in place
  of the shade over a wallpaper of unknown tone.
- **K4 · Haptics** (done 2026-12-21, see [ROADMAP.md](ROADMAP.md#framework-items-from-the-example-apps-k)).
  `Window.performHaptic(kind)`, which a host maps to `View.performHapticFeedback` and which
  does nothing on the desktop. A long press, a drop and a page snap should be felt.
- **K14 · Terminal grid** (done, see [ROADMAP.md](ROADMAP.md#framework-items-from-the-example-apps-k)) (for H13c, shared with track E's E0): an element that draws a grid
  of monospace cells (character, foreground, background, bold, italic, underline, inverse)
  from a kept buffer, with a scrollback, a cursor, selection, and keys and text input turned
  into bytes for a program. The VT/ANSI parser (cursor moves, erase, SGR colours up to 24 bit,
  the alternate screen, bracketed paste) is common code with unit tests, apart from the
  element. A full screen of 80×40 cells paints without allocating, like `Text`. The editor's
  monospace metrics and virtualised lines (E0) reuse what this builds.

## Items

### H1 · Saved layout and a full dock

- A `LauncherStore` next to `AppCatalog`: `load(): String?` and `save(text: String)`, which hold
  the layout as text. The model writes the layout as a small JSON-like text of its own, so that
  `commonMain` needs no new dependency. Android keeps it in `SharedPreferences`, the desktop in
  `java.util.prefs`, the tests in memory.
- Saved: the dock's ids. H5, H7, H8 and H11 add their parts (pages, folders, widgets, settings)
  under keys of their own, and a version number lets a later layout read an older one.
- A full dock no longer drops its last app without asking. "Add to dock" is disabled there and
  says "Dock is full". Ids of apps that were uninstalled are dropped on load.
  Those of apps on a memory card that is not there, or not ready yet after a start, stay: their
  places show a card until it is back (`AppCatalog.isAbsent`).
- Tests: `LauncherTest`. A change to the dock survives a new model on the same store, a broken or
  older text falls back to the default dock, a full dock refuses another app.
- On the phone: change the dock, kill the process (`am force-stop`), start it again, and the
  dock is still the same.
- **Done.** `LauncherStore` with `MemoryStore`, and `LauncherLayout`, which writes a version line
  and a `dock` line and skips keys it does not know. A full dock shows a greyed-out "Dock is
  full". `refresh()` drops apps that were uninstalled and saves the result. Five new cases in
  `LauncherTest`. On a Galaxy S24, a dock with one app removed survived `am force-stop`.
  Learned: kpui has no place for settings (FEEDBACK, launcher point 7).

### H2 · Bars and text that read on any wallpaper

- Android: read `WallpaperManager.getWallpaperColors(FLAG_SYSTEM)`. With `HINT_SUPPORTS_DARK_TEXT`
  the status and navigation bars get dark icons, and the clock and the labels get dark text.
  Follow wallpaper changes with `addOnColorsChangedListener`. A `WallpaperTone` is passed into the
  model, so the desktop and the tests can set it.
- Until K3 lands, a soft dark gradient behind the clock keeps light text readable. With K3, a
  text shadow replaces it.
- Tests: the view with a light and a dark tone (which colours the text gets). Screenshots of both.
- **Done.** `WallpaperTone` (`Dark`, `Light`, `Unknown`) is state in the model. Android reads it
  with `WallpaperWatcher` (hints from Android 12, the main colour's luminance before that) and
  follows changes. A light wallpaper gets near-black text and dark bar icons, the drawer always
  light ones. Found on the Galaxy S24: Samsung's live wallpaper reports no colours for the home
  screen (`getWallpaperColors(FLAG_SYSTEM)` is `null`, and the lock screen's belong to another
  picture). So `Unknown` exists, with light text. It first got a soft shade at the top and the
  bottom; with K3 a text shadow replaced it, as Samsung's launcher does, because the shade made
  the wallpaper look duller than under Samsung's launcher. A new
  screenshot shows `launcher-home-light.png`. The navigation bar shows the wallpaper once
  `KpuiView` drops the contrast scrim for transparent content (PR #61).
- **Each bar by itself.** A picture that is dark as a whole can have a white sky, and the clock
  was white on it. Where the launcher may read the picture (access to all files), it looks at the
  strip behind the status bar and at the one behind the buttons (`BarGround`), and each gets
  light or dark signs by its own. Where it may not, or a strip is light in one half only, the
  white signs above get a soft shade that ends just below the status bar and leaves the rest of
  the wallpaper as it is.
- **The user has the last word.** Samsung's live wallpapers report no colours and cannot be read
  at all, and white signs were hard to see on a light pink one. "Status bar symbols" in the
  settings (Auto, White, Dark) picks the colour for the home screen, for the system's bar and for
  kpui's own; the drawer and the settings stay dark with white signs.
- **Light, but not all over.** Android calls a picture light only when dark text reads
  everywhere on it: a twentieth of dark places is too much. Every other picture counted as dark,
  and on a light pink one on the Galaxy S24 the white clock, the date and the labels could hardly
  be read. Now a picture Android calls neither light nor dark goes by how much of it has which
  colour (`WallpaperTone.ofShares`): a light one is `Bright` and gets dark text and dark signs,
  with a light glow around the text for its dark places; one in between, or light with more than
  a third of it dark, is `Unknown`, as a live wallpaper that says nothing, and its white text gets
  a stronger shadow than a dark wallpaper's. The main colour does not tell: since Android 12 it
  is the one to make a theme of, and of a pale pink picture with a few lines of a dark magenta it
  is the magenta. Android counts the colours and keeps the count in `WallpaperColors`, but shows an app
  the three main ones only. `sharesOf` reads the rest from the way the colours are packed for
  another process, and takes it only when all of it is as expected; otherwise the tone is
  `Unknown`. Before Android 12 the main colour is the one most of the picture has and decides
  (`ofMainColour`). Tests: `LauncherWallpaperTest` (the clock's contrast on such a picture, in
  pixels), `SystemWallpaperTest` (the tone of pictures as Android counts them, with the code of
  Android 12 and 15; 13, 14 and 16 passed by hand).
- **Samsung's own live wallpapers say nothing, and the phone a little.** On the Galaxy S24 (2027-01-02)
  the wallpaper's colours are `null`, so the tone stays `Unknown` and the clock was white on the
  light pink still. But the phone keeps settings of its own for its launcher: `need_dark_statusbar`
  was 1, `need_dark_navigationbar` too, and `need_dark_font` 0, perhaps because the picture is dark
  behind some of the labels. `SamsungWallpaper` takes a 1 as "light here" and a 0 as no word. A clock on a
  page's first row goes by what is behind the status bar just above it (`LauncherModel.topTone`),
  the labels below keep white text with the stronger shadow. Where that is not enough, "Clock and
  labels" in the settings (Auto, White, Dark) is the user's word for all of it (`homeTone`). The
  lock screen's picture showed that Samsung names seven main colours and not three, which
  `sharesOf` reads as well.

### H3 · App shortcuts and a fuller app menu

- The long-press menu lists the app's shortcuts (`LauncherApps.getShortcuts` with dynamic,
  manifest and pinned ones, at most four), each with its icon, and starts them with
  `startShortcut`. That requires being the default home app (`hasShortcutHostPermission`); without
  it, the menu leaves them out.
- More entries: "Uninstall" (`Intent.ACTION_DELETE`) for apps the user installed, and "App info".
- Pinned shortcuts that apps ask for (`LauncherApps.PinItemRequest` with `ACTION_CONFIRM_PIN_SHORTCUT`)
  go on the home screen once H5 has a place for them. Before H5 they are refused politely.
- Tests: with `SampleCatalog`'s made-up shortcuts, the menu lists them and starting one is
  recorded.
- **Done.** `AppShortcut` and four new methods on `AppCatalog` (`shortcuts`, `startShortcut`,
  `canUninstall`, `uninstall`). The model reads the shortcuts and whether the app can be removed
  once, when the menu opens. The menu lists up to four shortcuts, a separator, the dock entry,
  "App info", and "Uninstall" in red for apps that are not part of the system. Android asks
  `LauncherApps` for manifest, dynamic and pinned shortcuts (manifest first, then by rank), and
  uninstalls through `ACTION_DELETE` (`REQUEST_DELETE_PACKAGES`), so the system asks the user.
  On a Galaxy S24 as the default home app: Chrome's menu shows "Neuer Tab" and "Neuer
  Inkognitotab", which open Chrome; "Uninstall" on a user's app opens the system's dialog.
  Shortcuts have no icons yet, because menu items take none (FEEDBACK, launcher point 8).
  Requests to pin a shortcut waited for H5: the launcher declared no activity for them, so
  Android did not offer it as a place, and Chrome hid "Add to home screen" ([#104](https://github.com/EST2374/kpui/issues/104)).
- **Pinned shortcuts, done after H5.** `PinShortcutActivity` answers `ACTION_CONFIRM_PIN_SHORTCUT`
  with a card over the app that asks (`PinRequestView`: icon, name, the app, Cancel and Add) and
  accepts the `PinItemRequest`. The pins are Android's: `AppCatalog.pinnedShortcuts` reads them
  (`FLAG_MATCH_PINNED`) when the launcher comes back, a new one goes on the first free cell and
  its page is shown, and one its app took back leaves. On the home screen a pin is placed like an
  app (a page, a folder, the dock, saved under an id that starts with `pin:`) but is not in the
  drawer; whatever takes it off the home screen unpins it (`LauncherApps.pinShortcuts`). While
  the launcher is not the home app, Android tells it nothing, and the pins stay where they are.
  Tests in `LauncherTest` (placing, starting, saving, the dock, removing, a pin its app removed,
  the unknown case, the card's answers); screenshots `launcher-pinned` and
  `launcher-pin-request`. On a Galaxy S24 as the home app: Chrome's menu shows "Installieren und
  Verknüpfung erstellen" again, "Verknüpfung erstellen" brings up the card, the shortcut lands on
  the first page and opens the page in Chrome, and "Remove from home" unpins it. Left: widgets
  that apps ask to pin (`ACTION_CONFIRM_PIN_APPWIDGET`), shortcuts of a work profile, and a
  disabled pin shown greyed out instead of leaving.
- Also done, outside the plan: a tap on the time opens the clock app at its alarms
  (`AlarmClock.ACTION_SHOW_ALARMS`, which Samsung's clock opens only for apps with `SET_ALARM`),
  a tap on the date the calendar app (`CATEGORY_APP_CALENDAR`; viewing today's URI would need
  `READ_CALENDAR`). Checked on a Galaxy S24. Since W1 the time opens kpui's own clock, which
  the APK carries, without asking which clock.

### H4 · Gestures

- After I4: the long press, the swipe up and the click that a long press swallows come from the
  framework. The launcher's own timers and fields go, and FEEDBACK points 1 to 3 are closed.
  **Long press done:** the root's `onLongPress` decides between an app's menu, a lifted app and
  the edit mode; the 450 ms timer, its job and the hover link that cancelled it are gone, and
  the window holds the press and drops the click after it (FEEDBACK point 1). A mouse has no
  long press: a right click opens an app's menu, as before, and on a free place, the clock or a
  widget starts the edit mode. The swipe up stays the launcher's drag until the framework hands
  over a drag's velocity (below).
- A fling up opens the drawer by velocity, even when it is short. The drawer follows the finger
  while it moves (with H12). **Done:** the framework hands a touch drag's release speed to its
  `onMouseUp` (`MouseEvent.velocityY`); a lift faster than 500 px a second decides by its
  direction, so a short flick up opens the drawer and one down closes it, and a slower lift
  decides by distance (`PULL_TURN`) as before.
- A swipe down on the drawer, with its list at the top, goes back to the home screen. **Done
  ahead of I4**, with the same drag as the swipe up: on a touch screen the window passes a swipe
  on as a drag only when the list cannot scroll that way, so it arrives exactly at the top; a
  `ScrollHandle` checks the top for the mouse. Checked on a Galaxy S24. With I4 it becomes a
  framework drag like the rest.
- A swipe down on the home screen opens the notification shade. That is
  `StatusBarManager.expandNotificationsPanel`, a hidden API that launchers reach through
  reflection, with the `EXPAND_STATUS_BAR` permission. If it is blocked, the gesture does
  nothing; it never crashes. **Done ahead of I4:** a press on the home screen that moves down
  more than 48 px calls `AppCatalog.showNotifications()` once, not in the edit mode, where the
  finger moves apps. Checked on a Galaxy S24: the shade comes down.
- A double tap on an empty place locks the screen through an accessibility service that the user
  turns on (`GLOBAL_ACTION_LOCK_SCREEN`). The settings (H11) explain why it needs one.
  **Done:** the root's `onDoubleTap` locks when the second tap is on a free place of the home
  screen, the setting "Double tap to lock" is on (off at first, saved as `set double-tap lock`)
  and `LockService`, an accessibility service that takes no events and reads no window, is on.
  Without it the settings show a row that opens Android's accessibility settings, and a double
  tap does nothing; it never asks by itself. Checked on a Galaxy S24 (release build): a long
  press on a free place starts the edit mode, on a dock app opens its menu, and moving on drags
  it; the setting's row opens One UI's accessibility page, which lists "kpui Launcher" under
  installed apps; a double tap without the service leaves the screen on. Locking with the
  service turned on is not yet checked on a device.
- Tests: `LauncherTest` drives each gesture through I4's touch API with synthetic times.
  **Done** for the long press, the drags after it and the double tap (`fingerDown`, `holdFinger`,
  `tap`); the swipes still come as a touch's mouse events.

### H5 · Home pages with an icon grid

- The home screen becomes pages, each a grid of cells: 4×5 on a phone, more columns where the
  window is wider. The clock is an item on the first page (a widget once H8 is there). Pages
  are swiped sideways with snapping and a page indicator above the dock.
- The pager is a component in `kpui-components` built on I4's drag and fling, not code in the
  launcher. Other apps need it too (onboarding, photo viewers).
- "Add to home" in the drawer's menu puts an app on the first free cell. A page that becomes
  empty disappears.
- Saved with H1.
- Tests: the grid's cells at phone and tablet width, swiping between pages, adding to a full
  page goes to the next one.
- **Done ahead of I4,** with an edit mode that was not planned. Pages of a 4×5 grid whose cells
  hold an app or nothing: an app stays on the cell it was dropped on, and free cells stay free.
  Saved as one `page` line each in a version 2 layout, `-` for a free cell; an older layout gets
  the catalog's `defaultHome` (empty on Android). The clock stays above the pages. A swipe
  sideways turns them (a fifth of the width, a rubber band at the ends) and the strip goes on at
  the finger's speed; dots above the dock show where one is and turn them on a tap. "Add to home"
  (the first free cell) and "Remove from home" in the app's menu. An app is in one place only,
  a page or the dock. Pages stay, empty or not, until "Remove page" takes them; only a page
  that a drag opened at the side goes again when the app lands elsewhere.
  A long press on a free place starts the **edit mode**: outlined pages, a "−" on every app that
  takes it off, a press that moves drags at once, and a bar with Wallpaper
  (`ACTION_SET_WALLPAPER`), Add page, Remove page and Done; a tap on a free place, back and the
  home button end it.
  Not yet: more columns on wide windows. The pager is an element of `kpui-core` since (K11).
  Later, after the maintainer's first days with it as the home app: the clock became a widget in
  the grid (H8), a page turned by a drag at the side lands the app on the cell under the finger
  (it showed its outline in the first free cell, top left), and leaving the launcher (an app in
  front, the recent apps, the screen off) brings back the first page, out of the drawer and the
  edit mode, at once (`LauncherModel.leave()` from `onStop`; the edit mode used to survive the
  screen going off). A swipe turns a page at 15 % of the width instead of 20 %.

### H6 · Drag and drop

- A long press on an icon, followed by moving the finger, lifts the icon (with K1). It can then
  be dropped on another cell, in the dock, or on a neighbouring page by resting at the edge.
  Icons make room as it passes. On top, "Remove" and "Uninstall" are drop targets.
- From the drawer: a long press and a drag close the drawer and carry the app onto the home
  screen.
- Tests: dragging changes the saved layout, a drop outside every target returns the icon, and a
  drag at the edge changes the page.
- **Done ahead of K1.** A long press opens the menu; moving the finger then closes it and lifts
  the app, from a page, the dock or the drawer (which closes under it). It follows the finger
  with a shadow and lands on the cell under it; an app there moves on to the next free cell,
  with the ones between (the dock's apps make room). A full page or dock takes nothing. Resting
  28 px from a side for 0.6 s turns the page (past the last one a new page appears). At the top,
  "Remove" (or "Cancel" from the drawer) and "Uninstall" for apps that are not the system's.
  A drop anywhere else returns it. The drop targets are `onHover` on the cells (FEEDBACK,
  launcher 9). The framework got `Window.holdPress()`: after a long press the drawer's list
  must not take the move as a scroll. Checked on a Galaxy S24 as the home app: a long press
  and a vertical drag out of the drawer, dropping onto a new page at the edge, a swipe back,
  dragging into the dock and onto "Remove". Since K4 the lift and the drop are felt.

### H7 · Folders

- Dropping an icon on another makes a folder. A tap opens it as a popover (I3) with a grid and a
  name that can be edited. Dragging the last but one app out turns the folder back into that
  app.
- The folder's icon shows the first four apps small.
- Tests: making, opening, renaming and dissolving a folder. The saved layout has it.
- **Done.** A folder is a cell holding an id `folder:N`, with its name and apps in the model
  and in a `folder` line of the saved layout (the name escaped, so it may hold spaces). An app
  dragged onto another app's icon, or onto a folder, shows a halo there and lands in it; the
  rest of a cell still moves the apps aside, but only after the finger rests there for 300 ms,
  so that a finger on its way to the icon crosses the cell's edge without moving anything. A
  tap opens the folder over the home screen (a plain overlay, not an I3 popover: the window's
  gestures have to see the presses in it, to lift an app out). Its name is a text field. A long
  press lifts an app out, the folder closes under it, and a folder left with one app is that
  app again. A folder is dragged and removed like an app, has no menu, does not go into the
  dock or into another folder, and its badge adds up its apps'. Seven cases in `LauncherTest`;
  made, opened and dissolved by touch on the emulator. A folder takes as many apps as one puts
  in: its panel shows four rows of four and never grows past that, the rest scrolls inside it,
  and a mark at the side says where one is. Where there is less room (a phone on its
  side, the keyboard up) or the icons are set larger, fewer rows show and more scrolls.

### H8 · Widgets

- Android: an `AppWidgetHost` with its own host id. A picker lists
  `AppWidgetManager.getInstalledProviders()` with previews, then binds the widget
  (`bindAppWidgetIdIfAllowed`, otherwise `ACTION_APPWIDGET_BIND`) and starts the widget's
  configuration activity when it has one. The widget's `AppWidgetHostView` is a platform view
  (K2) in grid cells.
- Widgets span cells, are resized with handles after a long press, are moved with H6 and are
  removed with the menu. Their ids are saved with H1, and the host is told which ones are gone.
- On the desktop and in the tests, kpui-drawn sample widgets (clock, weather, now playing) take
  the same cells. Everything about the layout is tested there.
- On the phone: add a clock widget and a calendar widget, resize one, restart the launcher, and
  both are back.
- **Started with the clock.** The clock is a kpui-drawn widget that spans two rows of a page's
  width, where it was fixed above the pages before. A long press on it starts the edit mode;
  there a press that moves drags it onto any two free rows of any page (the side turns the
  page), its "−" takes it off, and the settings show it again on the first page with room. The
  cells under it take no app, and apps that make room skip them. Saved as a `widgets clock:page:row`
  line; a layout from before puts it on the first page with two free rows. The settings choose
  its alignment (left or centred) and size.
- **Done.** Android's own widgets: the edit bar's "Widgets" opens a picker
  over `getInstalledProviders()` (icon, app, size in cells). A pick binds the widget with
  `bindAppWidgetIdIfAllowed`, else the system's `ACTION_APPWIDGET_BIND` dialog asks the user,
  then the widget's configuration activity runs if it has one; a "no" anywhere frees the id.
  The widget takes the rows it asks for (`targetCellHeight`, else its minimum height) across the
  page's width, on the first page with room (a new page if none has), and is moved, taken off
  with its "−" and saved like the clock: `widgets clock:0:0 app-7:1:3:1`, the last number its
  rows when not two. The `AppWidgetHost` (own host id) gets told which ids are gone, and on
  start frees ids the layout lost. Its `AppWidgetHostView` is a K2 platform view: hidden while
  the drawer, a dragged app or itself being dragged covers any of it, clipped while the pages
  slide, and a long press or swipe that starts on it is still the launcher's. The desktop, the
  tests and the screenshots (`launcher-widgets`, `launcher-widget-picker`) use kpui-drawn
  weather and now-playing samples. Five cases in `LauncherTest`. Checked on the Pixel 8
  emulator: the bind dialog (cancelled), Clock's "Digital" with its configuration, Chrome's
  search bar, dragging, removing (the host's widget count drops), a tap that opens Chrome, a
  swipe that starts on a widget, the drawer over it, and a restart.
- **Narrow widgets (2026-12-18, the maintainer's wish for the small weather widget).** A widget
  that asks for fewer columns (`targetCellWidth`) takes only those: a 2×2 stands left, in the
  middle or right, where it is dragged, with apps in the cells beside it. Saved as
  `app-7:1:3:2:1:2` (rows, then column and columns) when narrower than the page; older lines
  still span it. On the page, rows of apps and the rows of widgets make bands, and a narrow
  widget lies over its cells in a box of its columns. `aNarrowWidgetStandsLeftInTheMiddle...`
  in `LauncherTest`, screenshots `launcher-widget-narrow` and `-edit`.
- **Apps move aside for widgets (2026-12-18, the maintainer's wish).** A widget dragged onto
  apps lands there: the apps it covers move on in reading order and push the ones after them
  as far as the next free cell; what finds none takes the free cells before the widget. While
  the finger rests, the page already shows them there, as for a dragged app. A widget added
  from the picker takes the top of the page shown with its apps moved aside, when no free
  rows are left and the page has room for them, before it goes to another page. Another
  widget still blocks: widgets do not push each other. `aClockOverAppsMovesThemAside` and
  `aWidgetWhereAPageIsFullOfAppsLandsNowhere` in `LauncherTest`, screenshot
  `launcher-widget-shove`.
- **Resizing (2026-12-25).** In the edit mode a widget has a handle in the middle of each side.
  Pulled, the side follows in whole cells, with a tick for each, and the apps and widgets it
  meets make room as for a dragged one, while the finger is still down; where the page has no
  room it stops before. The app decides which sides move and how small the widget gets
  (`resizeMode`, `minResizeWidth` and `minResizeHeight`), and hears of its size once it has
  settled. The clock keeps its rows: its size is a setting. Saved as before, by rows and
  columns. Three cases in `LauncherTest`, screenshot `launcher-widget-resize`.
- **"Remove page" asks first (2026-12-18).** The same question as for an app or a widget, with
  how many apps and widgets go with the page (`launcher-remove-page`).
- **The dock stands apart (2026-12-18).** An app may be in the dock and on a page or in a
  folder as well, the phone in the dock and in a folder of calls: "Add to dock" leaves the
  home screen's copy where it is, a drag from the drawer into a folder leaves the dock's, and
  the dock's minus takes only the dock's copy. A drag out of the dock still moves the app.
  Renaming a folder no longer squeezes the home screen above the keyboard: it keeps its height
  (`SystemAppearance.keyboardHeight`) and the panel moves to the top.
- **Since, from the maintainer's daily use on the S24.** The picker lists the apps that have
  widgets; one tap shows that app's widgets with previews (Android 12's `previewLayout`
  inflated through `RemoteViews`, else `previewImage`). It leaves out providers marked
  `HIDE_FROM_PICKER` or not for the home screen (Samsung's weather app has a hidden copy of each).
  A widget whose configuration is optional is placed without it, as Android's launcher does:
  Samsung's weather editor answers "cancelled" even to "save", which lost every such widget.
  A reconfigurable widget has a settings button in the edit mode, the only way to reach its
  settings again (they are not exported). Open: the native views may trail the pages by about
  a frame while they slide (seen in a screen recording, not yet measured).

### Daily use on the S24 (2026-12-04 to 06)

What the maintainer noticed with the launcher as their home app, and what changed:

- Home from an app brings the launcher back as it was left: the page, the drawer and its page,
  an open folder. A second press goes to the first page (`goHome`); the two are told apart as
  Android's launcher does, by window focus and `FLAG_ACTIVITY_BROUGHT_TO_FRONT`. The drawer
  opens at the page it showed last. A search, the edit mode, menus and drags end on leaving.
- A minus in the edit mode asks first ("Remove … from the home screen?").
- A sideways swipe over "All apps", the page dots or the edit bar turns the page and presses
  nothing: those controls now drop the click a swipe leaves behind, like the icons did.
- A phone on its side has the dock as a column at the right, smaller icons and clock, and a
  chevron without the label, so the five rows fit (they overlapped before).
- 2026-12-09, after Samsung's launcher on its side: the five rows squeezed into the height
  left icons, the clock and the widgets tiny (a one-row widget a sliver), and the pages, as
  wide as the window, reached under the dock past the cutout and the buttons' bar, hiding the
  fourth column. Now a page shows its rows in two halves beside each other (the first three
  at the left, the rest at the right; a widget across the middle moves the cut), so icons,
  clock and widgets keep their upright size, and the pages take the width the safe area and
  the dock leave. The drawer fits three rows instead of two.

### H9 · Notification badges

- A `NotificationListenerService` reports which packages have notifications. The user turns it
  on in the system's settings; the launcher's settings link there. Icons get a dot in the app's
  accent, or a count where the setting asks for one.
- Without the permission, nothing changes and nothing asks again by itself.
- Tests: the model with made-up notifications shows dots on the right icons and in folders.
- **Done** with counts: `BadgeListener` counts each package's notifications, without group
  summaries and ongoing ones (music, downloads), and the icons show the number in red at their
  corner, "99+" above 99. The settings turn them off, and while the user has not allowed
  notification access they offer a row that opens the system's page for this listener
  (`ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS`). Folders wait for H7.

### H10 · Search beyond apps

- The drawer's search ranks apps whose label starts with the query first, then by how often
  they are opened (counts saved with H1).
- More results under the apps: contacts (`READ_CONTACTS`, asked for on first use), a calculator
  for simple arithmetic, settings pages (`Settings.ACTION_*`), and "Search the web for …" as the
  last entry.
- Each source is an interface the desktop and the tests fill with made-up data.
- Tests: ranking, the calculator's answers, and the order of the sections.
- **Done.** `rankApps` puts apps whose label or one of its words starts with
  the query first, then those opened most often; the counts are a `launches` line in the
  layout. Under the apps (beside the search field, wherever the setting puts it) come the
  answer of a `Calculator` (`+ - * / % ^`, brackets, `×` `÷`, a decimal comma; a number alone
  is no calculation), up to three settings pages (`AppCatalog.settingsPages`, English labels
  with German keywords; "wifi" finds "Wi-Fi") and "Search the web for …"
  (`ACTION_WEB_SEARCH`, else the browser). Enter opens the first app, or where none matches the
  first result. `LauncherSearchTest`. On a Galaxy S24: `12*7+3` shows 87, `wlan` offers Wi-Fi,
  whose tap opens Android's Wi-Fi page.
- Contacts through U3's `ContactSource` and U1's `AccessModel`: with access, up to three
  contacts whose name or number match, after the calculation; a tap shows the contact in the
  contacts app. Without it, a name (two letters or more) gets a row "Find contacts too: allow
  access", which asks only when tapped. The contacts are read on the first search and again
  when they change; the launcher looks at the access each time it comes back. On a Galaxy S24
  (contacts allowed): "ma" lists three contacts, a tap opens Samsung's contact page. Waiting
  for the answer of a request is FEEDBACK, everyday apps 15.
- **Which search engine** (2026-12-23, X4): "Web search" in the settings has Startpage (the
  default), Ecosia, Qwant, DuckDuckGo, Google and "Phone's choice", which is the
  `ACTION_WEB_SEARCH` of before and mostly ends at Google. The result's row names who gets the
  words: "Search Startpage for …". The launcher sends nothing itself, the browser opens the
  engine's page (`SearchEngine`). A launcher from before the setting changes to the default too.

### H11 · Settings and icon packs

- A settings page (the launcher's menu on an empty place, and an icon in the drawer): grid size,
  icon size, labels on or off, how many apps the dock holds, the icon's shape, badges as dots or
  counts, the double tap (H4), and becoming the default home app (`RoleManager.ROLE_HOME`).
- Icon packs in the widespread format (`appfilter.xml` of packs that answer
  `org.adw.launcher.THEMES`) replace icons by component name and fall back to the app's own.
- Everything saved with H1, and applied without a restart.
- **Started:** a "Settings" button in the edit mode's bar opens a sheet with the clock widget
  (shown, alignment, size), where the drawer's search sits (top or bottom) and the badges. Saved
  as `set key value` lines; a value this launcher does not know keeps the default.
  The drawer's order: by name, or the user's own ("Custom", as Samsung's launcher has it), in
  which a long press and a drag move an app about the drawer's pages (resting at the side turns
  them) and the other apps make room; a bar at the top carries it onto the home screen instead.
  New apps come at the end; the search ranks as before. Saved as a `drawer` line of ids. Not yet:
  gaps in the drawer.
  **Folders in the drawer**, in the user's order only: an app dropped onto another's icon makes
  one, as on a page, and beside the icon the apps make room after a rest. The drawer's folders
  are its own (`drawer-folder` lines), so an app may be in one there and in one on the home
  screen; an older launcher shows their apps at the end. A dragged folder can be removed, which
  puts its apps where it stood; the search looks into folders.
  **Hidden apps**, "All apps" > "Hidden apps", lists every app to pick from; the
  drawer and its search leave the picked ones out, and what the home screen has of them stays.
  A hidden app leaves its place in the user's order and its folder in the drawer. Saved as
  `set hidden-apps` with the ids.
  **Icons:** "App names" shown or hidden on the home pages (the drawer keeps them), "Icon size"
  small, normal or large (0.86, 1 and 1.14 of the usual side, everywhere), and badges as a
  count, a dot or off; saved as `set labels`, `set icon-size` and `set badge-style`.
  **Grid:** "Apps on a page" is 4×5, 4×6, 5×5 or 5×6 (`HomeGrid`), saved as `set grid` in a
  version 3 layout, which an older launcher copies before it writes over it. `regrid` takes the
  pages along: everything keeps its row and column, what lost its cell moves to the next free
  one or to a later page, and a widget as wide as the page stays so. A page whose fifth column
  or sixth row is empty stands in the middle, half a cell in (`PageInset`), until something is put
  there; while it is arranged every cell is where it is. Icons shrink where five
  columns or six rows leave no room for them.
  **Shape:** "Icon shape" is as on the phone, round, soft, square or a drop (`IconShape`), saved
  as `set icon-shape`. On Android the launcher draws an adaptive icon's two layers itself and
  cuts them, from Android 8 on; an app that still brings a plain picture, and the badged icon of
  a work profile, stay as the phone shows them. Tiles and folders are cut the same way.
  **Dock:** "Apps in the dock" is up to 5, 6 or 7, or off; saved as `set dock-size`. Its icons
  shrink where so many would touch. What a smaller dock has no room for goes to the pages; a
  hidden one keeps its apps for the day it comes back.
  **Icon packs:** the packs made for ADW, Nova and most other launchers work: "Icon pack" lists
  the installed ones, and `set icon-pack` keeps the choice. `IconPackFilter` reads a pack's
  `appfilter.xml` and keeps only what is about installed apps; apps the pack does not know get
  its frame (back, mask, cover, scale) or stay as they are, and a calendar shows the day. A pack
  that is removed leaves the apps their own icons.
  **Clocks:** a clock's icon shows the time. A pack says which layers of a picture are the hands
  (`dynamic-clock`), a clock app says it of its own icon in the `com.android.launcher3` meta-data
  that Android's launcher reads; Google's clock, AOSP's and kpui's do (`ClockHands`,
  `ClockIcons.kt`). The hands turn with the minute while the launcher is in sight; a second hand
  is left out, it would have the screen drawn every second.
  **One app's name and icon:** "Name and icon" in an app's menu (`AppLook.kt`) gives it another
  name, everywhere in the launcher, and an icon from any installed pack or from a picture on the
  phone. A pack's pictures come from its `drawable.xml` and `appfilter.xml`, those that fit the
  app first, with a search; only the ones on the screen are read. Saved as a `look` line. A
  picture is kept as a copy in the launcher's files (`launcher-icons/`), a photo cut to the
  icons' shape, and does not move along to the released launcher.
  **A page of its own:** the sheet had grown to fourteen rows, so the settings are a page over the
  whole screen now (`LauncherSettingsPage.kt`), in groups: clock, icons, all apps, lock and status
  bar, more. A choice between two or three words stays in its row; what is more than that is a
  page of its own, on the settings' `Nav`, reached from "More". A new setting goes into its group.

### H12 · Motion and transitions

- The drawer slides with the finger and settles by velocity. Pages, folders and the menu open
  with short animations (I3's "Not done: opening and closing animations" comes first, in the
  framework).
- Apps open from their icon: `ActivityOptions.makeClipRevealAnimation` with the icon's bounds,
  which the click's `event.bounds` already carries.
- With K4, a long press, a drop and a page snap are felt (done 2026-12-21: the window plays
  the long press, `pager` the snap, the launcher the drop).
- **Started:** the drawer follows the finger up and down and glides the rest of the way in
  240 ms (it opens past a fifth of the pull), fading and sliding; the framework got
  `animate(..., from = ...)` for it, so that an element can glide in when it appears. Apps open
  from their icon with `makeClipRevealAnimation`, and the drawer stays until the app covers it
  instead of closing under the finger, which showed the home screen for a moment. The drawer
  is pages of a grid instead of one long list (the maintainer's wish), with dots and a search
  that starts at the first page. **Settling by velocity:** the drawer settles the way the finger
  flicked, even back against how far it came, and goes the rest of the way on a `Spring` that
  starts at the finger's speed (320 ms from rest, sooner after a flick); so do the pages.
- Work profile: apps of a managed profile (`LauncherApps.getProfiles()`) appear in a tab of
  their own, with the system's badge.
  **Done:** the drawer has the tabs "Personal" and "Work" when there is such a profile; the
  search looks through both. An id is the component and, for another profile, `@` and the
  profile's serial number, so a work app can stand on a page, in a folder or in the dock beside
  the user's own copy, with its own badge. In the user's order each tab is arranged by itself.
  The home app may pause the profile (Android 9 and later): a button in the tab does, its apps
  on the home screen are then pale, and a tap on one has the system ask whether to turn it on.
  From Android 15 on the kind of profile is known: second copies of chat apps are listed with
  the user's own apps, and Android's private space stays hidden. Shortcuts that work apps pin
  are not shown.

### H13 · Developer mode: commands, terminal and an assistant

A draft. A switch in the settings (H11) turns the launcher into a home screen for someone who
develops on the phone: the search runs commands, a page holds a terminal, and an assistant can
start apps and suggest commands. It stays the same launcher, with the same layout and settings,
so the daily home app is not replaced; with the switch off, nothing of it shows or runs. It is
also a test for kpui beyond a launcher: a terminal needs a cell grid, a fast stream of text and
a keyboard with Ctrl and arrows, all of which the editor (track E) needs as well.

What Android allows, which shapes the parts below. An app may run `/system/bin/sh` (toybox) as
itself, with its own rights only. Since Android 10 it may not run programs it wrote into its
own data (W^X) unless it targets SDK 28, which Play no longer accepts; that is why Termux
exists as an app of its own. So the launcher does not bring a Linux environment: it talks to
Termux where one is installed, and to its own `sh` where not. Rights beyond the app's (`pm`,
`am`, `settings`, `logcat` of other apps) come through Shizuku, which the user starts with
wireless debugging; without it those commands are left out, never asked for over and over.

**H13a · Commands in the search.**
- A query that starts with `>` is a command, not a search. It runs in Termux through its
  `RUN_COMMAND` intent (the user grants `com.termux.permission.RUN_COMMAND` and turns on
  `allow-external-apps` in Termux; the launcher explains both and links there), with the
  output returned through a `PendingIntent`. Without Termux, the launcher's own `sh` runs it.
- The output shows under the search as plain monospace text with the exit code, and can be
  copied. A command still running after 10 s keeps running in Termux's own session, with a
  button that opens it.
- Saved commands: a command can be pinned as a result that runs with one tap ("git pull in
  ~/kpui", "adb over Wi-Fi on"), saved with H1 as `cmd` lines.
- Developer tiles as search results and widgets (H8's kpui-drawn kind): wireless debugging on or
  off and its address, the device's IP, battery temperature, free memory, and the last lines of
  `logcat` for one app (through Shizuku).
- A `CommandRunner` interface in `commonMain`; the desktop runs a local shell, the tests a fake
  that answers from a table.
- Tests: a `>` query runs and shows its output and exit code, a pinned command survives a new
  model, an unknown runner (no Termux, no shell) shows why instead of failing.

- **Done (2026-12-25), its first part**, off until "Developer search" is turned on under
  Settings > For developers. A query that starts with `>` runs in `/system/bin/sh` as the launcher
  (`CommandRunner`, `ShellRunner`), in a folder of its own. What it writes streams in below the
  search in place of the apps, its last 1000 lines, with how it ended; a tap copies it, stops the
  command or keeps it. Kept commands show after a lone `>` and run with one tap; they are `cmd`
  lines of the layout. One command runs at a time, and none on unseen: closing the search or
  leaving the launcher ends it. The field asks the keyboard for no corrections
  (`TextInput.literal`). The desktop's launcher runs `/bin/sh`; the browser has no shell and so no
  such setting. **Left:** Termux instead of `sh` where it is installed.
- **Done (2026-12-25), the developer tiles as search results**, with the same switch: a search for
  "IP", "battery", "memory" or "wireless debugging" shows the value in a row of its own, read again
  every three seconds while it is in sight, and a tap copies it (`DeviceValue`,
  `AppCatalog.deviceValues`). **Left:** the same as widgets; turning wireless debugging on and the
  lines of `logcat`, which need Shizuku; the port of wireless debugging, which an app finds only in
  the network, with the INTERNET permission that the released launcher does without.

**H13b · An assistant in the search.**
- A query that starts with `?` (or a button next to the search field) asks a language model.
  The first one is Claude, through the Messages API with streaming, with a key the user enters
  in the settings. The key is kept in the Android Keystore (encrypted preferences on the
  desktop) and is never written into the H1 layout, logs or screenshots. Which model is used is
  a setting, with the newest Claude model as its default.
- The assistant gets tools that the launcher already has: list and start apps and shortcuts,
  open a settings page, search contacts (H10's sources, with the permissions they already
  have), and propose a command for H13a. A proposed command is shown, not run: a tap runs it.
  Starting an app needs no tap; anything else that changes the phone (a command, a setting)
  always does.
- The answer streams in as text under the search, with the tools it used listed. A follow-up
  question keeps the conversation until the search closes; nothing is kept after.
- An `Assistant` interface in `commonMain`; the HTTP client lives in the platform code that
  already exists (no new dependency without a reason in the PR), the tests answer from a script
  with tool calls in it.
- Tests: a scripted answer that calls "start app" starts it, one that proposes a command shows
  it unrun, the key is missing from the saved layout, an error (no network, a wrong key) shows
  a line, not a crash.

**H13c · A terminal page.** Depends on: K14.
- A page at the right of the home pages (or a widget of a page's size) with a real terminal:
  K14's grid connected to a session. With Termux, the session is Termux's shell through its
  `RUN_COMMAND` service in background mode with a pipe; if that proves too limited (no PTY, so
  no `vim` or `htop`), the fallback is a PTY of the launcher's own through a small JNI call to
  `forkpty` for `/system/bin/sh`, which W^X allows, as it runs a program of the system.
- An extra row above the keyboard with Esc, Ctrl, Alt, Tab and the arrows, as Termux has; it
  uses kpui's text input (M7) and passes keys on as bytes.
- The session survives leaving the launcher, not the process: a closed launcher ends it, as a
  closed Termux session would. Saved: nothing but the setting that the page exists.
- Tests: the grid against recorded output of `ls --color`, `top -n 1` and a program on the
  alternate screen; keys from the extra row arrive as the right bytes.
- On the phone: `ssh` into a machine, `htop` there, and the extra row, at 120 Hz without jank
  while output streams in.

Open questions for the maintainer: whether the assistant should also see the screen of the
launcher (the apps on it) by default; whether H13c should wait for track E's E0 or go first and
give E0 its grid.

## Measurements

Taken on a Galaxy S24 (120 Hz) on 2026-12-04: the debug build before and after the changes
above, then a release build (`assembleRelease`, signed with the debug key so that it installs
over the debug build with its data), and the drawer kept as views of their own.

| | Before | After |
| --- | --- | --- |
| Cold start (`am start -S`, process killed) | 650–690 ms to the first frame | |
| Back to the home screen from another app | 37–45 ms (`am start -W`, HOT) | 35–39 ms, one frame of 24 ms |
| Swiping home pages | p50 8 ms, p99 23 ms, 2.7 % janky | unchanged |
| Opening and closing the drawer | 24 frames, p50 18 ms, p99 73 ms: it jumped | 162 frames, p50 10 ms, p99 36 ms, 16 % janky |
| Scrolling the drawer's list / turning its pages | p50 16 ms, GPU 11 ms | p50 8 ms, GPU 2 ms |
| Idle on the home screen, 60 s | 50 ms CPU, 1 frame | |
| Screen off, 60 s | 80 ms CPU, 2 frames | |
| Memory (PSS) | 82 MB, 17 MB of it graphics | |

| | Release build | Release, drawer kept |
| --- | --- | --- |
| Cold start | 490 ms | 495–510 ms |
| Opening and closing the drawer | p50 9 ms, p90 16 ms, p99 40 ms, 12 % janky | p50 6–7 ms, p90 10–12 ms, p99 17–19 ms, 9 % janky |

For comparison, Samsung's One UI launcher on the same phone: drawer p50 5 ms, p90 7 ms, p99
22 ms, 6 % janky.

Measured again on 2026-12-31 (release build of `1ea9898fa`, Android 17, the phone charging over
USB; two runs each, all of it in [PERFORMANCE.md](PERFORMANCE.md), "On the phone"):

| | 2026-12-04, release | 2026-12-31 |
| --- | --- | --- |
| Swiping home pages | p50 8 ms, p99 23 ms, 2.7 % janky (debug build) | p50 5 ms, p90 6 ms, p99 14–15 ms, 1.8 % janky |
| Opening and closing the drawer | p50 6–7 ms, p90 10–12 ms, p99 17–19 ms, 9 % janky | p50 6 ms, p90 13–14 ms, p99 15–16 ms, 13 % janky |
| Scrolling the open drawer | p50 8 ms (debug build) | p50 6 ms, p90 9–10 ms, p99 16–17 ms, 9 % janky |
| Idle on the home screen, 60 s | 50 ms CPU, 1 frame | 50 ms CPU, 1 frame |
| Screen off | 80 ms CPU in 60 s, 2 frames | 80 ms CPU in 180 s, no frame |
| Memory (PSS) | 82 MB, the launcher alone | 164–264 MB, the process now holds every app, the phone and the SMS role |

The cold start was not measured again: the package holds the phone's roles and alarms by now,
and stopping it by force would take them from the phone in daily use.

What made the drawer cheap: the home screen's and the drawer's contents are views of their own
that stay in the tree, hidden while they do not show (`display: none` costs no paint), so a
pull renders only the root that moves them; whatever is fully faded is hidden instead of drawn
at opacity 0, which on Android is a full-screen `saveLayerAlpha`; and the drawer's shade is a
colour with alpha instead of an opacity. A view depends on whole entities, so the drawer's
open and moving flags moved into an entity of their own (`DrawerMotion`), or opening it would
have rendered the apps again (FEEDBACK.md, launcher 15).

Turning pages went the same way later (FEEDBACK.md, launcher 236): the strip that a swipe moves,
each page on it and the dots are views of their own, and the page that shows is an entity of its
own (`ShownPage`). At the desk, three full pages at scale 3, building a frame of a swipe takes
some 25 µs instead of 250 and allocates 5 KB instead of 343, the frame after the finger lifts some
125 µs instead of 650. On the phone, swiping pages came to a median of 5 ms a frame on 2026-12-31
(the table above).

### H14 · A guide on the first start

- The first time the launcher starts after it is installed, a short guide shows how it is used,
  a step per page over the real home screen: swipe up for the app drawer and down to close it,
  a long press for the app menu, a tap on the clock or the date for the clock or calendar app,
  and whatever H4 to H12 add (pages, drag and drop, folders, widgets).
- The last step offers to make the launcher the default home app (`RoleManager.ROLE_HOME`) and
  to turn on notification badges (H9); both can be skipped.
- "Skip" on every page. Whether the guide was finished is saved with H1, so it never comes back
  by itself, also not after an update; the settings (H11) can start it again.
- Written last among the items it explains, so it describes the launcher as it is, and its text
  changes with every item that adds a gesture.
- Tests: a fresh model shows the guide, a saved one does not; each step can be gone through and
  skipped, and skipping saves the same as finishing.
- On the phone: clear the launcher's data on a test device (never on the daily phone), start
  it, and walk through the guide.
- **Done** (`LauncherGuide.kt`): a card over the real home screen, which stays usable. A step
  about a gesture (the drawer, an app's menu, the edit mode) moves on by itself once the user has
  made the gesture and come back, and the card leaves the screen to whatever was opened. A small
  phone in the card shows the gesture a few times and then rests. The layout holds a `guide due`
  line only while the guide is not through; a launcher with any saved layout never shows it by
  itself. Not walked through on a phone yet.

### H15 · A game mode

A user asked for a "game mode for high performance". This is a draft: what the mode should do
is still open, and the first step is to ask what is wanted.

- **What a launcher cannot do.** CPU and GPU clocks, thermal throttling and other apps'
  priority belong to the system: Samsung's Game Booster, Android's Game Dashboard, and a
  game's own requests through `GameManager` / Android's Game Mode API. No ordinary app gets
  them, a home app included. The mode must not promise speed it cannot give.
- **What it could do:**
  - A switch in the drawer or the settings (H11) that turns on Do Not Disturb
    (`NotificationManager`, with the user's one-time grant of notification policy access)
    and hides the badges (H9) while it is on.
  - A games folder or page: the apps whose category is `CATEGORY_GAME`, started from there
    with the mode on, and the mode ending when the user is back on the home screen.
  - Fewer animations in the launcher itself (H12) while the mode is on, for a calmer screen.
- **What already holds.** The launcher draws nothing while it is out of sight, so a running
  game does not compete with it. A check on the S24: no frames and almost no CPU time for the
  launcher's process while a game is in front (`dumpsys gfxinfo`, `top`).
- Tests: the switch turns Do Not Disturb on and off through a fake platform, the games folder
  lists only games, and coming back home ends the mode.


### H16 · A kids mode

Asked as a benchmark of kpui more than as a product: a home screen a child can use, built
with the framework's ordinary pieces.

- "Kids mode" in the settings opens a list of every app; a parent picks the
  ones a child may open, then chooses a four-digit PIN and enters it again.
- The kids mode then replaces the whole launcher: the time and large drop-shaped tiles of the
  chosen apps, two to a row. No drawer, dock, edit mode, menus, search, drag or double tap;
  the model refuses them too, whatever calls it. Back only closes the PIN pad.
- "Parents" asks for the PIN; after five wrong ones the pad waits 30 seconds.
- Saved with H1 as a `kids` line, so it stays on after a restart; an older launcher skips the
  line. Uninstalling every chosen app ends it, or the screen would be empty.
- It is a comfort lock: an allowed app can lead elsewhere, and the notification shade, recent
  apps and the system's settings stay. A real lock needs Android's lock task mode as a device
  owner, which a home app on someone's daily phone does not get; Family Link and Samsung Kids
  do that properly.
- Tests: `LauncherKidsTest` (setup, a mistyped second PIN, wrong PINs and the wait, restart,
  older layouts, uninstalled apps).

### H17 · A status bar of kpui's own

A prototype, off by default: "kpui status bar" in the settings turns it on.

- A bar in kpui's look lies over the system's in every app: time, notification icons, Wi-Fi,
  mobile network, battery. Pulled down, it opens a panel that follows the finger: brightness,
  six quick settings, and the notifications with their buttons, to tap or swipe away.
- **How.** Two windows of `TYPE_ACCESSIBILITY_OVERLAY`, the only kind above the system's bar,
  held by the accessibility service that locks the screen (H4); it still takes no events and
  reads no window content. The notifications come from the badges' listener (H9). No root.
  The model and the views are common code (`statusbar/`), `StatusBarOverlay` feeds them.
- **The swipe.** Android hands a swipe from the top edge to its own bar, whichever window it
  began in, unless the window with the focus shows transient bars by swipe. The bar takes the
  focus with that behaviour while a finger is on it. A flick that is faster than the focus
  loses its finger: the panel then opens by itself, and the system's shade is dismissed.
- **It steps aside** on the lock screen and in apps that hide the status bar. A window above
  the bar is told nothing about the latter, so the display is asked every 700 ms while the
  screen is on.
- **On the home screen the wallpaper shows through.** The launcher hides the system's bar there
  itself. The signs are dark or white after the strip of the wallpaper behind them; Android
  shows an app that picture only with the access to all files, without it the tone of the
  whole picture decides, and white signs lie on a soft shade unless the strip is known to be dark. Android brings a hidden bar in
  with every swipe from the edge, so from the finger on the bar to the end of the panel the
  bar is opaque with the system's below it, as in apps.
- **What plays** stands beside the clock, as in One UI's bar: a drop with the cover and the
  title. A tap on it opens the player's card below the bar: the cover, the song, the headphones
  it is heard on, a line that waves while the music plays and takes a finger to any place in the
  song, the usual three buttons and the first two of the player's own. The same card stands in
  the panel, in place of the player's notification. A paused song keeps its pill for a minute.
  `PlayerWatcher` follows the media sessions, which Android shows to an app that may read the
  notifications. Not there: choosing the headphones from the card.
- **Something that goes on right now** stands beside the clock in the few letters its app has for
  the bar: a journey's next departure in Maps ("08:52", "2 stops"). It takes them from where
  Android 16 has apps put them (`setShortCriticalText`), so a timer or a delivery of another app
  shows as well. A tap opens the app; a song beside it keeps its cover.
- **Over kpui's apps it has their colour**, as the system's bar would: the weather's sky by day
  and by night, a page of a note. Each app says what it draws there (`KpuiView.onStatusBarGround`),
  in every process and package, to the provider of the launcher that has the bar, which answers
  only apps with its signature (`StatusBarTeller`, `StatusBarGrounds`). An app has nothing to do
  for it, but a root that draws a picture there reports a colour that fits
  (`reportContentBehindBars`), since the scene does not tell one.
- **What Android does not allow.** Over other apps the bar is opaque, for the system's is still
  drawn below; nor does Android say which colour the apps of others have there, so over those it
  has the theme's. Wi-Fi, Bluetooth and mobile data are only switched on the system's own pages.
- **Groups and players.** Notifications that their app or Android put in one group (a chat's
  messages) share a card that names the first three and counts the rest; a tap unfolds it into
  the single cards, "Show less" folds it, a swipe takes the whole group away, and all are folded
  again when the panel comes back. A player's buttons are the pictures its app drew, up to
  five side by side, as in Android's own panel; a screen reader still hears their words.
- **What it leaves out.** A notification with a layout of its own (a timer) stands under its
  app's name, without what it draws; buttons that ask for a typed answer are not shown.
- **On the S24 (2026-12-21).** Pull, flick, buttons and the camera in full screen work with
  One UI. Idle on the home screen the app took about 0.23 s of CPU in 90 s with the bar on and
  0.03 s with it off, the 700 ms check included. The panel ends above the navigation buttons,
  and One UI's second posting of the playing music is left out.
- **Open.** The cost over a whole day on battery; answers typed into a notification; groups and
  a player's buttons on a real phone (built and tested without one).
- Tests: `StatusBarTest` (the wallpaper behind the bar, the player, pull, flick, back, tiles,
  notifications, groups, a player's buttons, the switch).

### H18 · Which app does what

Whoever installs kpui has a phone that already does everything. The launcher lets them swap it
piece by piece (ROADMAP.md, X2) and never swaps anything by itself.

- **Where.** A step of the guide (H14), only on phones where kpui has an app to offer, and
  "Your apps" at the top of the launcher's settings, the same page.
- **The page.** A row per job, thirteen of them, with the user's own app and kpui's side by side,
  the one in use lit; a tap on the other switches, and back again. A tap on the row lists every
  app that can do it and says what comes along and what does not. "Use kpui for all" and "Back to
  mine" do it in one go. No app is uninstalled.
- **Who decides.** Home screen, phone, messages and keyboard are Android's: it asks in its own
  dialog, or on its own page where an app cannot ask (the keyboard, an app in another package,
  after a refusal). The icons follow once Android has changed it. The other nine are the
  launcher's: the tap on the clock and the date opens the chosen app, and the icons change places
  on the home screen, in the dock and in folders.
- **What is kept.** Someone new starts with the phone's apps, also where kpui's are installed.
  A launcher from before this page goes on opening kpui's clock and calendar, unless only the
  other one is on the home screen.
- **kpui's other apps follow.** A place in the calendar, a place or a date in a message or a QR
  code, and the camera's last photo open in the app chosen here (`ChosenApps`). Without a choice
  each goes on as before, as it does when the chosen app does not answer.
- **Across packages.** An app in another package than the launcher asks it for the choice whenever
  it comes to the front (`ChoicesProvider`, `content://<package>.apps`). Which apps somebody uses
  is private, so only an app with the same signature gets an answer; one that F-Droid signed with
  a key of its own goes on as without a choice. With two kpui launchers on the phone the home
  screen in use counts (`choicesThatCount`).
- **Not there yet.** "Get" for an app that is not installed waits for the first releases (X1). Of
  the released apps only the calendar opens another, for a place; the messages and the camera will.
- Tests: `AppChoicesTest`.

### H19 · A wallpaper that moves, hears taps and blurs

The launcher is a window over the system's wallpaper, which until now it only looked at (H2). A
home app is also the one that tells the wallpaper what goes on over it.

- **What the launcher says.** `WallpaperHost` (common code, `LauncherWallpaper.kt`): where the
  pages stand, in every frame of a swipe and of the glide after it; a tap on a free place; an app
  or a widget that lands on the home screen; how far the drawer has come. The view tells the
  model, the model tells the host of a change only. The desktop and the browser have no host.
- **Parallax.** On Android `SystemWallpaper` passes the pages on with
  `WallpaperManager.setWallpaperOffsets` and `setWallpaperOffsetSteps`. A picture wider than the
  screen moves with them, and a live wallpaper hears it (`onOffsetsChanged`). Fewer than four
  pages count as four (`WallpaperShift`), as in Android's own launcher, so that one swipe does
  not carry the picture from edge to edge. The strips behind the bars (H2) are read at the place
  the picture stands at, and again when it rests at another.
- **Taps and drops.** `sendWallpaperCommand` with `COMMAND_TAP` for a tap on a free place outside
  the edit mode and `COMMAND_DROP` for what lands on a page or in the dock, in the screen's
  pixels: live wallpapers that answer a touch do so under kpui's launcher too.
- **Blur behind the drawer.** From Android 12 on the wallpaper goes out of focus as the drawer
  comes, with the drawer's own motion (`FLAG_BLUR_BEHIND`, `blurBehindRadius`), on phones that
  blur behind windows and while they do (`addCrossWindowBlurEnabledListener`: not while saving
  power). The dark shade stays, so nothing changes where there is no blur. A skin whose drawer
  hides the wallpaper (Paper, Mono) asks for none.
- **What Android keeps for itself.** The wallpaper's zoom when an app opens
  (`setWallpaperZoomOut`) is not for apps. And Android blurs behind a whole window, not behind a
  part of one: the dock keeps its frosted look. A blurred copy of the picture in the dock would
  need the access to all files and does nothing for a live wallpaper.
- **Not there yet.** A switch for the blur in the settings, should it cost too much on a phone;
  a two-finger tap (`COMMAND_SECONDARY_TAP`); live wallpapers of kpui's own (`WallpaperService`).
- Tests: `LauncherWallpaperTest` (what the launcher says while a finger turns pages, taps, drops
  and opens the drawer), `SystemWallpaperTest` on the simulated Android (offsets, steps, commands
  in the screen's pixels, the window's blur, nothing before Android 12).
- **On an Android 12 emulator** (made to blur with `ro.surface_flinger.supports_background_blur`),
  with a picture two screens wide and five pages: the window manager has the offsets
  (`mLastWallpaperX=0.25` on the second page, steps of 0.25), the picture stands a quarter of its
  way further, the open drawer's window has `blurBehindRadius=66` and the picture's lines are
  gone behind it, and closed it has neither radius nor flag. Not tried: a live
  wallpaper that answers taps, and what the blur costs in frames and battery.
- **On a Galaxy S24** (Android 17, 2027-01-02): Samsung does not let apps blur what is behind them
  ("Blur supported on device: false"), so the drawer stays as it was. Samsung's `LayeredWallpaperService`
  has the offsets and does not move by a pixel, but its process took 2.9 instead of 0.8 seconds of
  processor time in two minutes of turning pages: a wallpaper known to stay put is not told
  (`SystemWallpaper.staysPut`). The launcher's own frames and battery did not change.

## How each item is checked

Every item has tests in `LauncherTest` (headless, phone width and with a virtual clock), new
screenshots where the look changes, and a check on a real phone with the launcher as the home
app. What was hard goes into FEEDBACK.md.
