# Feedback from building the example apps

Notes taken while an AI agent (Claude) built `examples/apps`, a chat app and a music player,
and later a launcher (see [its own section](#the-launcher)).
They cover what was hard, what had to be worked around and what helped. The point is to make
kpui easier to use for agents, and for people, who learn the framework from its code instead of
from experience. Every point names where it came up and what would have helped.

## Gaps in the framework

1. **`render()` does not know the window's size.** A real app needs a different layout on a
   phone (list *or* conversation) than on the desktop (list *and* conversation). Flex-wrap is
   enough for the gallery's cards but not for whole screens. Workaround: the host passes a
   `compact` flag into the view. That is wrong when a desktop window is made narrow.
   *Would help:* the window's size (or a size class) as reactive state that `render` may read,
   like `ThemeManager.current`.
   *Done (D2):* `windowSizeClass()` in `render`; the views lost their `compact` parameter and
   change layout when a desktop window is made narrow (`AppsTest`).
2. **No scrolling from code.** A chat has to stay at its newest message and jump there after
   sending. On `main` the scroll offset lives in private `ElementState` and nothing can set it
   (no `scrollToEnd`, no "stick to bottom", no reversed scroll container). The branch
   `feat/i2-scroll-into-view` may cover part of this. Workaround: none. On the Pixel 8 emulator
   the keyboard alone is enough: it shrinks the conversation, the conversation stays scrolled to
   the top, and the message just sent and the reply are below the visible area. Of all the gaps,
   this one makes a chat app feel broken.
   *Done:* I2 brought `Window.scrollIntoView`, which a view cannot reach from a handler. Now a
   view keeps a `ScrollHandle`, passes it with `trackScroll(handle)` and calls
   `scrollToBottom()`/`scrollTo()` from handlers, and `stickToBottom()` keeps a list at its end
   while it is there. The chat opens at its newest message, stays there as replies arrive and
   the keyboard opens, and jumps there on sending (`AppsTest`).
3. **Time in tests.** `HeadlessWindow.advance` moves the frame clock, but coroutines started
   with `Entity.launch` + `delay` follow the real clock on `Dispatchers.Main`. So a model with
   timers (a reply after two seconds, a playing track) cannot be tested through the window.
   Workaround: each model keeps its own virtual time, `advance(millis)`, which a coroutine
   drives in the app and tests call directly. *Would help:* a frame-clock-based timer API
   (`cx.after(ms)` / `Entity.every(ms)`) that `HeadlessWindow.advance` drives, or a
   documented test dispatcher.
   *Done (D4):* `HeadlessWindow(..., clock = VirtualClock())` runs coroutines on virtual time
   that `advance` moves. The models lost their own time (`realTime`, `advance`, the ticker):
   the chat waits for its replies with `delay` in a coroutine per message, the player counts
   the position in one while it plays, and `AppsTest` and the screenshots move a window's clock.
   One thing to know: an entity keeps the dispatcher of its first coroutine, so a test makes
   its window (which installs the clock) before it sends a message or plays a track.

4. **No back navigation on Android.** `KpuiView` did not pass on the system's back gesture or
   button, so back closed the activity, even with a chat or a playlist open. A person trying the
   apps on a phone noticed it first. Workaround (never merged): `BackNavigation` in
   `examples/android`, which registered an `OnBackInvokedCallback` (Android 13+) only while the
   model had somewhere to go back to, with `onBackPressed` below 13. That is platform code every
   kpui app would have had to copy, and with target SDK 36+ `onBackPressed` is no longer called
   at all, which is easy to get wrong.
   *Done:* `onBack { }` on an element takes back while the element is shown; the one painted
   last wins. `KpuiView` registers the callback exactly while one is shown, and the desktop
   hosts send the mouse's back button. Both apps add it in `render`
   (`if (compact && open != null) onBack { model.closeChat() }`), and `AppsTest` presses back.

## Things that took searching

5. **Finding elements in tests.** `ComponentsTest` clicks fixed coordinates (`click(30f, 30f)`).
   An agent cannot see the layout, so it either guesses pixels or reads them off a screenshot.
   *Would help:* a lookup in `HeadlessWindow`, e.g. `window.boundsOf(id)` or
   `clickText("Send")`, using the element ids and hitboxes that already exist.
   *Done (D4):* `clickText`, `click(id)`, `boundsOf`, `find { }` and `shows`; `ComponentsTest`,
   the screenshots and `AppsTest` use them. The apps' controls without a label got an `id`
   (`"back"`, `"send"`, `"previous"`, `"repeat"`, ...), and the chat no longer exports its row
   heights for tests to compute positions from.
6. **The theme is global.** `ThemeManager.light/dark` is process-wide state, so an app that
   wants its own colours overwrites it. `Screenshots.kt` renders several apps in one process
   and has to reset the theme between them. *Would help:* a theme per window, or per subtree
   (`themed(theme) { ... }`).
   On Android it is worse: the gallery, the chat and the player are three activities in one
   process, so each `onCreate` has to install its theme and the gallery has to put the default
   back.
   *Done (D3):* `ChatView` and `MusicView` bring their own `Themes` through `surface(themes)`;
   the activities, `Main.kt` and `Screenshots.kt` set and reset nothing, and the gallery's
   screenshots give each window its own mode (`window.themes`).
7. **Fill or outline is the caller's call for every icon.** `icon(path)` fills,
   `icon(path) { stroke() }` draws the outline, and the path data does not say which one it was
   drawn for. A wrong guess shows up only in a screenshot (a filled "search" glass is a black
   disc). Workaround: comments in `AppIcons`, and a `stroke` flag on every helper that takes a
   path. *Would help:* an `IconData(path, stroked)` type instead of a bare string.
8. **`center()` does nothing on a plain `div`.** A `div` is a block until `row()`, `col()` or
   `flex()` makes it a flex container, so `size(40.px); roundedFull(); center()` puts the
   initials in an avatar at the top left, without an error. In CSS the same mistake behaves the
   same way, so an agent (or a person) who knows CSS makes it too. It was the only bug in the
   first screenshots, in eleven places. The gallery always writes `row(); center()`, but nothing
   says it has to. *Would help:* let `center()`/`items*()`/`justify*()` make the box a flex
   container when it is a block (Tailwind cannot do this, kpui can), or at least say so in their
   KDoc.
   *Done, a little differently:* a block now honours `items*()`, `self*()` and `justify*()` like
   a column, instead of switching to a row. `center()` on a plain box centers what is in it,
   several children stay stacked (as `align-content` does on blocks in today's CSS), and a block
   that sets no alignment lays out as before. Making the box a flex container would have put
   stacked children side by side.

## Smaller things

- No horizontal "shelf" (a row of cards that scrolls sideways and snaps). `overflowXScroll()`
  works with Shift + wheel (the AWT host turns it into a sideways delta), a touchpad and touch.
  A plain wheel over the row scrolls the page, which is right, but nothing hints that the row
  scrolls at all once its scrollbar is hidden. That one has to be found in `Application.kt`.
- `Text` wraps inside `maxW(Fraction(0.65f))` and the bubble shrinks to fit its text, as it
  should. That just worked, which is not a given in layout engines.

## What made it easy

- The Tailwind-like names (`row()`, `gap()`, `p()`, `roundedFull()`) are guessable, and
  `grep '^fun <S : Styled>' Styled.kt` lists them all in one go.
- `Text.size(Int)` is a deprecated error with a message that says what to write instead. That
  is exactly the kind of guard rail that helps an agent who guesses.
- Both apps compiled almost at the first try (one name clash: a `private set` property and a
  function `setPlaying` have the same JVM signature, which is Kotlin, not kpui), and the
  screenshot task made every layout mistake visible within a minute.
- `AGENTS.md` (commands table, "Toolchain facts that are easy to get wrong") saved several
  wrong turns. The gallery is a good, compact reference for each component's signature.

## The launcher

`launcher/` is a phone's home screen: a clock, a dock, and an app drawer with search that a
swipe up opens; a long press on an app opens its menu (into or out of the dock, the app's system
page). On Android, `LauncherActivity` is a real home app: it lists the installed apps through
`LauncherApps` and draws over the user's wallpaper. Checked on the Pixel 8 emulator as the
default home app (swipe, tap, search + Enter, long press, pinning, back, the home button).

1. **No long press.** A launcher, and every touch app with item menus, needs one. Built in the
   view from `onMouseDown` (start a coroutine that waits 450 ms), `onMouseUp` and a move of more
   than 10 px (cancel it), and a flag that swallows the click that follows the lift. The hard
   part: when the finger starts to scroll, `KpuiView` cancels the press, and the element hears
   of it only through `onHover(false)`, because the host also calls `mouseExit`. That link is
   nowhere written; without it a press that turns into a scroll of the drawer opens a menu
   half a second later. *Would help:* `onLongPress { event -> }` on `Div`, timed by the window
   (with the platform's slop and timeout) and cancelled by `cancelPress`, which also keeps the
   click from firing.
   *Done (I4, LAUNCHER-ROADMAP.md H4):* the root's `onLongPress` replaced the timer, its job and
   the `onHover(false)` link; the window cancels it when the touch scrolls and makes no click of
   the lift. Still the launcher's own: the root decides what the long press means from fields
   that the pressed app or widget set on the way up (`event.propagate()` where it means
   nothing), and the click a swipe or drag leaves behind, which the window still sends when the
   finger lifts over what it pressed. A mouse has no long press; a right click starts the edit
   mode instead.
2. **`onScrollWheel` captures touch swipes.** The home screen first opened the drawer on the
   mouse wheel too. On the device a swipe up then opened the drawer already scrolled to its
   end. `Window.canScroll` counts any element with a scroll handler as scrollable, so
   `KpuiView` turned the swipe into scroll events instead of a drag; the handler opened the
   drawer, and the rest of the swipe went to whatever was under the finger's start point *now*:
   the new drawer's grid. Desktop tests cannot see this, since `HeadlessWindow` has no touch
   gestures. Workaround: no wheel on the home screen. *Would help:* `ScrollEvent` saying whether
   a wheel or a finger made it (or `onScrollWheel` reaching only wheels), and a touch scroll
   staying with the element it started on. *Fixed in the framework* after it struck again in
   Maps (183): `onScrollWheel(fingers = false) { }` reaches only wheels and touchpads.
3. **No drag or swipe gesture.** The swipe up is `onMouseDown`/`onMouseMove`/`onMouseUp` with
   the start point in a field of the view. It works, but every app rewrites it, without
   velocity (a fast short flick does not count). *Would help:* `onDrag { start, delta, velocity }`
   or at least `onSwipe(direction)`, which the touch host already has the numbers for.
   The swipe down that closes the drawer relies on something written nowhere: on a touch
   screen, `KpuiView` sends a drag as mouse moves only when nothing under the finger can scroll
   that way, so at a list's top a swipe down arrives as a drag, and anywhere else it scrolls.
   *Done:* I4 made the drag and the scroll the window's, and a touch drag's `onMouseUp` now
   carries the speed the finger lifted at (`MouseEvent.velocityX/velocityY`, from the same fit
   as a list's fling). A flick up of 40 px opens the drawer, a flick down closes it, and the
   drawer glides on as fast as the finger left it (H4, H12). The start point still lives in a
   field of the view; an `onDrag` that keeps it would save that, but no app needed more yet.

4. **Drawing over the wallpaper took reading `KpuiView`.** A wallpaper theme alone is not
   enough: `surface` reports the theme's colour, and `KpuiView` paints the activity window's
   background in it. It works with `bg(Color.Transparent)` and
   `reportContentBehindBars(dark = true, color = Color.Transparent)` *after* `surface` (which
   reports first). Even then the three-button navigation bar stayed opaque: Android puts a
   contrast scrim behind it, and `window.isNavigationBarContrastEnforced = false` works only
   after `setKpuiContent`, because building the decor reads the theme's value over it (found on
   the Galaxy S24; the gesture bar of the emulator has no scrim). *Would help:* one sentence in
   `KpuiView`'s KDoc, or a `surface` that is transparent by asking and has the host drop the
   scrim when the content behind the bars is transparent.
   *Done:* `KpuiView` drops the scrim itself while the content reported behind the bars is
   translucent (`applySystemBars`), and puts it back when it is not.
5. **No text shadow.** The clock sits on the user's wallpaper; on a light one (the emulator's
   default is white at the top) white text is barely readable. `shadow()` is for boxes only.
   *Would help:* `textShadow(...)` on `Text`, as CSS has.
   *Done:* `textShadow(...)` in `Styled.kt`.
6. **Android icons into kpui.** `Image(width, height, bitmap)` with an `android.graphics.Bitmap`
   works because that is what the Android renderer draws; found by reading `Scene.kt` and
   `AndroidSceneRenderer`. `decodeImage` wants encoded bytes. *Would help:* `Bitmap.toImage()` and
   `Drawable.toImage(size)` in `dev.kpui.android`.

7. **Nowhere to keep settings.** Saving the dock (LAUNCHER-ROADMAP.md, H1) took a
   `LauncherStore` interface, one implementation per platform (`SharedPreferences` on Android,
   `java.util.prefs` on the desktop) and a text format of its own, since `commonMain` has no
   serialization. Every app that remembers anything writes the same three pieces again.
   *Would help:* a small key-value store in kpui (`Kpui.settings` with strings, numbers and
   lists), which each host backs with what the platform has, and a memory one for the tests.
   *Done (K7):* exactly that. The launcher keeps its `LauncherStore` all the same: it is
   someone's home screen, and moving its saved layout is not worth the risk.

8. **Menu items take no icon.** An app's shortcuts come with icons, and Android's launchers
   show them in front of the label. `MenuScope.item` has a label, a shortcut text and the
   danger colour; to put a picture in front, the launcher would have to move a child inside
   the `Div` that `item` returns. So the shortcuts are text for now. *Would help:*
   `item(label, icon = ...)` with an `Image` or a path, as menus in desktop toolkits have.
   *Done:* `item`, `action` and `submenu` take `icon = { }`, a block that draws a picture in
   front of the label; the menu shows the shortcuts' own icons, and one for each of the
   launcher's entries.

9. **No drag and drop, no drop targets.** Pages, a lifted app and places to drop it (LAUNCHER-ROADMAP.md,
   H5 and H6) are built from the mouse handlers again: the root of the view sees every press
   last and decides between tap, long press, swipe and drag, with fields that the app or
   control under the finger sets on the way up. The drop targets are `onHover` on each cell,
   dock slot and drop zone, because the window updates the hover under a held button too and
   calls the old target's `onHover(false)` before the new one's `onHover(true)`. Both facts are
   written nowhere; the picture under the finger has to take no input, or it would be the
   only thing hovered. A long press in the drawer followed by a move first became a scroll of
   the list: `KpuiView` asks `canScroll` once the finger passes the slop. That one needed the
   framework: `Window.holdPress()` keeps a press from becoming a scroll (`feat/hold-press`).
   *Would help:* K1 of LAUNCHER-ROADMAP.md, `onDragStart`/`onDrop` with the position on any
   element, and a long press that holds the press by itself.
10. **`left()` moves only absolute elements.** The pages are a strip moved by `left(...)`, which
    did nothing on a `relative()` element: offsets apply only with `absolute()`, and
    `relative()` merely restores the default. Found in the tests (the next page stayed out of
    sight). *Would help:* offsets on relative elements, as in CSS, or `relative()` documented as
    taking none and the inspector flagging an offset that is ignored; for a pager, a
    `translate(x, y)` that moves the paint and the hitboxes without a new layout.
    *Done:* `translate(x, y)` moves the paint and the hitboxes together, and `pager` (K11)
    is the whole strip. Offsets on a `relative()` element still do nothing.

11. **Nothing glides in.** `animate` starts at its target the first time, so a panel that is
    added to the tree (the drawer) appears at once and only animates when it changes later. The
    drawer needed both: in when it appears, out before it goes. *Fixed in the framework:*
    `animate(target, from = 0f)` starts there when the element appears. Gliding *out* still
    takes the app keeping the element for the animation's length (`drawerMoving` in the model).
12. **A fading overlay still takes input.** While the drawer glides out at a low opacity, its
    apps keep their hitboxes over the home screen. *Would help:* a way to make an element and
    its children take no input (`pointerEvents(false)`), as CSS has.
    *Done:* `inert(!open)`, which the drawer now has on its way out.
13. **`boundsOf` finds only elements with input.** A test could not ask where the drawer's grid
    or a page is, only where an app or a cell is (things with handlers or an id given to an
    interactive element). The error lists what it knows, which made this quick to see.
    *Would help:* bounds of any element with an id, visible or not.
14. **`renderPng` plays animations to their end.** A test that drew the frame after "back" to
    see the drawer gliding out found it already gone: the headless window renders frames until
    none is requested. *Would help:* a `renderFrame()` that draws exactly one frame, next to it.
    *Done:* `HeadlessWindow.renderFrame()`.
15. **A view depends on a whole entity.** The drawer's apps read the model, and so did the flag
    that says the drawer is open; opening it rendered every app again. Keeping them took moving
    two flags into an entity of their own behind the model's properties, and the home screen
    and the drawer into child views. *Would help:* dependencies per `state` property, or a
    note in ARCHITECTURE.md on splitting a model for this.
16. **Hover order between an element and its parent.** A finger that jumps onto an icon hears
    the icon's enter before its cell's, and a cell rebuilt by a render can hear its enter again.
    The folder target needed a flag for "over the icon" to keep the cell's timer from moving
    the apps. *Would help:* a drop-target API (K1) that reports the innermost target, or a
    documented order of enter events.
17. **What a platform view paints shows through a transparent native view.** A widget box
    first had a grey placeholder with the widget's name, for while the native view is hidden.
    Android's widgets have transparent parts (the clock's corners), and the placeholder showed
    through them: kpui's canvas is under the native view, not hidden by it. Now the launcher
    paints nothing in the box of an app's widget. *Would help:* a sentence in `PlatformView`'s
    KDoc, or the host clearing the box's pixels while the native view shows.
18. **A covered native view hides as a whole.** K2 hides a native view when anything kpui
    paints later overlaps it, even a corner: the drawer gliding in hides the widget at once
    rather than covering it bit by bit. It is right for a home screen (the content painted in
    the box shows meanwhile), but a video under a small tooltip would blink. *Would help:* a
    choice per platform view between hiding and clipping out what covers it, where the shapes
    allow it.
    *Done (K12) for views that draw into the window:* `addPlatformView(key, view, inPlace =
    true)` draws the view in its place among kpui's elements, so what covers it simply lies
    over it. A widget could use it too; the launcher keeps hiding, as before.
19. **A glide-in plays again whenever the element's id changes.** Icons that make room glide
    from their old cell with `animate(..., from = 1f)`, keyed by that cell. The edit mode adds
    an outline before the page's grid, which shifts the grid's sibling index; coming back keys
    the pages anew. Either way every icon got a new `ElementId`, and each one that had ever been
    pushed aside glided over again from its old cell: apps "moved for no reason" on a long
    press. The launcher now forgets the old cell once the glide is over, which needs a timer
    and a state just to build the icons again. *Would help:* a note in `animate`'s KDoc that
    `from` applies to every new `ElementId`, not only to an element added to the tree, or a
    one-shot transition that is over once it has played.
20. **A test cannot click a row that is scrolled away.** The kids mode's setup lists every
    app in a scrolling column; `click("kids-app-sample.music")` fails with "No visible element"
    because the row is below the fold. The test picks apps near the top instead. *Would help:*
    `HeadlessWindow.click` scrolling the element into view first (I2's `scrollIntoView` is
    there), or a `scrollTo(id)` for tests. *Done:* `scrollTo(key)`; `click` stays honest about
    what a user could click.
21. **What made the kids mode easy:** it took one entity, one file of views and no framework
    change. Returning early from `render` swaps the whole launcher, and none of the home
    screen's gesture handlers reach the tiles. `VirtualClock` let a test wait out the 30
    seconds after wrong PINs. One snag that is Kotlin's, not kpui's: a `private fun wait()` in
    an `Entity` clashes with `Object.wait()` on the JVM ("accidental override").

What made it easy: `contextMenu` (anchored at the press, and above it when there is no room
below), `onBack`, `windowSizeClass()` for four columns on a phone, `surface`
keeping the content out of the system bars, and the test tools: `boundsOf(id)` found an app
to press, and the `VirtualClock` let a test wait out the long press.

## Everyday apps (APPS-ROADMAP.md)

1. **A handler cannot reach its window.** `Window.ask` (K10) needs the window, but a click
   handler and a model have none: `Kpui.currentWindow()` is the window being drawn, not the
   one handling input. The apps hand their models a `PlatformAsker` instead, which the
   activity, the desktop or the test fills. *Would help:* the window that dispatches an event
   reachable from the handler (`event.window`, or `currentWindow()` during dispatch), so that
   asking needs no plumbing.
   *Done:* `event.window` is the window that dispatches the event.
2. **The model needs the window, the window needs the model's view.** `HeadlessWindow` and
   `setKpuiContent` take the root view when they are made, so a model that asks through the
   window is made first with an asker that finds the window later (a `lateinit`). It works,
   but every app meets it. *Would help:* the window passed to the root view's factory, or a
   window made before its content.
3. **The activity resumes right after the system's dialog.** An app looks at its permissions
   in `onResume` (the user may have changed them in the settings), and Android resumes it
   when the permission dialog closes, after the request's answer. A look cannot tell a refusal
   for good from a plain one, so `AccessModel` keeps what the request found. Worth a line in
   `PermissionRequest`'s KDoc for every app that does the same.
4. **No way to load pictures lazily.** The contacts' thumbnails are decoded with the list,
   all of them, before it shows; with a few hundred contacts that is fine, with thousands it
   is not. *Would help:* K8 (an image source that decodes off the UI thread, shows a
   placeholder and lets the element redraw itself when the picture arrives).
   *Done (K8):* `img(ImageRequest(...))` decodes off the UI thread and is drawn when it has
   arrived.
5. **Not kpui, but worth knowing: Android has no public map from a country to its calling
   code.** Searching `0650` must find `+43 650 …` on an Austrian phone. The search compares
   digits without knowing the code (a leading `0` is dropped, a leading `+` or `00` may be
   followed by one to three digits of code) instead of normalizing with the country.
6. **No long press for an element.** Holding `0` types `+` and holding the backspace clears
   the number. Both are built in the model: `onMouseDown` starts a coroutine with `delay`, and
   `onMouseUp` on the pad cancels it, as the launcher does with its own timer. A finger
   lifted outside the pad is not seen, so the hold acts anyway. *Would help:* I4's long
   press as an element handler (`onLongPress { }`) that the window cancels when the press
   ends anywhere or becomes a scroll.
   *Done (I4):* `onLongPress { }` on an element, which the window cancels.
7. **Haptics go around kpui.** The dial pad's tick calls `View.performHapticFeedback` on the
   activity's `KpuiView`, reached through the app's own `PhoneLine`, because K4 is not built
   yet. *Would help:* K4 (`Window.performHaptic(kind)`). *Done:* K4 (2026-12-21); the dial pad
   calls `event.window.performHaptic(Haptic.KeyPress)`, the line only plays the tone.
8. **`id()` inside `text { }` points at the wrong element.** A `Text` has no `id`, so the
   call resolves to the enclosing `div`'s, and `@KpuiDsl` rejects it with "cannot be called in
   this context with an implicit receiver". The message does not say that `Text` lacks `id`.
   *Would help:* `id` on every element, or a deprecated `Text.id` that names the reason.
   *Done, by the message:* `Text.id` exists and is an error that says that a text is found
   by what it says, or belongs into a `div { id(...) }`.
9. **No dates in common code.** A call log needs the local day of a time, its name and the
   time as the phone shows it. Common code has no time zone and no calendar, and adding
   `kotlinx-datetime` would be a new dependency. The app defines `Dates` with `java.util`
   on Android and a small UTC calendar for the tests. *Would help:* a `Dates`-like service of
   the host, or `kotlinx-datetime` as the framework's choice.
10. **Loading on demand from `render`.** MMS pictures load when their bubble is drawn:
    `render` calls `model.picture(key)`, which returns what it has and starts a coroutine
    for the rest, whose result is state, so the bubble draws again. It works because the
    list renders only the rows in view, but it is a side effect in `render` that each app
    has to get right (load once, drop the old ones, load again when needed). *Would help:*
    K8, the same as point 4.
    *Done (K8):* as point 4.
11. **Two `GalleryView`s.** The component gallery and the photos app both have a
    `GalleryView`, so the desktop example imports one of them under another name. Not kpui's,
    but a sign that "gallery" means two things in this repository.
12. **`boundsOf` finds only elements that take input.** A grid cell without a handler has
    an `id` but is not in the window's hitboxes, so a test cannot ask where it is ("No visible
    element with id"). The photos tests look at the drawn pictures instead. *Would help:*
    `boundsOf` falling back to the laid-out elements, or naming why it found none.
    *Done, by the message:* the lookup says that the element is there but takes no input,
    and what to do instead.
13. **No pixel filters or transforms for an image.** The photo editor (G9) needs a picture
    turned, mirrored, cropped and coloured live while a slider moves. kpui's `img` can only
    fit a whole picture into a box: no rotation, no source rectangle, no colour matrix. The
    editor therefore edits ARGB pixels in common code (`PhotoEdit.apply`) and asks the
    platform for an `Image` of the result each time, about 1.5 MP per slider step on the CPU.
    It is fast enough on the S24, but a 12 MP preview would not be. *Would help:* a colour
    matrix and a source rectangle on `img` (Skia and Android's `Canvas` both have them), and
    rotation as a transform on any element; and a common way to make an `Image` from pixels,
    which each `MediaSource` now does itself.
14. **No drag gesture with a start.** Dragging a crop corner or swiping between photos needs
    where the finger went down; `onMouseMove` with `isDragging` gives only the position now.
    The view keeps the start in fields set by `onMouseDown`, which AGENTS.md warns about for
    painting but which is the only way for a gesture. A swipe that the picture follows needs
    K11's pager. *Would help:* I4's `onDrag { start, delta, ended }`.
    *Done:* `onDrag { }`, whose events carry the start, the step, the whole way and the end.
    The crop box uses it.
15. **Window size is not the room a view has.** The editor sizes the picture so that the crop
    handles fit, from `windowSize()` minus the bars and `SystemAppearance.safeArea`, by
    hand. *Would help:* the laid-out size of an element available to its children (a
    `boxWithConstraints`), or overlays that are not clipped by `overflowHidden`. *Done:*
    `onSizeChange` tells the editor its stage's size, and nothing is taken off by hand.
13. **A shared loader and a test's dispatcher.** K8's `Kpui.images` is one for every
    window, and a test's window that closes before its dispatcher ran the scheduled start left
    the loader waiting for good. Fixed in the loader; a global with coroutines is easy to get
    wrong this way.
    *Done.*
14. **Frames while flinging the grid.** On the S24 (release build) a fling through the photos
    costs p50 14 ms, p99 17 ms (gfxinfo), with 0.2 % janky frames and every cell filled
    during the fling. Most of it is on the render thread: issuing the draw commands takes
    7.5 ms (p50) and the GPU 10.6 ms, for about 40 small bitmaps, eight headers and a few
    badges a frame. The launcher's drawer is at 8 ms. *Would help:* finding out what the
    Canvas renderer issues per picture (one `save`/`restore` and a paint reset each), or the
    GPU renderer on Android.
15. **A permission request has no answer to wait for.** The launcher's search asks for the
    contacts with `AccessModel.request()` and must read them once the user answered, but the
    model only says so through its `access` state: the launcher polls it every 50 ms in a
    coroutine. *Would help:* `request()` and `check()` as `suspend` functions that return the
    new `Access`, or a callback, besides the state.
    *Done:* `AccessModel.request { }` and `check { }` hand on how it ended; the launcher
    polls no more.
16. **A list forgets where it was when it leaves the tree.** The albums (G4) are a `list`;
    opening an album replaces it with the album's grid, and back builds the albums' `list`
    again at its top, while Samsung's Gallery returns to the card that was opened. The scroll
    offset lives in the list's `ElementState`, which goes when the element leaves the frame.
    Workaround: none, the list starts at the top. *Would help:* a list state the view can
    own and hand in (`val albumsScroll = ListState()` kept in the view, as Compose's
    `rememberLazyListState`), or element state that survives a few frames out of the tree
    under the same id.
    *Done:* `hidden()` takes an element out of the layout and keeps its state, so the albums
    come back where they were, and a `ListHandle` that the view keeps reads and sets the
    place.
17. **Sharing has no place in kpui yet.** G5 shares a photo by starting a chooser with K10's
    `ActivityResultRequest` from the Android `MediaSource`, which works but is Android code in
    every app that shares, and the desktop shares nothing. K5's sharing half is still open.
    *Would help:* a common `ShareRequest(uris or text, mime)` that Android answers with the
    share sheet and the desktop with the system's share where there is one. What was easy: the
    system's confirmations (`createTrashRequest` and its kin) were one `IntentSenderRequest`
    each, awaited in the model, with no request codes in the activity.
18. **`onBack` cannot pass back on.** The viewer opened by another app must let the system's
    back return to that app, but a `Div.onBack` handler always consumes back, and there is no
    `propagate()` for it as there is for events. Workaround: the viewer registers `onBack` only
    while it has something to close (`if (!external || detailsOpen) onBack { }`), and the bar's
    back button calls an `onLeave` the activity fills with `finish`. *Would help:* `onBack`
    returning whether it took back, or a way to hand it on to the host.
19. **A picture that failed is invisible to the app.** The viewer cannot tell a picture still
    loading from one that cannot be read, so a file it may not open stays black without a word.
    (While finding this, the loader turned out to retry such a picture on every frame; that is
    fixed on `fix/image-load-failure-loop`, which also adds `ImageLoader.hasFailed`.)
    *Done:* merged, `Kpui.images.hasFailed(key)`.
20. **A list does not say that it scrolled.** The fast scroller (G7) should show its thumb
    while the grid is flung, as Samsung's does, but nothing tells the view that the list moved:
    `ListHandle.firstVisibleIndex` can be read in a handler, not watched from `render`. The
    thumb shows only while the finger is on the strip. *Would help:* an `onScroll` on a list
    or scroll container, or the handle as state that `render` may read. *Done:* the handle's
    indices and `isAtEnd` are state; the grid shows where it is at its edge while it scrolls.
21. **The release after a drag is also a click.** The fast scroller's strip turns a tap into
    a tap on the cell beneath it, and the release that ended a scrub came as a click too (down
    and up on the same element), opening a photo. Workaround: a flag set by the drag. A long
    press does not have this (`mouseUpWithoutClick`). *Would help:* no click after a touch
    that became a drag, or `ClickEvent` saying the pointer moved.
    *Done:* a drag that `onDrag { }` took is no click. The fast scroller lost its flag.
22. **An absolute box without a width squeezes its text.** The scroller's month bubble
    (`absolute(); right(..)`, a text inside) laid "June 2026" out as "June": the box took the
    narrowest width its text allows. Workaround: a fixed width. *Would help:* absolute boxes
    sized to their content's natural width, as CSS's shrink-to-fit does.
23. **What made G7 easy:** `onLongPress` holds the press and turns the finger's moves into a
    drag, `Window.holdPress()` lets the scroller's strip keep a vertical drag from the list
    beneath, `onPinch` gives the step's scale, and `ListHandle.scrollToItem` jumps. The tests
    drive all of it with `touchDown`/`touchMove`, the simulated clock and `renderFrame` (a long
    press is looked for before a frame, which the first try missed).
24. **No zoom container and no pager (K9, K11).** The viewer (G2) places its pages and the
    zoomed photo itself: a strip moved with an animated `left`, three pages in it at absolute
    offsets, and the photo's box from its zoom and pan in `Fraction`s of a frame, because the
    frame's own size glides back after a short pull and a box in pixels would not follow it.
    Two values gliding at once (the pull and the growth from the cell) need two nested boxes,
    one `animate` each. Hitboxes stay where layout put them, which is right here only because
    the stage alone takes input. *Would help:* K9's container that scales and moves its
    content, paint and hitboxes together, and K11's pager.
    *Done (K9, K11):* `zoomPan` and `pager`. The viewer still has its own strip.
25. **A double tap is also a tap.** `onDoubleTap` comes after the second tap's `onClick`, and
    the first tap's click has already come, so a viewer that shows or hides its bars on a tap
    flickers them on a double tap. Workaround: the tap waits 300 ms in a coroutine, which the
    second tap cancels. *Would help:* an `onTap` that comes only once no second tap followed,
    as Android's `onSingleTapConfirmed`.
26. **`animate` does not say when it is done.** Closing the viewer glides the photo back into
    its cell and must leave the viewer after it; the app waits the animation's length with
    `delay`. *Would help:* a callback when an animation reaches its target.
27. **A test's finger lands on the last frame drawn.** `HeadlessWindow.advance` asks for a frame
    but does not draw one, so a `touchDown` after `model.open(...)` and `advance` hit the grid
    the last frame showed, and an animation started by input glides only from the next frame.
    Workaround: `renderFrame()` before each gesture and around each wait. *Would help:* the
    touch calls drawing a pending frame first, as the lookups (`click`, `shows`) do.
28. **A picture's failure, again (19).** `ImageLoader.hasFailed` exists now, but it is no
    state: reading it in `render` is a stale read, and the loader does not draw again when a
    picture fails. Workaround: the viewer wraps its request (`CappedPicture`) and hears the
    failure from its own `load`. *Would help:* a failed picture redrawing its element, with
    `img { onFailed { } }` or the failure as state.
29. **What made G2 easy:** a child view (`child(viewerView)`) keeps the gestures' redraws to the
    viewer while the grid under it stays as it was, scrolled where it was. `onPinch` with the
    step's scale and pan, `velocityX`/`velocityY` on the release for the flick, and `animate`
    with `from` for the growth from the cell made the gestures short. The loader keeps the
    smaller picture while a larger one loads, so zooming never shows black.
30. **A sheet cannot be pulled down.** The launcher's settings moved onto `sheet()`, which gave
    the scrim, Back, Escape and a tap beside it for free and removed the hand-made overlay. But
    its handle only looks draggable: a finger that pulls it down does nothing, which every
    phone's bottom sheet answers by following and closing. The rows also need their own
    scrolling column (`minH(0); shrink(1f); overflowYScroll()`) to fit a phone on its side;
    which part of the box should scroll was a guess. *Would help:* a sheet that follows a pull
    on its handle and closes past a threshold, and a sentence in `sheet`'s KDoc on tall content.
    *Done:* a dismissible `sheet` follows the finger, closes past a quarter of its height or
    when flicked, and lets a list inside it scroll. Still open: the sentence in its KDoc on
    content taller than the window.
31. **Escape is not back.** U4's stack pops on the system's back and on the mouse's back
    button, but Escape only closes popovers; the album and the trash each made themselves
    focusable and caught Escape in `onKeyDown`, which works only while focus is inside them.
    Workaround: `navHost` does the same once for every app. *Would help:* an Escape that no
    element took running `Window.back()` on the desktop, as the back button does.
    *Done (#151):* plain Escape that no element used runs `Window.back()`; `navHost` lost its
    `focusable()` and its key handler.
32. **A screen below the top forgets its element state.** With a stack (U4), only the top
    screen is drawn once a slide is over, so the screen below loses where it was scrolled to,
    as in 16. Drawing every screen of the stack would keep it, at the cost of laying them all
    out. *Would help:* the list state of 16, or element state kept for a subtree that is
    hidden rather than gone.
    *Done:* a `hidden()` element keeps the element state of what is inside it, children or
    not; `navHost` leaves an empty hidden box for each screen below the top, keyed per stack
    entry, so the screen finds where it was scrolled to when it is on top again.
33. **No predictive back for a screen.** `KpuiView` registers an `OnBackInvokedCallback`,
    which says only that back happened. Android 14's `OnBackAnimationCallback` reports the
    gesture's progress and edge, so that the top screen can follow the finger and the one
    below can show before the user lets go; kpui passes none of it on, so a screen slides out
    only after the gesture. *Would help:* `onBack` with a progress handler
    (`onBackProgress { progress, fromLeft -> }`, cancelled or done), filled on Android 14 and
    by nothing elsewhere.
    *Done (#151):* `Div.onBackProgress { }` with `BackGestureEvent` (phase, progress, edge);
    `navHost` moves the top screen with it and shows the one below.
34. **What made U4 easy:** the `onBack` painted last wins and back closes popovers before any
    handler, so a stack in the host and a viewer, a selection or a sheet inside a screen take
    back in the right order without any code that knows about the others. `animate` with
    `from` gave the slides, and a model reading another entity's state (`Nav`) redraws its
    views without wiring.
35. **A gesture step renders the whole app.** `onBackProgress` hands its handler no context,
    so the progress cannot go into the host's element state with `cx.invalidate`; it goes into
    `Nav` as `state`, and every step of the finger renders the view that holds the `navHost`,
    with both screens. On the S24 (debug build) that stayed under 9 ms per frame for the
    gallery's albums, but a heavier screen would feel it. *Would help:* a handler that can
    write element state, or an `animate` whose target can be set from a handler without a
    render.
36. **The gesture goes to the frame painted last, in tests too.** `Window.backStarted` picks
    the `onBack` of the last frame drawn, so a test that changes the stack and then starts a
    gesture needs `renderFrame()` between them, as in 27. A gesture after `advance` alone went
    to the screen before, which had no `onBack`, and nothing heard it.
37. **What made predictive back easy:** `animate` keeps its value under the element's id, and
    the stack keys each screen by its depth. So a pop or a cancel that follows a gesture glides
    on from where the finger left the screen without any code for it: the gesture sets the
    value with a duration of 0, and the slide that follows gives the same box a new target. On
    the phone, `uiautomator dump` lists kpui's elements through the accessibility tree (M8),
    which found the test album's button without a screenshot of the maintainer's photos.
38. **Every step of a video's position draws the whole window.** The seek bar (G3) is a view
    of its own, so a step renders only it, but the frame still lays out and paints the
    window and the Canvas renderer replays all of it: on the S24 (release build) each step
    took 8 ms on the UI thread (13 ms in all), past the 8.3 ms of a 120 Hz frame, while the
    video's own frames cost 0.1 ms there. Ten steps a second were ten janky frames. The
    workaround steps only as often as the bar moves by a point (`tickMillis`: 100 ms to 1 s by
    the length). *Would help:* a `RenderNode` per view on Android, so that a view that changed
    records only its own part, or the GPU renderer there; see 14.
39. **Nothing can be painted over a video (K12).** A platform view hides as soon as anything
    painted later overlaps it, so G3 keeps the video between the bars, with its controls
    below it: on its side the phone shows a small video between two bars until a tap hides
    them. A paused video cannot have the play mark over it (the mark would hide the frame and
    show the thumbnail), a menu or the details sheet over it shows the thumbnail instead, and
    the controls cannot fade over the picture as in Samsung's gallery. *Would help:* K12.
    *Done (K12):* `addPlatformView(key, view, inPlace = true)`, which the video uses.
40. **Views inside views inside views repainted wrongly.** The controls inside the viewer
    inside the gallery crashed the app on the phone the first time the seek bar was dragged:
    `ClassCastException: dev.kpui.Path cannot be cast to dev.kpui.Fill` in
    `Scene.findPlatformViews`. `repaintAround` (V1) kept its scratch memory in the window, and
    a nested call overwrote the outer one's ranges. The desktop test reproduced it once it
    dragged the bar with touch events and drew a frame after each move; finding it took a
    temporary check that walks a scene and compares its counters and object types. *Done:*
    fixed in `fix/repaint-around-nested`, with a test in `WindowTest`. *Would help:* that
    check in `HeadlessWindow` after every frame, so that any test catches a broken scene where
    it breaks instead of where it is read.
41. **A touch counts no more than two taps.** `clickCount` is 1 or 2 for touch: a third quick
    tap is a single tap again. A video player skips ten seconds a tap after a double tap, as
    the ones of YouTube and Samsung do; the gallery skips on the double tap only. *Would help:*
    counting on, as a mouse does.
42. **What made G3 easy:** `PlatformViewBox.shown` and `HeadlessWindow.platformViews` let the
    tests check that no bar lies over the video without a phone, and a `VirtualClock` moved
    the made-up player and the ticker together. The controls as a child view kept the
    position's steps out of the viewer's `render`. `uiautomator dump` again showed what kpui
    drew when a screenshot looked wrong.
43. **18 again, one level down.** When another app opens one of the library's photos, the
    viewer lies over its album (G6), so the `navHost` below has a screen to pop and registered
    `onBack`. The gallery's back returned `false` there, but the `onBack` had taken back
    already, and the system's back did nothing in the viewer: only its own back button left.
    The viewer's workaround from 18 did not cover it, because the handler that swallowed back
    belonged to the stack, not to the viewer. Workaround: `navHost(takesBack = ...)`, which the
    gallery sets to false while an external viewer shows. Every host of an `onBack` has to know
    whether some view over it wants the system to have back. *Would help:* the same as 18, an
    `onBack` that returns whether it took back: then the stack's `back = model::back` would
    have said `false` and Android would have finished the activity, with no flag in between.
44. **No weight for a flex child.** The calculator's keys share the width 3 : 4 on its side and
    its display and keys share the height. `flex1()` exists, but a weight other than one
    needs `grow(w); shrink(1f); basis(0.px)`, three calls whose combination is Compose's
    `weight(w)`. The first guess, `flex(w)`, compiled to nothing useful: `flex()` sets the
    display. *Would help:* `flex(weight: Float)`, or `weight(w)`, next to `flex1()`.
    *Done:* `flexWeight(w)`; `weight` alone is a text's.
45. **No decimal numbers in common code.** W2 wants `0.1 + 0.2` to be `0.3`. Kotlin's common
    library has no decimal type; since the example apps run only on JVMs (the desktop and
    Android), their common code compiles against `java.math.BigDecimal`, which a Kotlin/Native
    or browser build of the apps would lose. Not kpui's to solve, but an app on all of kpui's
    targets would need a library for it.
    *Done:* `Decimal` in `examples/platform` (roadmap M11, part 5): Java's `BigDecimal` on the
    JVM and on Android, and one written in Kotlin that gives the same digits and scales on Linux
    and in a browser. The calculator counts with it on all of them.
46. **8 again.** `id("expression")` inside the display's `text { }` hit the same message as
    in T1; the tests find the display's text by what it shows instead.
    *Done:* as point 8.
47. **What made W2 easy:** `windowSize()` read in `render` is all the landscape layout needs,
    and a turned phone renders again by itself. `onTextInput` and `onKeyDown` on the root give
    the desktop digits in a few lines.
48. **No typed characters without the soft keyboard.** The calculator wanted a keyboard's
    `*` and `+`. `onTextInput` gives typed characters, but it makes the element a text field,
    and on the S24 Samsung's keyboard came up over the calculator's own keys, which took the
    taps. `onKeyDown` names only digits, letters and named keys: no signs, no number pad
    (`KEYCODE_NUMPAD_*`, AWT's `VK_ADD` …), and `*` is Shift+8 on one layout and Shift++ on
    another. Workaround: digits, Enter, Backspace and Escape only. *Would help:* the typed
    character on `KeyEvent` (`event.text`), and the number pad's keys named. *Done:*
    `KeyEvent.text` is what the key types with its modifiers, from every host; before, Shift+8
    even typed an 8. The calculator takes digits, signs and brackets by it.
49. **No character under the finger in a `Text`.** Tapping into the calculator's expression
    should put a caret there, as in the phone's own calculator. `TextLayout.offsetAt` exists,
    but app code cannot reach the layout of a `text { }`, and a `textInput` would bring up the
    soft keyboard (48). Workaround: the expression is one element per character, and a tap's
    position in its `event.bounds` says before or after; the caret is a bar between them.
    Fine for thirty characters, not for a paragraph. *Would help:* the offset under the
    pointer on a `Text`'s events (`onClick { e -> e.textOffset }`), or a `textInput` that
    shows a caret and takes taps without asking for the soft keyboard.
50. **No store for a few settings (K7).** The notes keep which notes are pinned; the gallery's
    columns, the phone's default SIM and the calculator's history wait for the same thing
    (U2). kpui has nothing to keep a value between runs, so each app would write its own
    text format, as the launcher does (`LauncherStore`). Workaround: a small `SettingsStore`
    (get and set a string by key) in the examples, `SharedPreferences` on Android and a map
    on the desktop. *Would help:* K7's plain half in kpui, with the same three calls on every
    platform.
    U2 (2026-12-11) uses it in four apps and adds `FileSettings` (a properties file) for the
    desktop programs, which kept nothing before; the gap in kpui stays.
    *Done (K7):* `Kpui.settings("notes")` in kpui, the same calls on Android (the same
    preferences files, so nothing saved was lost), the desktop (`DesktopStorage.install`) and in
    tests (`SettingsStore.inMemory`); the examples' own store is gone.
51. **No caret for the app's code in a text field.** A notes editor turns the line under the
    caret into a checklist item, and Enter after an item starts the next one. A `TextInput`
    reports only its new text: where the caret is cannot be read, nor set, nor can an edit be
    changed on its way in (inserting `- [ ] ` after Enter leaves the caret in front of it).
    Workaround: each checklist item is a field of its own; a line break in its new text means
    Enter, splits it, and the new item takes the focus by `autoFocus()` when it first shows.
    The "Checklist" button adds an item after the field that last had the focus
    (`onFocusChange`), not at the caret. *Would help:* the selection on the value
    (`TextFieldValue` in Compose's terms), or a handle with `selection` and
    `replace(range, text)`.
    *Partly done* (2026-12-17): `TextInput.onEnter { }` hands Enter in a text area to the app
    as an `EnterEvent` with the text and the selection, and `EnterEvent.replace` edits it with
    the caret after the edit; the notes' text blocks continue a Markdown list with it. Reading
    and setting the selection outside Enter is still missing, so "Insert" and "Checklist" still
    add after the field's text.
52. **A model that starts work in `init` runs it on the wrong clock.** `NotesModel` read its
    files with `launch` in `init`; the tests build the model before the `HeadlessWindow`,
    whose `VirtualClock` becomes `Kpui.uiDispatcher` only then, and the entity's scope had
    already taken the dispatcher before it. The load never ran, nothing said why, and the list
    stayed empty. Workaround: `start()`, called by the host once the window is up, as
    `ContactsModel` does. *Would help:* an entity's scope that takes the dispatcher when a
    coroutine is launched, or a warning when a launch goes to a dispatcher that no window
    drives. *Done:* an entity launches on the dispatcher of the moment, and a test inside
    `kpuiTest { }` has its clock before the model is made, `init` included.
53. **Styling a screen of `navHost` can undo its layer.** `relative()` on the notes list (for
    its floating button) replaced the layer's `absolute()`: the screen shrank to its header,
    the list got no height, and the button sat at the top. Nothing failed but the picture.
    Workaround: none needed, the layer is a positioned box already, which `navHost`'s KDoc
    does not say. *Would help:* the screen drawn in a box inside the layer, or the KDoc
    saying which styles the layer owns.
    *Done (navigation library):* the screen draws into a column inside the box that slides,
    and `navHost`'s KDoc says so.
54. **What made W3 easy:** `autoFocus()` focusing only on first appearance is exactly what a
    new checklist item needs; `keepFocus()` on the tick box keeps the soft keyboard up while
    ticking; `onBack` and U4's stack gave the editor and the trash their back for free; and
    the apps' common code being JVM-only let the note files be `java.io` in common code, one
    store for the desktop and Android.
55. **A saved `state` needs a property around it.** U2 keeps the calculator's degrees and the
    phone's page. Both were `var x by state(...)` that the view assigns; to save each change,
    the value moved into a private `state` and the public property got a getter and a setter
    that also write the settings. `state` has no way to say "and do this when it changes",
    and `observe` works on entities, not on one property. Workaround: the getter and setter
    pair, twice. *Would help:* `state(initial, onChange = { ... })`, or with K7 a
    `saved(key, store, initial)` delegate that reads the store once and writes it on change.
    *Done (K7):* `var degrees by saved(DEGREES, false, settings)`; the phone's page passes
    `encode` and `decode` for its enum.
56. **8 a third time.** `id("places-status")` inside the places' `text { }` (G8) failed to
    compile with the same message; the test finds the line by what it says.
    *Done:* as point 8.
57. **`shows` misses a sentence that wraps.** `Window.shows(text)` looks for `text` in one
    visible line, so a status of two lines ("The app may not read where the photos were
    taken. Allow it …") is not found whole, and the test checks its first words. Nothing
    said why it was false. *Would help:* `shows` matching across the lines of one `Text`, or
    its KDoc saying "line" more loudly than it does. *Done:* `shows` and `clickText` match the
    whole text across its lines, as far as they show.
58. **A pushed screen is not shown until it has slid in.** Right after `nav.push`, the
    search screen is still outside the window, and `shows`/`click` find none of it; each
    test advances its clock by 600 ms first. Each gallery test file has its own private
    `settle()` for this. *Would help:* a shared `HeadlessWindow.settle()` that advances until
    no animation runs. *Done:* `window.settle()`, in thirteen test classes. A spinner or a
    playing song's bars never settle, which it says; the status bar's tests keep `advance` for
    that.
59. **What made G8 easy:** a place is an `Album` with a key of its own, so the album screen,
    the viewer stepping through it, selection and back came for free; the photo grid's rows
    took a list instead of the media to show the search's results by day; the apps' common
    code being JVM-only let the cache of positions be a `java.io.File` in common code, as the
    notes are.
60. **A notification group without a summary opens the wrong activity.** S2 posted its
    conversations with `group = "messages"`; K6 posts no group summary, so Android 17 made one
    of its own, and a tap on the bundle opened the package's first launcher activity (the
    home screen of the examples APK) and cancelled every notification in it. Android 17
    bundles even two notifications of one app this way. Workaround: no `group`; the
    conversations bundle as the system's own group, whose children open the right activity.
    *Would help:* K6 posting the summary for a `group` (with the `open` of its host), or
    `Notification.group`'s KDoc saying what happens without one.
61. **57 again.** The conversation's "To reply, make kpui your messages app." wraps beside its
    button, and `shows` with the whole sentence was false; the test checks its first words.
    *Done* with 57.
62. **The role's answer had no way back.** `RoleModel.request()` launched and returned; S2
    wants to ask for notifications once the role is granted, and the first version polled
    `role.asking`. Fixed in the example: `request(then)` passes the answer on. *Would help:*
    the same in K10's own docs, which show `window.ask` from a coroutine but not from a model
    that has no window.
    *Done:* in the example, for both models.
63. **One APK, one name in the system's dialogs.** The role dialog asks "Set kpui Gallery as
    your default SMS app?": Android names the package, not the activity that asked, and every
    example app is in one APK. Not kpui's to fix; a separate APK for the everyday apps would
    be, once one of them is someone's default.
    *Update:* the package is called "kpui" now and has kpui's own icon, so a question from the
    step counter no longer looks like one from the component gallery. The app's own name and
    icon there still take a package of its own, as the released apps have.
64. **What made S2 easy:** K6's conversation style and its responses by channel, which arrive
    in a process a receiver started, with no activity; `RecordedNotifications`, which made the
    whole store-then-notify path a plain test; and U4's `nav.reset`, which put a conversation
    opened from a link or a notification over the list in one call.
65. **A list at its top does not stay there.** On the S24 a message moved its conversation to
    the top of the list while the list showed its first row; the list kept that row (now the
    second) at its top edge, so the conversation that came in was above it, out of view.
    `list` keeps the item at its top edge by key (V2), which is right in the middle of a list,
    but a list at its very top should show what arrives above, as Google's and Samsung's
    apps do. Workaround: none in the example. *Would help:* the list staying at its top when
    it was there, the counterpart of `stickToBottom`.
    *Done:* a `list` at its very top stays there when rows arrive above.
66. **8 a fourth time.** `id("sms-length")` inside the counter's `text { }` (S3) did not
    compile. Workaround: the test finds the counter by what it says.
    *Done:* as point 8.
67. **No long press in a `HeadlessWindow` test.** `mouseDown(touch = true)` and waiting made
    no long press; it took `window.touchDown`, `advance` past the time, then a frame (the
    window looks for a long press before a frame, as a comment in `GalleryTest` says), then
    `touchUp`. The time is `TouchSettings().longPressMillis`, an instance's default. And
    `window.window.find` reads the last frame, while `HeadlessWindow`'s own lookups draw one
    first, so a helper that finds a bubble by its text drew a frame itself. *Would help:*
    `HeadlessWindow.longPress(key)` and `longPressText(text)`, beside `click` and `clickText`.
    *Done,* both.
68. **What made S3 easy:** `textArea(minLines = 1)` with a `maxH` is the whole growing
    composer; `keepFocus()` on the send button kept the keyboard and the word being typed;
    `sheet` gave the long-press actions with dragging and the scrim; `onLongPress` beside
    `onContextMenu` made the same sheet work with a finger and a mouse.
69. **A text area taller than its line keeps the line at the top.** `minH(44.px)` on the
    composer, to match the send button, left "Text message" at the top of the field on the
    S24. `textArea` takes its padding from `controlHeight` and has no way to put one line in
    the middle of a taller box. Workaround: `py(12.px)` instead, so that one line and the
    padding make the 44. *Would help:* a text area that centres a single line, or a word in
    its KDoc that the padding sets its height.
70. **No picture and no conversation in a notification.** S5 wants the contact's photo in its
    notification and one conversation muted alone; K6's conversation style had a sender's
    name only, and Android's settings had only the app's one channel "Messages". *Done:*
    `NotificationStyle.Conversation(key, icon)` and `NotificationMessage.senderIcon`, which
    `AndroidNotifications` turns into a conversation shortcut and the people's icons.
71. **What made S5 easy:** a reply was already K6's (`NotificationAction(reply = ...)`, the
    text in `NotificationResponse.reply`), and responses by channel reach a process a button
    started; the store's `send` from S3 did the rest, and `RecordedNotifications` made the
    whole reply a plain test, `alertOnce` included.
72. **Silent is not the app's to allow.** On the emulator, a conversation of the default SMS
    app could not be made silent: Android fixes the importance of a role holder's channels,
    so Silent is greyed out in the settings and choosing it in the shade does nothing. Not
    kpui's to fix; ARCHITECTURE.md ("Notifications") says so now.
73. **A message's badge lands on the phone's icon.** On the S24 the launcher counted the
    messages app's notification on kpui Phone in the dock: badges go by package, and every
    example app is one. A conversation's notification now names its shortcut, whose activity
    is the messages app, so the launcher could count it there. *Would help:* the badge
    listener attributing a notification by its shortcut's activity when it has one.
74. **`objectFit` is `fit`.** The attachment thumbnails were written with CSS's
    `objectFit(ObjectFit.Cover)`, which does not exist: `Img` has `fit(...)`, found in the
    gallery's code. *Would help:* the CSS name as an alias in `Styled.kt`, as other styling
    functions follow Tailwind's and CSS's names.
75. **An element with an id but no handler cannot be found.** A test looked for the attachment
    chip by `id("attachment-0")` and for an expired MMS by `id("fetch-…")`; neither takes input,
    so neither has a hitbox, and `find`/`click` say "No visible element" while listing other
    ids. And `find { it.id == "x" }` does not compile (`id` is the chain, `key` the last part).
    Workaround: look for the chip's remove button, and for "takes no taps" as `find { }`
    being empty. *Would help:* the message saying that the element exists but takes no input,
    or `find` seeing ids of elements without handlers.
    *Done, by the message:* as point 12; `find { it.key == "x" }` compares the last key.
76. **The picker's pictures could not be read (K10).** `ActivityResultRequest` with the photo
    picker returned the URIs, but reading the second picture failed with a `SecurityException`:
    the picker grants them to the activity that receives the result, kpui's invisible
    `KpuiRequestActivity`, and Android takes the grant back when it finishes. *Done* on
    `fix/request-result-uri-grants`: it hands the grants to the app's package first.
77. **What made S4 easy:** `window.ask(ActivityResultRequest(...))` put the photo picker behind
    one suspend call; the store interface kept the MMS model and view testable without a
    network; `MessagesModel.picture`'s cache showed the picked pictures and the sent ones
    with no new code; and the PDUs, as plain byte arrays in common code, tested on the JVM.
78. **A slider takes its colours from the theme only.** A voice message's bar in a sent bubble
    sits on the accent colour, where `slider`'s accent fill disappears; its track and fill can
    be changed through the theme's `slider.track` and `slider.fill` rules, for every slider at
    once, but not for one. Workaround: a bar of two `div`s with `onMouseDown` and a dragging
    `onMouseMove`, as `slider` does inside. *Would help:* colour parameters on `slider`, or its
    `style` block reaching the track and the fill. *Done:* `slider(track = ..., fill = ...)`, and
    the voice message's bar is a slider, so that keys and screen readers move it too.
79. **No figures of one width.** The stopwatch's hundredths and the timer's digits jumped
    sideways as they counted: kpui's text has no tabular figures (`font-variant-numeric`,
    OpenType `tnum`). Workaround: each character in its own box of a fixed width
    (`digits()` in `ClockView.kt`). *Would help:* a `tabularNumbers()` style that passes
    `tnum` to the shaper.
    *Done:* `tabularNums()`, for every font. The clock's `digits()` is one text now.
80. **A dial is mouse events by hand.** The alarm editor's dial follows the finger: down,
    move and up on a box, the angle from `event.position` and the box's bounds, and a canvas
    for the hand. It works, but every app that drags something round writes the same three
    handlers. *Would help:* a drag handler that gives the position relative to the element,
    from the press to the release (as I4's gestures do for touch).
    *Done:* the dial is kpui's own `timePicker` by now, and `onDrag { }` gives
    `localPosition` from the press to the release for the next one.
81. **8 a fifth time.** The clock's tests find rows by `click("alarm-3")`, but a text alone
    cannot carry the id. Workaround: the ids sit on the boxes around the texts.
    *Done:* as point 8.
82. **What made W1 easy:** K6 had everything the ringing needed but a running clock: a
    full-screen notification, actions whose responses reach a process that a button
    started, and `host.build(notification)` for the ringer's `startForeground`. The
    `Chronometer` style was a dozen lines. `VirtualClock` and a `ClockTime` the tests set
    made days of 23 and 25 hours plain tests.
83. **The ringing notification belonged to the service.** Posted by the model and then
    given to `startForeground` with the same id, Android kept it after the service ended,
    and the model's cancel did not reach it. Workaround: on Android the model's host leaves
    that one notification to the ringer (`RingerOwnsRinging`). *Would help:* a word in K6's
    docs on notifications that a service shows.
84. **One look per text.** The notes' reading view shows `**bold**`, `` `code` `` and links
    inside a line of text. A `Text` has one font, weight and colour for all of it, and there
    are no spans. Workaround: a line with marks becomes a wrapping row (`row(); wrap()`) of its
    words, each a `Text` of its own, links and code in a `div` around them
    (`NoteReader.kt`, `inline`). It breaks only between words, the underline of a link has
    gaps at the spaces, and a long word cannot break. *Would help:* styled runs in one text
    (`text { span("bold") { bold() } }`), shaped and wrapped as one paragraph, with a click
    handler per run for links.
    *Done:* `span("bold") { bold() }` inside a `text { }`, wrapped as one paragraph.
85. **`shows` finds a wrapped text by its lines.** `HeadlessWindow.shows("Composting at home")`
    was false for a slide title that wraps over two lines, because `shows` compares each laid
    out line; the test checks `"Composting at"`. *Would help:* a `shows` that also matches a
    whole text, or saying so in its KDoc. *Done* with 57.
86. **What made the reader easy:** `overflowXScroll()` on a row was all a wide table needed,
    `onKey(Keys.Right)` with `autoFocus()` gave the presentation its keys, and `navHost`
    handled back out of the slides like any other screen.
87. **An absolute child of `surface` sits under the system's bars.** The files app put its
    undo bar and its paste bar with `absolute(); bottom(16.px)` into the `surface`. On the S24
    they lay under the navigation bar: `surface` keeps clear of the bars with its padding (the
    safe area), and an absolute child is placed from the padding's outer edge, as in CSS.
    Workaround: a `relative()` box inside the surface around the screens and the bars
    (`FilesView`). *Would help:* a sentence in `surface`'s KDoc, or a `safeArea()` box that
    floating bars go into.
    *Done:* `surface`'s KDoc says so, and where to put what floats. Since K20 `floating { }`
    places what floats clear of the bars and the keyboard, and the files' bars float so.
88. **A test cannot wait for work off the UI thread.** The files' model reads the disk with
    `withContext(Dispatchers.IO)`; with a `VirtualClock`, `advance` does not wait for it, and
    a test would have to sleep. Workaround: `DiskFiles` takes its dispatcher, and the tests
    pass `Dispatchers.Unconfined`. *Would help:* a `HeadlessWindow.settle()` that waits until
    no coroutine of the window is suspended in another dispatcher, or advice in the testing
    guide to inject the dispatcher. *Done:* `settle()` waits for it, and
    `VirtualClock.awaitBackground()` in a test without a window. The files' tests read the disk
    on `Dispatchers.IO` as the app does.
89. **What made W4 easy:** `navHost` and `Nav.reset` gave the path bar's jumps up and the
    folders below on the stack in a few lines; `onLongPress` beside `onClick` was the whole
    selection; a `DiskFiles` on a temporary folder let the tests copy, move and delete real files.

90. **No JSON for the apps.** The weather reads Open-Meteo's answers, which are JSON. The
    editor has a reader (`dev.kpui.editor.model.lsp.Json`), but in a module the apps cannot
    use, so the weather has a second one of a hundred lines (`weather/Json.kt`). *Would
    help:* one small reader the examples share, or a word in the docs on what to use.
91. **`AccessModel.request` gives no answer.** The weather wants to find the phone's place
    right after the user allows the location, but `request()` launches its question and
    returns nothing, and the app sees the result only in a later render. Workaround: the
    weather's model asks with `PermissionRequest` itself and copies `AccessModel`'s care for
    a refusal for good. *Would help:* a `suspend fun request(): Access`, or an `onGranted`.
    *Done:* `request { access -> }`, as `RoleModel` has it. The weather's model still asks
    by itself, since it keeps the plain `PermissionState`.
92. **An icon has one colour.** A sun behind a cloud with rain under it is three colours;
    `Icon` draws one path in one. Workaround: the parts are paths on the same 24-unit grid,
    drawn as icons over each other with `absolute()` (`weatherIcon`). *Would help:* an icon
    of several paths, each with its colour.
93. **What made W5 easy:** `launch` with a `delay` was the search's wait for the typing to
    stop, and the `VirtualClock` made it a plain test; `SettingsStore` kept the forecasts as
    text; `grid(); gridCols(2)` was the details; three `grow` boxes in a row were each day's
    bar on the scale of ten days.

94. **`setKpuiContent` makes the root before it returns the view.** The camera's model needs
    the `KpuiView` as it is made (the preview is added to it), and the root lambda makes the
    model; `view` was not set yet, and the activity crashed on start. Workaround: make the
    `KpuiView`, `setContent` and `setContentView` by hand, as `setKpuiContent` does. *Would
    help:* the view handed to the lambda (`setKpuiContent { view -> ... }`), or a word in its
    KDoc that the lambda runs before it returns.
95. **Work launched before the window exists did not run in a shot.** The camera's picture of
    the self-timer pressed the shutter before `HeadlessWindow` was made: the count, a `launch`
    with a `delay`, never showed. Pressed inside the shot's block it did. *Would help:* a word
    in the testing guide on which clock an entity's `launch` runs on before a window shows it.
    *Done:* the guide says it ("Time"), and `kpuiTest { }` puts the clock first.
96. **What made W6 easy:** K12's `inPlace` was one argument for a preview with controls over
    it; `onPinch`'s `scale` per step was the zoom; a `CameraHardware` interface with a
    `SampleCamera` let the tests and the pictures run without a camera.

97. **What made the notes' tables easy:** `Markdown.tableAt`, extracted from the reader's
    parse, is the one judge of what a table is, so the editor's grid, the blocks the draft
    cuts and the reading view all agree, and a table the reader would not draw stays a field
    of text. The cells are controlled fields with ids of their own
    (`cell-<block>-<row>-<column>`), so typing in a cell keeps the caret and the keyboard
    while the block's whole text is rewritten around it.

98. **"Insert" into a table broke the table.** The snippet went into the focused field's
    text, and the block stopped being exactly a table: the grid was gone, the raw pipes back.
    Now a block that is one unit (a checklist item, a table) takes a snippet as a block after
    it, and a table snippet is spliced in as `NoteText.blocks` would read the note on its
    next open, so the grid is there at once. A table is written with an empty line after it
    where the next block starts with a pipe, so a table inserted after a table stays two.
    *Done:* in the app, as described.

99. **A scroll in a screenshot aims at the hitboxes of the last painted frame.** The shots
    render once, then run their interactions: a `window.window.scroll` after `model.open` and
    `advance` still saw the list screen, and the note's page did not move. `renderFrame()`
    before the scroll draws the open note first. *Would help:* a word in the testing guide
    that input helpers work on what is drawn, not on what the model has become.

100. **A second `row()` on one element overwrites it silently.** The recording bar meant the
    dot and the running time to ride in a child row, but wrote `row(); itemsCenter();
    gap(6.px); flex1()` on the bar's own `div { }`: the second `row()` re-set the display, and
    `flex1()` made the bar itself a grow-1 child of the screen column. It stretched to half
    the screen, pushed its buttons to the edge, and no test failed — the clicks still worked;
    only the screenshot showed it. *Would help:* the Inspector naming the element whose
    display or flex was set twice, since the mistake is invisible in the code's indentation.
101. **An `id` without a hitbox cannot be found.** `boundsOf("recording")` failed with "no
    visible element with id": the recording bar's row had an `id` but no role and no click,
    and lookup registers only the ids of elements that paint a hitbox. Workaround: probe the
    buttons beside it (`stop-recording`) and infer the row. *Would help:* ids registering for
    lookup and the Inspector on every element, or a word in the testing guide on which ids
    `boundsOf` finds.
    *Done, by the message:* as point 12.
102. **`PermissionAnswer` is a class, not a map.** Answering a `PermissionRequest` in a test's
    `answerRequests` with a raw `Map` compiles (the lambda is generic) and fails only when
    the suspended coroutine resumes, which ends the test without a message. Workaround:
    `PermissionAnswer(states)`; the type is easy to guess wrong from `PermissionRequest`'s
    constructor. *Would help:* `answerRequests`'s signature naming the answer type, or a
    sentence in the testing guide.
    *Done:* the KDoc of `answerRequests` shows an answer to a `PermissionRequest`. Its type
    is still `Any?`.
103. **What made S4's recording easy:** `MessageRecorder` behind an interface with
    `NoRecorder` for the desktop let the tests fake the microphone in five lines and the
    screenshots record without one; the attachment rode the composer's existing path, so the
    chip, the MMS threshold and the send came free; `store.report` and a `VirtualClock`
    advance made the delivery-report test three lines; and `clipTime` from the voice bubble
    served the recording bar and the video's badge as it was.
104. **`shows` matches one line of a wrapped text.** The composer's notice ("“holiday.mp4” is
    too large for a picture message, which takes at most 300 KB.") wraps on a phone's width,
    and `window.shows(theWholeSentence)` was false while the model held it: lookup reports
    each line as a text of its own. Workaround: look for the first line, and check the whole
    sentence on the model. *Would help:* `shows` matching across the lines of one `Text`, or
    its KDoc saying that it does not. *Done* with 57.
105. **A press the system took away never told the element.** The launcher follows a pull of
    the drawer with `onMouseDown`, `onMouseMove` and `onMouseUp`. When Android cancelled the
    touch (a widget under the finger kept it), no `onMouseUp` came, the pull stayed half done
    and the home screen half faded, a pale veil until the drawer was opened. *Done:*
    `onPressCancel { }` says that a press ended without a release.
106. **A canvas had nothing soft.** The weather's scene (glows round the sun and the lamps,
    clouds, mist) was built of quads with falling alpha first, and they showed as rings. The
    scene already blurs box shadows, the canvas just did not reach them. *Done:*
    `PaintScope.soft(bounds, color, blur)` draws a blurred, fully rounded shape. *Would still
    help:* radial gradients, and blur for a path, for soft shapes that are not round.
107. **No way to draw a view without a screen.** The weather's home-screen widgets need a
    picture (`RemoteViews` take bitmaps, not views), and kpui could only draw into a
    `KpuiView` on screen. The way out was reading `KpuiView` for what a window needs: a
    `WindowHost` with text, `Window.draw`, `AndroidSceneRenderer`. *Done:* `renderBitmap` in
    kpui-core's androidMain. *Would still help:* the same on the desktop (an image for a tray
    or a notification), and a way to wait for images that load, which one frame does not.
    The first picture on the phone filled a third of the widget: `Window.draw(w, h, scale)`
    takes the scale for text and pixel snapping, but the scene stays in logical pixels and
    the canvas must be scaled as well, which only `KpuiView.onDraw` showed. *Would help:* the
    KDoc of `Window.draw` and of `SceneRenderer` saying which side scales.
108. **`p(...)` on a `surface` undoes its room for the system's bars.** The widget settings
    page wrote `surface(themes) { p(20.px) }`, and on the phone its title lay under the
    status bar and its button under the navigation bar: `surface` keeps the bars free with
    its own padding, and the page's replaced it. Screenshots have no bars, so only the phone
    showed it. Workaround: the page's padding on a `div` inside. *Would help:* `surface`
    adding the safe area to a padding set in its block, or at least its KDoc saying so.
    *Done, by the KDoc:* `surface` says that its padding is the safe area and that the
    page's own belongs on an inner element.
109. **A `Canvas` has no element id of its own (K16).** `scene3d` keeps its arrays from frame
    to frame, and `Canvas` is an `Element`, not a `Div`, so it has no `ElementState`. The
    arrays now live in the parent's state, keyed by the canvas's place among its siblings.
    That works, but it breaks if the siblings change order. *Would help:* a canvas with an id
    and state of its own, like `Div`.
110. **Light per vertex needs small faces (K16).** A floor made of two big triangles takes
    its fog and its lamp light only at its four corners, so it looked flat and wrong. The
    workaround was `Mesh.plane(..., segments = 10)`, which `Lighting`'s KDoc now explains.
    *Would help:* lighting per pixel, or fog per pixel, on the GPU path.
111. **Things on a wall need a layer (K16).** Door and window boxes sat right on the wall and
    were sorted by their middle points, so the wall's large triangles came out in front of
    them. The workaround was to make them flat planes in `layer = 1`. *Would help:* a GPU
    depth buffer (a later part of K16), or a sort by the nearest point and not the middle.
    *Done:* the GPU renderers have the depth buffer; for the others `mendOverlaps = true` in the
    `scene3d` block finds most of what the sort gets wrong. A layer stays exact, and free.
112. **The keyboard was part of the bars.** Renaming a launcher folder squeezed the whole home
    screen above the keyboard, icons over each other, and the folder's panel slid under it:
    `SystemAppearance.safeArea` holds the keyboard with the bars, and `surface` pads by all of
    it, so a screen cannot tell "the bar" from "the keyboard". *Done:*
    `SystemAppearance.keyboardHeight`, the keyboard's part of the bottom; the home screen keeps
    its height under it and the panel moves above it. *Would help still:* `surface` (or a
    flag of it) that leaves the keyboard's room to the screen, for screens that must not move.
113. **`id(...)` inside a `Text` or a field's style block goes to the element around it (W11).**
    `text("...") { id("line-count") }` and `textField(..., style = { id("filter") })` do not
    compile inside a `div { }`, since `Text` and `TextInput` have no `id`; where the block
    around is not a DSL receiver (the feedback form's `dialog`), the call compiles and quietly
    names the outer element. Workaround: a `div { id(...) }` around the text or the field.
    *Would help:* `id` on every element, or at least on `Text` and `TextInput`.
    *Done:* `id(...)` in a text's block is now a compile error that says to find the text by
    what it says or to give the id to a `div` around it, never the outer element's id. A field's
    `style = { id(...) }` already names the field (`TextInput` is a `Div`).
114. **Lookups find only what has a handler (W11).** `boundsOf("line-details")` said there was
    no such element though it was on screen: `find` walks the hitboxes, and a `div` without a
    handler has none. Workaround: `shows(...)` by its text. *Would help:* `find` also over
    elements with an explicit id, or the error saying that the id exists but has no hitbox.
    *Done:* the error now says so. Bounds come only from hitboxes: a cached view is painted
    from its picture, so its plain elements' own bounds can be old.
115. **A `uniformList` kept at its end shows its rows a frame late (W11).** The log viewer
    starts following its newest line: the first frame chooses the rows for scroll offset 0,
    `stickToBottom` moves to the end while painting, and the rows down there come in the next
    frame. On screen it is one blank frame; in a test it takes a second `renderFrame`.
    *Would help:* `UniformList.prepare` choosing the rows for the end when it sticks to the
    bottom and was there, as `VirtualList` already does.
    *Done:* `UniformList.prepare` now chooses the last rows when it sticks to the bottom and
    was there, so new lines show in the frame that adds them.
116. **No way to ask where a file goes, and no file to read a piece at a time (S7).** The
    messages' backup writes every SMS and MMS, pictures included, into one file the user
    places. K5 picks files and shares them, but cannot ask for a place to save one
    (Android's `ACTION_CREATE_DOCUMENT`, the desktop's save dialog), and `PickedFile.read()`
    hands over the whole file, which a backup of years of pictures does not fit into.
    Workaround: the app's own `BackupPlatform` with a sink and a source of characters, filled
    on Android through `ActivityResultRequest` with the document intents and the streams of
    `ContentResolver`; the desktop has none. *Would help:* `window.saveFile(name, type)` that
    answers something to write to, and a `PickedFile` that can be read in pieces, both in
    common code so that the desktop gets them too.
    *Again (account):* the download of everything a kpui server keeps, photos included, is the third
    app with an `ACTION_CREATE_DOCUMENT` of its own (`SavePlace`). It also had to see to it that a
    download that breaks off leaves no half of a file, which `saveFile` could do for all.
117. **A field without its own look takes four overrides (S3).** The messages' composer puts
    its text area inside a filled, round field that also holds buttons, as chat apps do. The
    text area's frame, background, hover border and focus ring each had to be turned off by
    hand (`bg(Color.Transparent)`, `border(0.px, ...)`, a transparent border in `hover` and a
    transparent shadow in `focus`, since nothing removes the ring). *Would help:* a plain
    variant of `textField`/`textArea` (or a `bare()` call) for fields that sit inside a frame
    of the app's own, with the focus shown on that frame instead (a `focusWithin { }` rule).
    *Done:* both; the messages' composer is `bare()`.
118. **A swipe on an element that also takes taps needed bookkeeping (W6).** The camera's
    preview focuses on a tap and changes the mode on a swipe; `onMouseUp` comes before
    `onClick`, and a drag that ends on the element is still its click, so the view keeps where
    the finger went down and a flag that the next click skips. An element inside it (the
    exposure slider) consumes its press, but a drag that leaves it ends on the preview, which
    then sees a release and a click without a press. *Would help:* an `onSwipe` (or
    `onDrag` with start, move and end) that claims the press so that no click follows, as
    `onLongPress` does.
    *Done:* `onDrag { }` claims the press, and an element inside that takes it
    (`onMouseDown`, or an `onDrag` of its own) keeps it. The camera's preview and its
    exposure slider use it.
119. **Tests have no drag (W6).** `HeadlessWindow` clicks, but a swipe or a slider's drag went
    through `window.window.touchDown`/`touchMove`/`touchUp` with times made up by hand.
    *Would help:* `drag(from, to)` and `swipe(...)` on `HeadlessWindow`, by key like `click`.
    *Done:* `HeadlessWindow.drag(fromX, fromY, toX, toY, millis, steps, holdMillis)`,
    `drag(key, dx, dy)` and `swipe(key, dx, dy)` move the clock with the finger; the camera's
    test uses them. Writing it showed that a fling stopped when two frames had the same time.
120. **What made W6's videos easy:** `canvas { line(...) }` drew the level in a few lines,
    and a `View` of its own for it kept the many turns a second from rendering the camera's
    whole screen again.
121. **An icon inside a component cannot be reached to change its line (step 5).** Moving the
    four bottom bars to `navigationBar` showed three line widths for the same kind of icon
    (1.8, 2 and 2.2). Colour and size of a component's icon follow the text colour and the
    component's box, so a rule or the caller's block sets them; the stroke is a call on the
    `Icon` itself, which neither reaches. The bars now share 1.8. *Would help:* a stroke width
    that is inherited like the text colour (`iconStroke(2.2f)` on any element), so that a
    theme rule gives all icons of an app their line.
122. **Two screens on one settings store do not hear each other (W9).** The settings app
    writes the calculator's "degrees" into the calculator's store, the same `SettingsStore`
    object the open calculator holds, yet the calculator keeps its old value until its model
    is built again: `saved` reads the store once, and a store has no listeners. The keys are
    a second copy too, strings private to each app's model, so the settings app repeats them
    and its test starts every app's model on the store to notice a renamed key. Workaround:
    none for the open app; the settings read the stores again on every `resume`. *Would
    help:* `saved` properties that follow their store (`SettingsStore.observe(key)`), and a
    declared setting (`Setting("grid", false)`) that two screens can share instead of a key
    and a default each.
    *Done (W9):* `SettingsStore.observe(key)`, and `saved` properties follow their key until
    their entity is released. The calculator, the camera's grid and sound, the files' hidden
    files and the notes' reading are `saved` now and take a switch over while open; the
    settings app observes the switches too. The declared setting is still open (156).
123. **A special access is neither a permission nor a role (S8).** Reading notifications is
    a switch in a page of the system's settings, as are the launcher's badges, the files'
    access to all files and exact alarms. K10 asks for permissions and roles; for these each
    app brings an interface of its own (`ChatAccess` here, `hasNotificationAccess` in the
    launcher) with "is it on" and "open the page", looks again when it comes back to the
    front, and the Android half repeats the `Settings.ACTION_...` intents and their fallbacks.
    *Would help:* a `SpecialAccessRequest(kind, ask)` beside `PermissionRequest`, answered
    with on or off, that opens the right page for `ask = true` and returns when the user
    comes back.
124. **Nowhere to keep a log that grows (S8).** The captured chats are a few lines more with
    every message and must never be lost, as no other copy exists. `Kpui.settings` writes
    its whole file for every change (fine for a dozen values, not for years of messages),
    and common code has no files. Workaround: `ChatFile` (read all lines, append, replace),
    a `File` in the app's private storage on Android and memory on the desktop, so the
    desktop program forgets its chats. *Would help:* an append-only file among the app's
    own data in common code (`Kpui.data("chats.log")` with `lines()`, `append` and an
    atomic `replace`), kept where `Kpui.settings` keeps its files.
125. **A list does not say where it is scrolled to (W7).** The PDF reader was to read like a
    paper: pages below each other, the page number following the scrolling. `ListHandle` has
    `firstVisibleIndex`, but only when asked; nothing calls the app when it changes, and
    reading it in `render` shows the number of the last render. The reader became a `pager`,
    whose `onPageChange` says it. *Would help:* `onScroll { first, offset -> }` on `list` (or
    a handle whose values are state a view can read), so that a number, a scroll bar of the
    app's own or a "new messages" pill can follow a list. *Done:* a view beside the list reads
    `firstVisibleIndex`, `lastVisibleIndex` or `isAtEnd` of the handle.
126. **A zoomed picture is asked for at its unzoomed size (W7).** `zoomPan` scales what was
    painted, so the `img` of a page inside it is still asked for at the box's size and is
    soft at a zoom of 3. The reader listens to `onZoomChange`, keeps a detail per page and
    lays a second `img` over the first whose request carries that detail in its key and
    multiplies the size it is asked for; the same key asked for larger would not do, since
    nothing asks for it larger. Writing those loaders also took a look into
    `ImageLoading.kt`: a picture that comes back a pixel short of what was asked (a size
    rounded down) counts as the file's own size and is never asked for again, silently, so
    both loaders round up. *Would help:* an `img` inside a `zoomPan` asking for its picture
    again at the zoom it settles at (in tiles, for a page at six times), and a way for a
    loader to say "this is all there is" that is not a guess from the size.
127. **A box with a page's proportions is computed by hand (W7).** The paper under a page and
    the search's marks need the rectangle an `img` with `fit(ObjectFit.Contain)` draws into;
    there is neither an aspect-ratio style nor a way to ask the image for it, so `fitted()`
    works it out again in two canvases. *Would help:* `aspectRatio(width / height)` on
    `Styled`, which would make the page a box of its own that the picture, the paper and the
    marks simply fill.
    *Done:* `aspectRatio(ratio)` on `Styled`: given one side (its own, a stretch, a parent's
    percentage), the other follows, within min and max.
128. **A view cannot ask how large its box is (W8).** Which tiles a map shows follows from
    the size of its box, and `render` does not know it. The map takes `windowSize()`, which
    is never too small, and so asks for a few tiles under the card beside the box; the
    gestures take the real box from their events. *Would help:* the size of the last layout
    in `render` (an `onSize { }` that sets state, or a builder that hands the box's size to
    its block), which a chart, a grid of photos and a page of a PDF would use as well. *Done:*
    `Div.onSizeChange`, whose state is drawn before the frame shows. The map still takes the
    window less the bars (191), which is its box.
129. **Whether a picture is loaded is not something a view may read (W8).** After zooming
    in, the map was to show the loaded tiles of the level above under the ones still on
    their way, so `render` asked `Kpui.images.cached(key)`. The stale-read check said so at
    once, and rightly: a tile that arrives changes what `render` returns without any state
    changing. The model now keeps the level that was left as state and the map draws that
    level underneath, loaded or not. *Would help:* `img(request, until = other)`, a second
    request shown until the first has come, which a photo's thumbnail under its full
    picture needs too.
130. **A picture that failed stays failed (W8).** Without a connection every tile fails, and
    `ImageLoader` then leaves those keys alone, which is right for a broken file and wrong
    for a tile. The model walks the tiles in view, calls `forget` for the failed ones and
    counts a state up so that the map renders and asks again, when the app comes to the
    front and at most every five seconds while the map is moved. *Would help:* a request
    that can say "try me again" (`retryAfterMillis`), or `ImageLoader.retry(keys)` that
    also invalidates the elements showing them.
131. **A fling is a loop in the model (W8).** As for the camera's swipe (118), the drag is
    `onMouseDown`, `onMouseMove`, `onMouseUp` and two flags, one of them only to drop the
    click that ends a drag. The glide after the finger lifts and the zoom of a double tap
    are coroutines that wait 16 ms and move the camera, since nothing calls an app once a
    frame: `animate` moves a style, not a value of the app. *Would help:* `onDrag` with the
    lift's velocity, and a value that glides (`animated(0f)` in an entity, with a fling's
    decay as one of its curves).
    *Since then:* `onDrag { }` has the lift's velocity, and the map is moved by one: no flags,
    and a finger that trembles on a tap no longer moves it. A value that glides is still open.
132. **What made W8 easy:** a tile is an `ImageRequest` of twenty lines, and the loader did
    the rest: a few at a time, none twice, cancelled when the map has moved on, kept within
    its memory. Placing everything from one element in the box's middle (`left(50.percent)`,
    `top(50.percent)`, no size) made the tiles, the dot and the pin plain `left` and `top`.
133. **A picked file cannot be changed where it lies (W11).** The database client opens a
    file from the picker, but a `PickedFile` is the file's bytes and nothing else, and SQLite
    opens paths. So the bytes go into a temporary file, and what the user edits in the grid
    stays in that copy; the client can only say so under the file's name. On the desktop
    `--file=...` edits the file itself, the Open button beside it does not. (Point 116 met the
    same class when it wanted to read in pieces.) *Would help:* a `PickedFile` that also says
    where it lies when the platform knows (the desktop's path), and one that can be written
    back to (`ACTION_OPEN_DOCUMENT` with a write grant on Android). The log viewer met it a
    third time (2026-12-20): it reads a log of a million lines from where it lies to stay in a
    phone's heap, but a log picked with its Open button arrives whole as bytes, so only a file
    handed over by another app (a descriptor) or the desktop's `--file` is read in place.
134. **`autoFocus()` focuses once per state, and state outlives its element by a frame
    (W11).** The cell editor of the database grid is a text field with `autoFocus()` under the
    cell's key. After an edit was saved, starting the next edit of the same cell gave a field
    without focus: the field's state from the edit before was still there, since a state is
    dropped only in the second frame without its element, and a window that is left alone draws
    no frames, so "a frame later" can be seconds later. Workaround: a key that counts the edits
    (`id("edit-$n")`) around the field. *Would help:* `autoFocus()` that takes effect whenever
    the element was not there in the frame before, or `window.focus(key)` for an element that
    the next render builds.
    *Done, by another way:* a `FocusHandle` focuses its element whenever `focus()` is
    called, also one that the next render builds. `autoFocus()` still counts once per state,
    and the grid still counts its edits.
135. **Work in slices has nothing to wait for but `yield()` (W11).** The log viewer filters a
    million lines in slices of a few milliseconds with `yield()` between them, which is right on
    a UI thread. A test or a measurement cannot see it: `VirtualClock.runCurrent()` runs the
    whole chain of `yield()`s before the next frame, so the frame budget between two slices is
    not observable, and `logsBench` brought a dispatcher of its own that runs one turn at a
    time. *Would help:* `awaitFrame()` on a window (suspend until the next frame was drawn),
    which is what such a model means, and a `VirtualClock.runOne()` for tests. *Done in part:*
    `runOne()` runs one turn; `awaitFrame()` is still open.
136. **`find` and `clickText` cannot be told where to look (W11).** The grid shows "3" as a
    row number, as an id and as a table's row count; the test had to pick the right one by
    comparing bounds with those of the rows' container. *Would help:*
    `find(within = "rows") { ... }` and `clickText("3", within = "rows")`. *Done,* both.
137. **The frame scenarios cannot draw an example app (W11).** `benchmarks/` also runs on
    Kotlin/Native, the example apps are built for the JVM and Android, so the million-line
    measurement is a program of its own in `examples/desktop` with a second, smaller copy of
    the measuring loop (warm-up, input and frame timed together, median and percentiles).
    *Would help:* the runner's measuring core where a JVM-only program can use it too.
138. **What made W11's next steps easy:** `uniformList` did not care whether its million rows
    came from an array that grows behind its end; `event.window.clipboardText` made copying one
    line; `HeadlessWindow.answerRequests` let the tests pick a file; and a text field in a
    28 px row of a list needed only a height, a border and `onSubmit`.
139. **`ellipsis()` quietly undoes `maxLines(2)` (T2).** A favourite's name was to take two
    lines and end in "…" beyond them: `maxLines(2); ellipsis()` gave one line, because
    `ellipsis()` also sets the line count to one; only `ellipsis(); maxLines(2)` works. It
    looked like a layout problem (a text that would not wrap in a column) until `Elements.kt`
    was read. *Would help:* `ellipsis()` that keeps a line count already given, or
    `ellipsis(lines = 2)`.
    *Done:* `ellipsis()` keeps a line count already given.
140. **A test cannot ask whether a key is on screen (T7).** `find { }` hands out `Found.id` as
    an `ElementId`, a chain of keys, so "the new contact has no Delete row" was tested by its
    words (`!shows("Delete contact")`) instead of by `editor-delete`, the key the other
    tests click. *Would help:* `HeadlessWindow.exists(key)`, or `Found.key` for the last key of
    the chain.
    *Done:* `Found.key`, so `find { it.key == "editor-delete" }` says whether it is there.
141. **Rows of a label and a value are written twice (T7).** The contact editor's numbers and
    e-mail addresses are the same thing (a field, a cross that takes the row away, chips for
    the label, a row that adds one, the caret in a new row) with two copies of the view and the
    model's five functions each. *Would help:* a component for an editable list of labelled
    values, or at least an example of the pattern with a generic row type.
142. **What made T7 easy:** `confirmDialog` (then in the apps, now in kpui-components) gave deleting a contact
    the same question as every other app in one line; `chip` made the labels; and
    `HeadlessWindow.answerRequests` let one test walk through a refusal, a refusal for good and
    a failed write.
143. **`shadow()` in a `focus { }` block adds to the component's focus ring (#342).** The
    messages' composer is a bare text area inside a round field, so it took away the area's
    border and ring with `focus { borderColor(Color.Transparent); shadow(Color.Transparent,
    blur = 0.px, spread = 0.px) }`. `shadow` appends to the shadows already set, so the ring
    stayed as a square frame inside the round field while typing, on the phone as on the
    desktop; no test or picture looked at the composer with the focus. `shadowNone()` is what
    replaces them. *Would help:* a word in `shadow`'s KDoc that it adds, or a way to style a text
    field as bare (no box, no ring) instead of undoing `fieldLook` piece by piece.
144. **The navigation bar rode on top of the keyboard (T2, phone search).** On the S24 the
    phone app's tabs slid up over the on-screen keyboard while its search was being typed:
    `surface { }` pads by `SystemAppearance.safeArea`, which grows by the keyboard, and the bar
    is the last child of the column, so it sat on the keyboard's edge, taking 56 px from the
    results and offering taps that make no sense while typing. Every app with a
    `navigationBar` had it (phone, clock, music, gallery). *Done:* `navigationBar` is no longer
    laid out while `SystemAppearance.keyboardHeight` is above zero, as the phone's own apps
    keep it behind the keyboard. A test sets the safe area and the keyboard height by hand,
    which works, but nothing in `HeadlessWindow` says it can: *would help:* a
    `HeadlessWindow.showKeyboard(height)` that does both and undoes them on `dispose`.
145. **Half the contact editor was German (T7).** On a German phone the editor's labels
    ("Mobil", "Privat", "Arbeit") came from Android's `Phone.getTypeLabel`, in the system's
    language, while every text the app writes itself is English; `AndroidDates` had already
    met the same thing for day names and pinned `Locale.ENGLISH`. The labels are now named by
    `ContactLabels` in common code, by Android's type numbers, and Samsung's own accounts
    ("vnd.sec.contact.phone") are called "This phone" and "SIM". The system's permission
    dialog stays in the phone's language. *Would help:* the roadmap's languages item (texts
    per language, chosen from the system's), so that an app follows the phone instead of
    pinning every platform name to English one by one.
146. **A snackbar does not know what is at the bottom (W3 export).** The export's message
    over an open note sat on the note's own bottom bar ("Checklist" and the time of the last
    edit) at the list's `bottom(28.px)`; it needed `bottom(64.px)` in the editor and
    `bottom(52.px)` in the reading view, numbers copied from the bars' heights. A picture
    showed it, a test would not have. *Would help:* a snackbar that sits above the screen's
    bottom bar by itself, or a slot for it in a screen's scaffold, as Material's has. *Done*
    (K20): the snackbar floats in what the bars that say `keepClear()` and the keyboard leave;
    the notes' bar under a note says it, and their box without a height before it is gone.
147. **A tap cannot bring an element into view (W5 warnings).** The weather's warnings card
    lies below the day's scene, out of sight on a phone, so the most severe warning is also a
    line under the temperature. That line would best scroll the page to the card, but an app
    cannot ask for that by the card's id: `scrollIntoView` is the window's, for focus and
    carets, and a `ScrollHandle` scrolls by pixels, which the app does not know for an
    element. The line opens the first warning in place instead. *Would help:*
    `ScrollHandle.reveal(key)` or `Window.scrollIntoView(key)` for apps. The test met the same
    wall and scrolls by pixels to read the card's end. *Done:* `ScrollHandle.reveal(key)`, and
    a tap on the line glides to the card with that warning open.
148. **Framing a 3D scene is trigonometry by hand (W5 scene, K16).** The weather's 3D ground
    had to stand where the 2D one did: the house about 230 px wide, its foot on the ground
    line. The camera's distance came from the field of view and the pixels a unit should
    take, its tilt from two arc tangents. *Would help:* a camera made from what it should
    show, say `Camera.framing(box, into = rect)`, or at least `Scene3DScope` telling how many
    pixels a unit is at a distance.
    *Done:* `Camera.framing(center, radius, width, height, into, yaw, pitch)` makes the camera
    that shows a ball of the scene in a part of the canvas, and `camera.pixelsPerUnit(distance,
    height)` tells how large a unit is drawn. The weather's stage keeps its own sums.
149. **Layers are the depth order of a scene that moves (W5 scene, K16).** The train passing a
    town needed its own layers: the town's lit windows (decals, layer 1, see 111) came out in
    front of the train, which is nearer. So the train went to layer 2 and its windows to 3,
    its passenger to 4; the house's walls and floor went under everything in the room
    (layer -1), since their large faces sort badly against a chair by the middle. It works,
    but the layers are a hand-made depth order. *Would help:* the GPU depth buffer of K16's
    later part, or a decal that belongs to the mesh it lies on and sorts with it.
150. **No colour times a number (W5 scene).** The sun's light dims as it sets, so its colour
    had to be scaled: `Color.mix(Color.Black, 1 - k)` does it, but reads as a blend, and the
    app wrote a `scaled` of its own. *Would help:* `Color.times(k)` or a `brightness(k)`.
    *Done:* `color * k`.
151. **A `uniformList` cannot be asked to show a row (W11 grid keys).** The database grid
    moves the cell looked at with the arrow and page keys and must keep it in view. `list`
    has `ListHandle.revealItem`, `uniformList` only a `ScrollHandle`, which knows the content's
    overflow but not the height of the list itself: the grid takes it as all its rows' height
    less `maxScrollY`, which holds only while the list has no padding, and does the same
    sideways for the columns. A page key needs that height too. After an edit the field that
    had the focus is gone and the keys land nowhere; nothing can focus the grid by its key,
    so a zero-sized element with `autoFocus()` under a key that counts the edits takes the
    focus back (point 134). *Would help:* `revealItem` and `visibleCount` for `uniformList`
    (one handle for both lists), a `ScrollHandle.viewportHeight`, and `window.focus(key)`.
    *Done* for the rows: `uniformList(handle = ...)`, which the grid uses for the arrow and page
    keys. Sideways it still reckons with the widths of its columns.
152. **What lies on a picture cannot be laid out over it (W7 links).** A PDF page is a
    picture fitted into its stage, and its links are boxes in the page's points. Where the
    paper lies is known only while painting (a canvas's `width` and `height`, as the search's
    marks are drawn), so the links cannot be elements of their own: one element over the whole
    stage takes a tap, works out the paper from `event.bounds` (zoomed bounds, which the hitboxes
    follow) and looks for the link there. A link therefore has no hand cursor and is no node
    for a screen reader. *Would help:* children placed in a picture's coordinates, as an
    `img` with `fit(Contain)` lays out its content box (an overlay that takes the picture's
    fitted rect), or an `aspectRatio` box that a page can be put in.
153. **A picture cannot be drawn through a colour filter, and a view does not know the screen's
    density (W8 dark map).** The dark map needs each tile through a colour matrix; `img` has no
    filter and `Image` no pixels, so every platform decodes and redraws the tile itself (Skia
    on the desktop, `Bitmap` and `ColorMatrixColorFilter` on Android) behind a hook of the
    app's own, with the matrix's offsets in 0..1 for one and 0..255 for the other. Whether a
    sharper tile is worth fetching depends on the density, which a view cannot read
    (`windowSize()` has none); the tile's request works it out from the pixels its `load` is
    asked for against the points the view shows it at, and keeps that out of its key. A test
    cannot find the dark layer either, as it takes no input (point 99's kin): it reads the
    screenshot's pixels. *Would help:* `colorFilter(matrix)` on `img` (and in the renderers),
    `windowDensity()` beside `windowSize()`, and `find` for every element with an `id`. *Done in
    part:* `ColorMatrix` with `colorFilter(matrix)` on every `img` and in a `canvas`, offsets in
    0..1 everywhere, and `windowDensity()`. The map still draws each dark tile once and keeps it.
    Open: `find` (point 101).
154. **A container that takes taps hides everything inside it from screen readers (launcher).**
    The home screen has an `onClick` (a tap on a free place ends the edit mode), so kpui read it
    as one button and merged what is inside into its label; the apps, folders and clock inside
    are nodes of their own, which a merging node drops, so TalkBack saw one unlabelled button
    on the whole home screen (found with `uiautomator dump` on the S24). The workaround is
    `role(Role.None)` on the container. Merging nested nodes into the parent is right for a
    button's text, but losing actionable nodes inside it quietly is not. *Would help:* nodes
    inside a merging node kept as its children (as Compose does for nested clickables), or a
    check in tests that warns when a clickable element swallows other clickable elements.
    A second, smaller trap: a screen reader's activation goes straight to `onClick`, without
    the press that resets a launcher's "swallow the click after a swipe" flag, so the first
    activation after a drag did nothing; `onAccessibilityAction(Default)` now bypasses it.
155. **A text cannot carry an id, and the error points elsewhere (W9).** `text("…") { id("refused") }`
    fails with "'fun id(key: Any): Div' cannot be called in this context with an implicit
    receiver": `Text` has no `id`, so the call reaches for the `Div` around it, which
    `@KpuiDsl` forbids. The message names the outer div, not the missing function on `Text`.
    Workaround: no id on texts; the tests find them by what they say. *Would help:* `id` on
    `Text` (a test wants to find a notice without matching its words), or at least a `Text.id`
    that is deprecated with a message saying texts are found by `shows`.
    *Done:* as point 8.
156. **A saved value that has to do something when it changes is written out by hand (W9).**
    The camera's QR scanning tells the hardware to start or stop and clears the chip it shows,
    so a `saved` property, which only redraws, was not enough: the model keeps a plain `state`,
    writes the key itself and observes it (`own(settings.observe("scan") { ... })`) to run the
    same `scan(on)` the button runs. The settings app observes each switch the same way to keep
    its list current. Both decode the text again (`toBooleanStrictOrNull() ?: default`), the
    third copy of each default beside the app's `saved` and `AppSwitch`. *Would help:* an
    `onChange` on `saved` (run after an assignment and after a change from the store alike),
    and the declared `Setting` of 122, which would carry the key, the default and the
    decoding in one place.
157. **A zoomed picture cannot be cut into tiles in view (W7 tiles).** A page zoomed six
    times is too large for one picture, so it becomes a grid of tiles, each loaded at its size.
    Three things were missing. `zoomPan` reports the zoom but not where it stands, so a view
    cannot say which tiles are in view; nothing in a layout is skipped for lying outside the
    clip, so every `img` of the grid loads; and the paper's place on its stage is known only
    while painting (no aspect-ratio box, as in 152). Workarounds: the tile is a `Div` subclass
    whose `paint` asks `boundsAt` whether it is in the window and at its zoom, and skips
    painting otherwise, which also keeps its picture from loading; the stage's size is kept by
    the paper's canvas when it paints and read when the zoom settles. Both needed a look into
    `Element.kt` and `ImageLoading.kt`. *Would help:* `img` loading only what is in the clip, or
    a tiled picture element (`tiledImg(width, height) { region -> request }`) that does what
    the gallery's large photos (G2) need as well; and `onZoomChange` giving the visible part.
158. **"Copied" is written by hand a third time (S1 codes).** The code's chip under a message
    says "Copied" for a moment after a tap, as the Copy buttons of the database and log tools
    do: each keeps a `state` of what was copied last and launches a coroutine that clears it
    after `delay(COPIED_MILLIS)`, a constant each file declares again. There is no copy icon
    either (`AppIcons.Copy` is new). And Android 13 and later show their own note of what was
    copied, so on a phone the chip's word repeats the system's. Workaround: the same state and
    coroutine as in `LogsView`. *Would help:* a `window.copy(text, label)` that writes the
    clipboard, says so where the platform does not (desktop, Android 12 and older, a screen
    reader's announcement) and tells the caller for how long, and a copy glyph among the
    components' icons. *Done:* `window.copy(text)` with `justCopied(text)` in `render`, the component
    `copyButton`, which tells a screen reader too, and `Icons.Copy`. Android's own note comes as
    before: the word on the button stays beside it, since not every maker's Android shows the note.
160. **A list cannot sit at its bottom while it is short (S1).** Google's Messages shows a
    conversation of one or two messages right above the composer; `list { stickToBottom() }`
    starts at the end of a long one, but rows that do not fill the list start at its top, and
    the list places its rows itself, so `justifyEnd()` does nothing to it. Nothing tells the
    view how tall the rows are against the list either, to push them down with padding.
    Workaround: up to 40 rows a conversation is a plain scrolling column whose inner column is
    at least as tall as the space (`minH(Fraction(1f))`) and `justifyEnd()`; longer ones stay
    the list, as does one that a search jumps into, which needs the `ListHandle`. Two ways of
    drawing the same rows, and the switch between them at 40 is a guess about screen heights.
    *Would help:* `stickToBottom()` (or an `alignEnd()` of its own) putting rows that do not
    fill the list at its bottom, as `reverseLayout` does in Compose's `LazyColumn`.
    *Done:* `fillFromBottom()` on a `list`; a conversation is the one list again, however
    long it is.
162. **A folder screen is four edits and a header written again (S1 archived).** The archived
    folder is a screen of the app's `Nav`: a case of the sealed `MessagesScreen`, a branch in
    the view's `navHost`, and a word each in the saver's `encode` and `decode`, which only the
    compiler's exhaustive `when` in `encode` reminds of (a missed `decode` drops the screen
    after Android recreates the activity, silently). Its header, a 44 px back button and a
    title, is the fifth copy in `MessagesView` (backup, chats, spam, blocked, archived), as the
    components have no top bar with a back button. Workaround: copied the spam folder's
    screen. *Would help:* a `topBar(title, onBack)` among the components, the 60 px header of
    `docs/LOOK.md`; and a `Nav` saver that takes one table of screens and their words, so that
    `encode` and `decode` cannot disagree.
    *Done in part (`topBar`):* the messages app's seven headers and the settings app's are
    `topBar` from `kpui-components`, with a "Back" label the copies lacked; the saver's table
    is still open.
165. **A one-line field shows the end of a long text until it is touched (W3 title).** An
    open note's title was a `textInput`; with a title wider than the phone, the field showed its
    end, cut at the left. The field's caret starts after the last character, and painting
    scrolls the caret into view whether or not the field has the focus (`TextInput.paint`), so
    an unfocused field shows the end; Android's `EditText` and a browser's `<input>` show the
    start until the user goes in. No call sets the caret or the scroll from outside either.
    Workaround: the title is a `textArea` that wraps, with `onEnter { it.window.focusNext() }`
    so that Enter goes on to the text and the title stays one line; a long title is then read
    whole, which suits a note. *Would help:* an unfocused one-line
    field showing the start of its text, and the caret starting where a tap puts it.
    *Done:* a one-line field nobody is in shows where its text starts (the right end of one
    read from the right), and a tap there puts the caret under the finger without scrolling;
    the focus from the keyboard still brings the caret into view (`ShapedTextTest`).
167. **A tab that is not shown loses its place (G4).** Switching from the albums to the photos
    and back put the albums at their top again, and the photos too: the page not shown is not
    built, and its lists' element state goes after two frames. Closing an album had the same
    gap until `navHost` began keeping the screens below in hidden boxes (a592d369); the
    gallery's two tabs are not screens of the `Nav`, so nothing kept them. The way out was in
    `Navigation.kt`: a hidden element holds the state of what was inside it, so the tab not
    shown is an empty `hidden()` box under the id its page has. Workaround: two boxes,
    `page-photos` and `page-albums`, one of them hidden. *Would help:* a `pages(selected)` (or a
    `keep` on `navigationBar`) that keeps each tab's page as `navHost` keeps screens, and a
    line in the guide that `hidden()` keeps the state inside it; it was found by reading code.
168. **`surface` cannot be see-through (W10).** The keyboard's room above the keys, where a
    key's preview pops up, must let the app below show, but `surface(themes)` fills the whole
    window with the window colour and pads it by the safe area, which the keyboard pads itself
    only at the bottom. Workaround: `themed(themes)` and the text colour set by hand, found in
    `Components.kt`. *Would help:* a `surface` without a background (`surface(themes, fill =
    false)`), or a line in `surface`'s KDoc naming `themed` for a root that is not a window.
169. **Keys built in `render` are new objects in every frame (W10).** The model kept the keys
    fingers hold as `Key` objects and the view compared them with `in` to draw a key pressed;
    since the rows are built again whenever the layer, the language or the field changes,
    the comparison failed after a re-render and the pressed look stuck to nothing. Workaround:
    keys are compared by `id`. Not kpui's fault, but easy to trip over with views that render
    often. *Would help:* a sentence in the guide's "State" page that values made in `render`
    are new each time, so identity is for the model's own objects.
170. **Not every font has the keyboard's signs (W10).** `⌫` and `⇪` are boxes with the desktop's
    default font, though Android's has them. Workaround: the backspace, shift, caps lock and
    globe are `icon`s drawn from SVG paths. *Would help:* a fallback font for symbols in the
    desktop's text system, as Android's has, or a set of common key icons in `Icons`.
171. **`Kpui.settings` forgets in a second process (W10).** The keyboard runs in `:keyboard`;
    kpui finds the preferences through `KpuiInitProvider`, which Android starts in the main
    process only. There `Kpui.settings` silently fell back to memory whenever it was read
    before the first `KpuiView` was made (the keyboard's settings screen did), and kept that
    for the whole process: learned words, language and height were gone after a restart.
    Workaround: the keyboard sets `Kpui.settingsHost = AndroidSettingsHost(context)` itself.
    *Would help:* a warning (or an exception) when `settingsHost` falls back to memory on
    Android, and not caching that fallback, so a later `KpuiView` or `Kpui.init(context)`
    still brings the real preferences.
    The keyboard has since become an app of its own whose main process it runs in, and the
    workaround went with it; the trap stays for any app with a second process.
    *Since then:* the camera and the photos have a process of their own (`:media`), and
    `AndroidSettingsHost` works across processes: a further one reads and writes through the
    main one and hears of its changes. It still has to be named in `Application.onCreate`.
172. **A second app module copies the apps' look (W10).** The keyboard became a module of its
    own so that its APK carries no other app; `drop`, `kpuiThemes` and the delete confirmation
    live in `examples/apps`, which would bring every app along. Workaround: `Look.kt` in
    `examples/keyboard` copies the few lines. *Would help:* kpui's drop corner as a styling
    call (`theme.metrics.dropCorner` exists, the shape does not) and a confirmation dialog in
    kpui-components, so that apps need no shared module of their own for them. *Done:*
    `corners(radius)` cuts the corners as the theme says, and `confirmDialog(asking, onClose)`
    is in kpui-components. The keyboard and all the apps use them; `Confirm.kt` keeps only the
    words of a question asked often (`discardChanges`).
173. **No box with rounded edges for 3D (W5 scene).** A scene meant to look as soft as
    Samsung's weather is made of boxes with rounded edges and of capsules, and `Mesh` had
    only `box` with sharp ones: a rounded box needs the corners of a sphere spread over the
    faces of a cube, with the normals of each, which is not what an app should work out.
    *Done:* `Mesh.roundedBox(width, height, depth, radius, color, segments)`, smooth, standing
    on y = 0 as `box` does; at half the width and depth it is a capsule.
174. **A `canvas` cannot be named (W8).** The route on the map is a `canvas`, but `Canvas` is
    `Styled` and not a `Div`: `id`, `role` and `label` do not exist on it, and the compiler's
    complaint ("cannot be called in this context with an implicit receiver") named the outer
    element's `id`, not the missing one. Workaround: a `Div` with the id, the role and the
    label, and the canvas inside it. *Would help:* `id`, `role` and `label` on `Canvas`, as
    everything drawn wants a name for screen readers and tests.
175. **An element of no height is "an element that takes no input" (W8).** The suggestions
    under the directions' fields had `flex1()` in a column whose height came from its content,
    so they were laid out 0 pixels tall and nothing of them was shown; `click("suggest-here")`
    failed with "takes no input, so lookups do not see it", though the row had an `onClick`,
    and `shows("Canvas Museum")` was simply false. Found by printing the model's state and
    `find { true }`, which listed the keys. *Would help:* the lookup's error telling the two
    apart ("has a hitbox, but is laid out 0 × 0" or "is clipped away by `route-suggestions`").
    Related: `shows` looks at one line of text, so a sentence that wraps is not found whole;
    the KDoc says "a line", which was read only after the test failed. *Done:* the error says
    that it is laid out 0 high, or which element it lies outside of.
176. **What a panel covers is a guess (W8).** A route is fitted into the part of the map that
    the directions' card, sheet and the map's buttons leave free, so the model needs their
    sizes. A sheet's height is the view's own number, but the card's comes from its content,
    and kpui has no way to hear an element's laid-out size. Workaround: the card's height as a
    constant (`TOP_CARD`, measured by eye on a screenshot), told to the model in `render`, and
    the route fitted again when that changes, since the route can come before the panels are
    laid out. *Would help:* an `onLayout { bounds -> }` (GPUI's `on_layout`-like prepaint
    callback, Compose's `onGloballyPositioned`) for overlays that other parts must keep clear of.
    *Done:* `onSizeChange` on the card, whose height the route, the buttons and the suggestions
    take now.
177. **No blur of what lies behind (W5, the hours on glass).** The design asks for a card of
    frosted glass over the scene, as CSS's `backdrop-filter: blur()` makes it, and kpui can
    blur a shadow but not what an element covers. Workaround: a faint white gradient with a
    fine bright border, which reads as glass over the soft sky but not over the sharp rain
    streaks behind it. *Would help:* `backdrop(blur = 20.px)` on `Styled`, done in the
    renderers as a blurred copy of the frame under the element's rounded box.
178. **A scroll handler turns a finger's drag into scrolling (isle).** The island turns under a
    finger and comes closer with a mouse's wheel. With `onScrollWheel` on it, every touch drag
    was cancelled after its press (`onPressCancel`) and arrived as scroll events instead; the
    everyday launcher's code says the same in a comment. Workaround: the handler is added only
    where the host has a mouse (`IsleView(model, wheel = true)` on the desktop). *Would help:* a
    wheel handler that touches do not go to, or a line in `onScrollWheel`'s KDoc saying that
    it makes the element a scroll container for fingers.
    *Done:* `onScrollWheel(fingers = false) { }`, and the KDoc says what the other one does
    to a finger's drag.
179. **A pager in a dialog keeps the window's width (isle).** The tour's pages were laid out as
    wide as the window and cut off at the right: the pager guesses that width before its first
    paint, and in the dialog the guess stayed. In a page as wide as the window it does not
    show. Workaround: each page sets its own width (`w(wide.px)`). *Would help:* the pages
    laid out again in a popover once the pager's width is known, with a test. *Done:* it was
    any pager narrower than its window; the pages kept their first layout (found with the
    calendar's weeks).
180. **3D that lies close together needs layers by hand (isle).** Windows on a wall, a sign on a
    tile: sorted by the middle of their triangles, what is in front came out behind. Workaround:
    a layer for each such part, up to four per tile, counted from back to front; 14 tiles
    nearly use up the 64 layers above the ground. *Would help:* a mesh drawn "on" another one
    (`mesh(sign, on = plate)`), sorted right after it.
181. **A mesh cannot be tinted or faded as it is drawn (isle).** The beam of the lighthouse and
    the smoke fade, so there are six and eight copies of their meshes in steps of alpha.
    *Would help:* a `color` or `opacity` on `mesh(...)`; `Scene3DScope` has a tint inside
    already, for `softShadow`.
    *Done:* `mesh(..., tint = )`; the beam and the smoke are one mesh each and fade evenly.
182. **A picture cannot lie on a 3D face (isle).** The apps' icons on their tiles are mosaics of
    24 by 24 coloured squares. It became a look of its own, but it was not a choice. *Would
    help:* an `Image` on a plane in `scene3d`, or at least an image in `PaintScope`, which draws
    text and paths but no pictures. *Done:* `Mesh.picture` (223).
183. **The map zoomed under one finger (W8).** On the phone a one-finger swipe zoomed the map
    instead of moving it; on the desktop, with the mouse, all was well. Same cause as launcher 2:
    the map's `onScrollWheel` (the wheel zooms) made `Window.canScroll` count the map as
    scrollable, so the touch recognizer turned every swipe into scroll events, which the handler
    read as wheel turns, and the map's drag handlers never saw the finger. The tests drove the
    map with `mouseDown`/`mouseMove` and could not see it. *Fixed in the framework:*
    `onScrollWheel(fingers = false) { }` hears only wheels and touchpads, so a finger's drag
    over the element stays a drag; MapsTest now drives the map with `touchDown`/`touchMove`.
    Lesson for tests: drive what a finger does with the window's touch calls, not the mouse's.
184. **Small things on large faces sort wrongly in 3D (W5, the richer models).** Books on a
    shelf, a laptop in front of the window, the glass and doors of the town's facades: where
    a small face lies on or just before a large one, sorting by triangle sometimes puts the
    large one in front, and the small thing vanishes or shows as a half. Workaround: such
    things are their own meshes on a higher `layer`, which means thinking about which layer
    every overlapping thing needs. *Would help:* the depth buffer of K16 on the Android and
    Skia renderers too, or a note in `scene3d`'s KDoc that `layer` is the tool for this.
    *Done:* `mendOverlaps` (see 111) for models whose parts nobody wants to sort by hand, and the
    note. The weather's room keeps its layers, which cost nothing.
185. **What a rounded box costs is not said (W5).** Giving a room some forty rounded boxes,
    capsules and balls took the scene from 7,000 to 35,000 triangles and the page's paint
    from 3.4 to 5 ms before counting showed why: `roundedBox` with three segments is 588
    triangles, a ball of 16 by 10 is 320. Workaround: plain boxes for the small things,
    fewer segments elsewhere (12,000 triangles, back to 3.5 ms). *Would help:* the triangle
    count per segments in the KDoc of `roundedBox` and `sphere`, and `Mesh.triangleCount`
    mentioned there for checking.
186. **An animated `translate` moved what is in a box, not the box (H17).** The status bar's
    panel comes down as a blind: a clipping box slides one way, its content the other. With the
    `translate` inside `animate { }` the content moved and the box's background, clip and
    hitbox stayed. *Done:* `Element.boundsAt` reads the style as the frame resolved it
    (`ZoomPanTest.anAnimatedTranslateMovesTheBoxAndNotOnlyWhatIsInIt`).
187. **An `img` cannot be tinted (H17).** A notification's icon is a white shape to be drawn in
    the text's colour, as `icon` does with a path. Workaround: each is rendered twice, for dark
    and for light. *Would help:* `img(image) { tint(color) }`. *Done:* `tint(color)`, and
    `tint()` for the colour of the text around it; the status bar keeps one picture of each icon.
188. **Knowing that a press became a drag takes a flag of one's own (H17).** The panel closes by
    a drag that may start on a button, which must then not be clicked; `claimPress` does that
    but is internal, and `holdPress` only keeps the press from scrolling. Workaround: a
    `dragged` flag the click handlers look at. *Would help:* a public `claimPress`.
    *Done:* `Window.claimPress()` is public, and `onDrag { }` claims by itself. The bar, its
    panel, the player's card, the launcher and Isle use it and have lost their flags.
189. **`KpuiView` in a service works, but nothing says how (H17).** `setContent` in a window of
    the `WindowManager` needed no activity. Learned by trying: ask for
    `FLAG_HARDWARE_ACCELERATED`, and `requestFocus()` for back. The panel also wrote its empty
    edges into the safe area the launcher reads, whose dock slid down behind it (seen on the
    S24). *Done* for that: `KpuiView.isOverlay`. *Would help:* a section in the
    Android guide on overlays, beside the one on keyboards.
190. **A model that launches in its `init` escapes the test's clock (H17).** Made before the
    `HeadlessWindow`, its first `launch` ties it to the real clock, and every later `delay` of
    it ignores `advance`: five tests failed on a panel that never closed, with nothing to say
    why. Workaround: the host calls `refresh()`. *Would help:* the scope looking up the clock
    at each launch, or a warning from `advance` that an entity runs on another clock. *Done:*
    it looks it up at each launch.
191. **`windowSize()` is not the room the app has (W8).** On the S24 the zoom buttons lay under
    the directions' card and the routes' sheet ended with an empty strip. The window is drawn
    edge to edge, so `windowSize()` holds the status bar and the keys' bar, while `surface()`
    pads its content by `SystemAppearance.safeArea`: everything the map laid out by
    `windowSize()` (its viewport, the sheet's height, where the buttons go) was 82 dp too tall,
    and the sheet's own `pb(safeArea.bottom)` padded the keys' bar a second time. The desktop
    and the tests have no bars and could not show it. Workaround: `mapBox()`, the window less
    the safe area, everywhere the map measured itself; a test at the S24's size with its bars.
    *Would help:* a `contentSize()` beside `windowSize()` (what the surface leaves), or
    `windowSize()`'s KDoc saying that it includes the bars; with `onLayout` (176) the question
    would not come up. *Done:* `contentSize()`, which `mapBox()` now is.
192. **No way to keep the screen on (W8).** A journey must keep the screen on, like the
    slides of the notes, the clock's alarm and a call. Each does it in its activity with
    `FLAG_KEEP_SCREEN_ON`, through a callback of its own (`MapsPlatform.keepScreenOn` here).
    *Would help:* `Kpui.keepScreenOn` (or an element modifier `keepScreenOn()` that holds while
    the element is shown), which the Android host turns into the window's flag and the desktop
    into an inhibitor of the screensaver.
    *Done:* `keepScreenOn()` on an element keeps the screen on while the window shows it; the
    journey's panels have it, and `MapsPlatform.keepScreenOn` is gone. Android sets the view's
    `keepScreenOn`, the browser holds a screen wake lock; the desktop is still left out.
193. **A card that changes by itself says nothing to a screen reader (W8).** The journey's card
    moves to the next leg when the phone reaches a stop; a TalkBack user does not hear it,
    since kpui has no live region and no `Role` for a status. *Would help:* a `liveRegion()`
    modifier or `Window.announce(text)`, which Android maps to `accessibilityLiveRegion` or
    `announceForAccessibility`.
    *Done:* `liveRegion()` (`LiveRegion.Polite` or `Assertive`) on the journey's card: a screen
    reader says the card's text when it changes. Android marks the node as a live region, the
    browser says it through an ARIA live region of its own, the native desktop sets AccessKit's
    `live`; the JVM window cannot say it yet. The snackbar's message is one too.
194. **`shows` finds one line, and a long text wraps (W8).** "Leaves 08:52 from Element
    Avenue 1 · Platform 1" wrapped before "1" at phone width: the test's `shows(...)` failed
    and, on screen, the platform's number stood alone. Workaround: the text in two (the time,
    then where from), and a no-break space in "Platform 1". *Would help:* `shows` matching the
    whole text of a `text(...)` across its lines, and a word-joining helper or a note in the
    text docs that `\u00A0` keeps words together. *Done* with 57 for `shows`, and `text`'s KDoc
    says it.
195. **Both system bars get the same signs (isle).** `reportContentBehindBars(dark, color)`
    speaks for the status bar and the navigation bar together. Isle's sky wants white signs
    above while its bar below is white by day, so the three buttons were white on white (seen on
    the S24). Workaround: the activity sets `APPEARANCE_LIGHT_NAVIGATION_BARS` itself, after
    kpui's first frame. *Would help:* the two told apart, `reportContentBehindBars(top = ...,
    bottom = ...)`. *Done since:* the Android host looks at what is drawn behind each bar and
    picks its signs by that; the activity sets nothing any more. Where the scene does not say,
    over a wallpaper, `reportContentBehindBars(dark, darkBehindButtons, color)` tells the two apart.
196. **A sheet that is not modal has to follow the finger by itself (W8).** The routes' sheet
    and the place's card lie over the map and leave it usable, so `sheet(...)`, a modal popover
    with a scrim, does not fit; they have a handle that did nothing, and EST could not close
    them. Dragging them by hand (`SheetDrag`) works with `onMouseDown`/`Move`/`Up` and
    `holdPress()`, but the release still clicks the button the finger started on: the
    `claimPress()` that the popover's sheet uses to take that click away is internal. Every
    button in the header checks `wasDrag` first. *Would help:* `claimPress()` public, or a
    `draggable(axis, onDrag, onRelease)` modifier, or `sheet(modal = false, detents = ...)` with
    a peek height, as Material's bottom sheet and Google Maps have.
    *Since then:* `SheetDrag` is one `onDrag(DragAxis.Vertical)`, and no button asks whether it
    was a tap. *Done:* `standingSheet(stops, stop, onStopChange)` in kpui-core (roadmap K19), a
    sheet that is no dialog and rests at more than one height. The routes' sheet, the journey's
    and the cards of a place and of a stop are built on it, and `SheetDrag` is gone. New with
    it: the whole sheet is dragged, not only its header, and a list in it scrolls once the
    sheet is all the way up.
197. **A canvas cannot turn anything, and cannot keep a picture (W8).** The vector map needs
    street names along their streets, strokes with round ends and dashes, and some thousands
    of outlines a tile that must not be sent to the scene again in every frame of a drag.
    `PaintScope` has `path`, `line` and `text`, all upright, with no `rotate`/`translate`, no
    line caps or dashes, and nothing to draw into once and show many times. Workaround: the
    app describes a tile (`TilePicture`: outlines, colours, names with their angle) in common
    code and each platform rasterises it with its own canvas (Skia, `android.graphics`) into
    an `Image` behind an `ImageRequest`; some sixty lines a platform, but a third platform
    (web, native) has to write them again. *Would help:* `PaintScope.withTransform { }` or
    `rotate(degrees, around)`, stroke options on `path` (cap, join, dash), and a
    `picture(width, height, density) { ...PaintScope... }: Image` that records a canvas into a
    picture off the UI thread on every platform.
198. **Elements that follow a drawing (isle).** The sky's icons are elements that sit on stars a
    canvas draws and moves in every frame. `animate(1f, 0) { translate(...) }`, an animation
    of no length, does it: the block runs at every layout, reads where the star is, and the view
    is not rendered again. Found by reading how `animate` works; nothing says that the block runs
    in frames without an animation. *Would help:* a name for it, such as
    `everyFrame { translate(...) }`, or a line in `animate`'s KDoc.
199. **Nothing in kpui has a spring (isle).** `animate` takes a time and an easing; what a finger
    lets go of wants to go on at the finger's speed. Isle has two of its own by now, one without
    overshoot for the camera (`Glide`) and one with (`StarField`). *Done:* `Spring`, for
    `animate(target, Spring(), held, velocity)`: the launcher's drawer and pages, the status
    bar's panel, the cards of Maps and the photo viewer let go with it. Isle keeps its own two:
    its stage is drawn on a canvas and steps some twenty numbers itself, and the one in
    `StarField` overshoots, which kpui's never does.
200. **Text drawn on a canvas with a halo is a blurred shadow (W8).** A map's names need the
    land's colour around the letters so that a street's line does not run through them.
    `TextStyle.shadow` with a small blur does it, softly; a real halo is a stroke of the
    glyphs under their fill. *Would help:* `TextStyle.outline(color, width)`.
201. **What a view shows may not come from a loader's own memory (W8).** The names over the
    map came with the vector tiles, which a background thread reads; the view asked the tile
    source for "the names in view" in `render`, and the stale-read check caught it at once:
    a tile had arrived between two renders with no state changed. Fixed by handing the names
    to the UI thread together with the state change that announces them (`VectorTiles`
    keeps what it has announced apart from what it has read). The check's message was
    exactly right. *Would help:* nothing more than the check; a line in the docs on
    `ImageRequest` that results beside the picture have to travel the same way.
202. **`find { it.key == ... }` is silent about elements that take no input (W8).** A test
    looked for the names' canvas by its `id` and got an empty list; `boundsOf` on the same id
    explains why (no hitbox, so lookups do not see it). *Would help:* the same explanation
    from `find` when a predicate on a key matches nothing but an element with that id exists.
    *Now:* `find`'s KDoc says that such an element is not among what it finds, and that
    `boundsOf` tells why; the predicate itself does not show which key it looks for.
203. **A model that waits from its first moment on waits by the wrong clock in a test (W8).**
    A kept journey starts its ticker in the model's constructor. `Entity.launch` takes
    `Kpui.uiDispatcher` as it is at the first `launch`, and a `HeadlessWindow` installs its
    `VirtualClock` only when it is made, which is after the model its view needs: the ticker
    then waits by the clock of the test before, and `advance` moves nothing, without a word.
    Workaround: the test makes the clock first, sets `Kpui.uiDispatcher` itself, then makes
    the model and hands the same clock to the window. *Would help:* `HeadlessWindow(clock) {
    view }` building the view (and so the model) after the clock is in place, which the
    lambda already allows when the model is made inside it, said in its KDoc; or an error
    from `VirtualClock` when something waits on a clock whose window is gone. *Done:*
    `kpuiTest { }` has the clock in place before the model is made (52).
204. **Something upright on turned ground is the app's own trigonometry (W8).** `rotate(-bearing)`
    on the map's anchor turned twenty tiles, the route and the phone's dot with one call, and
    nothing else in the view had to know. But a map also has what must not turn: names, a pin
    that stands on its point. Inside the turned element they would need turning back around
    their own point; there is no way to say that, so they live in a second, upright anchor
    and the camera works out where their points have gone (`screenX`, `screenY`). The same
    sum turns a finger's drag into the map's axes, since the box that takes the fingers is the
    upright one: an element that is turned and larger than its parent gets no input in the
    corners it is clipped from, and a 0×0 anchor gets none at all. *Would help:* `upright()`
    on a child of a turned element (drawn unturned around its own middle, wherever the turn
    has put that), and `Window`/the event offering "this position in that element's axes"
    for a handler that sits on another element than the one drawn turned.
205. **A field that appears a second time did not get the focus (isle).** The search in the sky
    shows a field with `autoFocus()`. The first time it took the focus, every time after that
    it did not: the sky's page starts out hidden, a hidden element keeps the state of what is
    inside it, and it went on keeping it after it was shown, the slot that says "already
    focused" too. Found with a test that searched twice. *Done:* an element that is painted
    again lets go of what it held (`Window.keepsStatesInsideNoMore`).
206. **A lookup does not see a `translate` (isle).** The sky's icons are elements at the
    window's corner that `translate` moves onto their stars. `boundsOf("star-…")` answers the
    corner, so a test cannot say where a star is by its id; a text in it is found where it is
    drawn. Workaround: the tests look for the app's name (`find { it.text == "Maps" }`). *Would
    help:* lookups that answer where an element was painted, translate included, as its
    hitbox already is.
    *Done:* lookups answer where the hitbox was painted, `translate` included.
207. **The apps' common code is the JVM's (isle in the browser).** `examples/apps` has two
    targets, both JVM, so its `commonMain` uses what is at hand: `java.math.BigDecimal` in the
    calculator and the launcher's search, `Math.floorMod` and `java.time` in the weather,
    `Dispatchers.IO` as a member, `java.io.File` in notes, files and logs. For the browser, 64
    of its 111 files did not compile, most of them only because they name one that does not.
    Workaround: `examples/isle-web` compiles a list of the sources as they are and brings
    stand-ins for the Java classes they use, `BigDecimal` on JavaScript's `BigInt` (1,626
    results held to the JVM's), later also `File` on a disk in memory, `TimeZone`, `Calendar`,
    zip archives and a little of `java.time`, with which all but the editor run. *Would help:* a decimal type and a time zone in kpui's or Kotlin's common
    library, and `examples/apps` with a real browser target once fewer branches touch it.
    *Done in part:* the decimal type and the time zone are `Decimal` and `Zone` of
    `examples/platform`; the page's `BigDecimal` and `TimeZone` are those now, and the calculator
    and the clock need no stand-in any more. The other stand-ins stay until their apps move.
208. **A soft shadow under small text shows as copies of the text (isle in the browser).** The
    GPU renderers make a text's blurred shadow from 17 copies of its glyphs in two rings
    (`drawSoftGlyphShadow`). Under the island's date, 17 px tall with a blur of 12, the copies
    of the outer ring stand 8 px away and read as a second, faint line of text; Skia and
    Android blur for real and show a haze. Seen in Chromium with WebGL at one and at 2.6
    pixels per point; not worked around. *Would help:* more copies as the blur grows against
    the text's size, or the shadow drawn from a blurred copy of the glyphs in the atlas.
    *Done:* the GPU renderers draw the shadow from blurred glyphs in the atlas. Only a
    shadow too wide for the atlas is still made of copies.
209. **A path has one colour and no clip (K17, Lottie).** Lottie's shapes come with gradients,
    masks, mattes, square or mitred stroke ends and strokes scaled unevenly; the scene's
    `vector` takes one fill or stroke colour, strokes with round ends and corners, and clips
    only to rounded rectangles, and a canvas has no transform. Workaround: the player works
    out every point in the box's pixels itself, fills a gradient with its middle colour,
    draws masked and matted layers whole and gives a stroke the average of its scale.
    *Done:* `PaintScope.path(path, PathPaint(...))`, a gradient and other paths as clips in
    every renderer; the player turns strokes with dashes or ends of their own into outlines
    itself, so that no renderer needs to know them.
210. **A program of several windows knows little about them (toolbox).** The toolbox opens
    every app as a window of one program. `ApplicationScope.window` returns a `DesktopWindow`
    that can only `close()`; the rest goes through its AWT `frame`, and three things were
    missing there:
    - *Bringing a window back to the front.* The host has no call for it, and AWT's do not
      work on a Wayland desktop, where its windows are X windows (XWayland): `toFront` only
      restacks them among each other, and `requestFocus` moves X's input focus to a window
      the compositor does not hold active. On Hyprland the second click on a tile raised
      nothing, and the toolbox, still looking active, got no keys until it was clicked. The
      X way of asking (`_NET_ACTIVE_WINDOW`) only marks the window urgent there unless
      `misc:focus_on_activate` is set. The example now asks Hyprland over its socket to focus
      the window, found by the program's pid and the window's title (`raise` in the desktop's
      `Toolbox.kt`), and keeps `toFront` for other desktops.
    - *Hearing that a window was closed*, to stop what its app started: a `WindowListener`
      (`whenClosed` in `Main.kt`), which every app's branch now uses to `pause()` and
      `release()` its model. Before, a closed weather went on animating and a closed clock
      went on ticking in the toolbox's program.
    - *One count of windows.* A second `application { }` in the same process counts its own
      windows: closing them ends the program under the first one's.

    The closing itself threw: Skiko's layer is disposed inside `Frame.dispose`, a moment
    before the window hears of it, and a frame asked for in between ended in `SkiaLayer is
    disposed` (fixed in `DesktopWindow`). *Would help:* `DesktopWindow.toFront()` that knows
    the compositors, `DesktopWindow.onClosed { }`, a root model released with its window, and
    one window count for the process.
211. **A grid cannot ask for "as many columns as fit" (toolbox).** The tiles should be at least
    220 px wide and fill the row. `gridCols(count)` wants the number, so the view computes it
    from `windowSize()` and its own margins and gaps; a flex row with `wrap()` stretches the
    last row's tiles instead. *Would help:* `gridCols(minWidth = 220.px)`, CSS's
    `repeat(auto-fill, minmax(220px, 1fr))`.
    *Done:* `gridColsFit(220.px)`; the toolbox uses it and asks for no window size.
212. **An icon is one path in one colour, filled by the non-zero rule (toolbox).** The apps'
    Android icons have several layers, some of them half transparent, some lines, some fills;
    the toolbox stacks one `icon(...)` per layer with `absolute()` (`appIcon`). The photos'
    icon uses Android's even-odd fill for its holes; here its hills had to run the other way
    round to stay a hole. *Would help:* `icon` taking several paths with a colour and a stroke
    each, and an even-odd fill for a path. *Done:* the fill, `Path.evenOdd()`; an icon is
    still one path.
213. **A Swing dialog is half as large as the kpui window beside it (toolbox).** Where the
    compositor leaves XWayland's windows unscaled (Hyprland's `xwayland:force_zero_scaling`),
    a kpui window multiplies by the screen's scale itself (`desktopScale`); Swing knows nothing
    of that, so the editor's folder chooser was 251x163 px on a screen scaled by 2, its text
    half the size. The toolbox makes Swing's fonts, icons and bars larger while its chooser is
    open (`sizedForScreen` in the desktop's `Toolbox.kt`), from `desktopScale` over AWT's own
    scale; the factor itself, `awtUnitsPerPixel`, is internal. The host's own `pickFiles` and
    the notes' export folder still open the small dialog. *Would help:* the host sizing its
    file dialog itself, a `PickFolderRequest` beside `PickFilesRequest` so that apps need no
    Swing, and in the end a file dialog drawn by kpui. *Since then:* the host sizes its file
    dialog, and `sizedForScreen` with `JFileChooser.fitScreen` is in `dev.kpui.desktop` for a
    dialog of a program's own; the toolbox and the notes' export use it. The request for a
    folder and the dialog drawn by kpui are still open.
214. **A canvas that moves slowly needed a clock of its own (W5 scene).** The scene drifts at
    24 frames a second, and `nextFrame()` knows only "the next refresh", 120 a second on the
    S24. So the scene counted its time with a coroutine that ticked 24 times a second and set
    a `state`, also while it was scrolled away, behind another app or on a dark screen: 16
    CPU seconds a minute for a scene nobody saw, and nothing in the canvas could tell whether
    it was seen. *Done:* `PaintScope.nextFrame(afterMillis)` and `PaintScope.inSight`; the
    scene reads `frameTimeNanos`, asks for its next frame itself and draws nothing out of
    sight (0.05 CPU seconds a minute scrolled away or on a dark screen).
215. **A soft shape is the dearest thing a canvas can draw on Android, and nothing says so
    (W5 scene).** Clouds, glows and mist are `soft(...)`, some twenty a frame. On the S24
    they were over a third of what the scene cost (15 of 35 CPU seconds a minute, all in
    Android's render thread): a blur that is wide for its shape is rendered off screen and
    blurred again in every frame in which it moved, and six thin streaks of light on the
    lake cost as much as the eight clouds. Finding that took switches in a throwaway build,
    one for each kind of drawing. *Done:* Android's renderer draws such blurs from small kept
    pictures, the same to the eye (worst pixel 4 of 255). *Would still help:* a word in
    `soft`'s KDoc on what a blur costs where, and frame statistics that count the draw
    operations by kind.
216. **Hundreds of small things a frame are hundreds of objects, twice (W5 rain).** A streak
    of rain is `line(Point, Point, ...)`: two points, a `Path` with its two arrays, and on
    Android a path object of the platform's, made anew in every frame because the streak has
    moved; a dot of a drop's trail is `quad(Rect, ...)` with a `Rect`, `Corners` and `Edges`.
    Heavy rain allocated 160 KB a frame against 19 KB without it. *Done:* Android's
    renderer draws a single stroke and an evenly rounded box without path objects, and
    `line(x0, y0, x1, y1, color, width)` and `circle(x, y, r, color)` take plain numbers that stay
    numbers down to the renderer: 34 KB a frame. What is left are the drops' blurred bodies
    (`soft(Rect, ...)`, a `BoxShadow` each) and their gradients. *Would help still:* a way to
    hand a canvas many coloured triangles or lines at once, as `scene3d` does for its meshes.
217. **A canvas's frame replays the whole page (W5 scene).** The scene lies behind the page's
    type and cards, so each of its 24 frames a second has Android draw everything again:
    with the scene's own drawing switched off, the page at 24 frames a second still cost
    13 CPU seconds a minute, which is most of the 16 the overcast scene costs now. Nothing an
    app can do about it short of moving less often. *Done:* Android's renderer compares each
    frame with the one before and keeps what is the same before and after the canvas as two
    pictures on the GPU: of the overcast scene's 344 drawing operations 200 are no longer
    drawn again, the blurred shadows of all the type among them.
218. **One moving figure makes a 3D scene five times as dear, and nothing shows why (W5
    scene, the run).** Asleep, the scene's 12,000 triangles are copied from the frame before
    and its frame takes the UI thread 0.9 ms on the S24. At the desk, where only the arms
    move, it takes 3 ms, and out for a run 5 ms, though the park's trees, benches and lamp
    stand still and only the runner crosses it: 22 CPU seconds a minute against 16 asleep.
    The sort and the writing of every triangle ran again as soon as one moved. *Done:*
    `scene3d` keeps the order of what stood still and sorts what moves into it: the frame at
    the desk paints in less than half the time, waking up in a bit more than half. The runner
    gained little, as a third of the triangles were the runner's, most of them the shadows of the
    limbs and their soft rims. Shapes with a fraction of the corners cast them now
    (`castShadow`): a frame of the run paints in half the time. The numbers that
    were missing are there now: the inspector (Ctrl+Shift+I in the examples) says how long the
    3D scenes of a frame took and how many triangles were worked out and sorted again.

219. **What moves a little kept the window drawing all the time (isle).** The island's sea,
    clouds and fire asked for the next frame in every frame (`nextFrame()`), as there was
    nothing else to ask for: on a screen of 120 Hz that is 120 frames a second for a motion
    that 30 show as well, and in a browser a calm island cost four fifths of a processor
    core. *Done:* `PaintScope.nextFrame(afterMillis)`, made for the weather's scene. The
    island asks for a frame every 33 ms while nothing but that moves, and for every frame
    while a finger is on it, the camera glides or the Studio measures; left alone for a
    quarter of a minute it does with 20 frames a second. Found on the way: a
    later frame that came a moment before its time (a timer counts whole milliseconds) was
    taken as too early, nothing asked for another, and the canvas stood still until a frame
    came for something else; `Window` now takes such a frame as the one that was asked for.
220. **A field that has focus before its window never hears the keyboard (W10).** The typing
    check's kpui field had `autoFocus()` in an activity with `stateAlwaysVisible`: the keyboard
    came up (the manifest asked for it), took every key, and nothing reached the field, at any
    speed. `KpuiView.setTextInputActive` ran with the first frame, before the window had the
    input focus; Android answered `Ignoring showSoftInput() as view=KpuiView is not served`,
    and the connection it then made for the window was never the one the field listens on
    (keys from a hardware keyboard arrived, so the field itself was fine). Tapped into, the same
    field works. *Would help:* `KpuiView` asking for the keyboard again in
    `onWindowFocusChanged(true)` when a field already has the focus, and a test of
    `KpuiInputConnection` being live after that order of events. *Since then:* `KpuiView`
    remembers a request it made without the window's focus and makes it again when the focus
    comes; the typing check has the kind `kpui-auto` for that order of events.
221. **A row of touch targets with gaps has places that are nobody's (W10).** `gap()` between
    keys belongs to no key, so a quarter of the keyboard took no touch; the keys became cells
    with the cap drawn inside, and a handler that wants the cap's place has to take its own
    padding off `event.bounds` again. *Would help:* a touch area larger than the box
    (`touchOutset(3.px)`, as React Native's `hitSlop`), or `onTouch` on the row with the nearest
    child handed in. *Done:* `touchOutset`, where a gap goes to the nearest; small buttons in the
    launcher, the photos, the messages and the notes have one. The keyboard keeps its cells, which
    its swipes and its numbers of where fingers land count on.
222. **The shadow of a small thing costs more than the thing, and moved with it (isle).** Of a
    frame of the island, a quarter went into the soft shadows of eleven plants that sway by a
    degree and another into those of the ring's tiles, with their eighty corners each: shadow
    and mesh were one call, so what moved by a hair had both worked out again. And the
    campfire, whose light flickers, had every mesh of the scene lit again in every frame,
    those it does not reach too. *Done:* `Scene3DScope.castShadow`, by which the plants'
    shadows sway in steps of a degree and a tile's comes from a plate with fewer corners;
    lamps count only for the meshes they reach; meshes outside the view are left out whole.
    Found with a profiler and counters written for it. *Would help:* the numbers from
    `scene3d` that 218 asks for.
223. **A flat picture on a thing is hundreds of triangles (isle).** An app's icon on its tile is
    a mosaic of up to 576 squares, since `scene3d` knows colours at corners and no pictures:
    two thirds of the island's triangles were icons. Workaround: squares of one colour are
    joined both ways, and a tile that turns its back leaves its icon out, which takes two
    thirds of them away. *Would help:* a mesh with a picture on it (all four renderers can
    draw triangles from a bitmap). *Done:* `Mesh.picture(image, width, height)`. The icons are
    as sharp as on any home screen now and 18 triangles each; before Android 10, which draws no
    pictures on triangles, they stay mosaics.
224. **No way to open a scroll on one of its rows (settings, SE3).** The ringtone list has a
    hundred sounds on a Pixel and should open on the one set, as Android's does.
    `Window.scrollIntoView` takes an `ElementId`, which a view does not have for a row it
    names with `id("...")`. The workaround is `autoFocus()` on that row: focus scrolls it into
    view, and no ring shows for focus that no key moved. *Would help:* a styling call such as
    `revealOnShow()` (or `scrollIntoView` taking the string id), so that showing a row is not
    borrowed from focus. *Done:* `revealOnShow()`, which the sounds use.
225. **A canvas could not draw a picture (viewer).** The animation viewer plays GIFs at a speed
    of choice and stops them anywhere, zoomed and moved, which `img(animation)` does not do; a
    canvas has the frames (`frame`, `frameAt`) but had no call to draw one. *Done:*
    `PaintScope.image`. Files dropped onto the window come with `onFileDrop`, and
    `onFilesOver` says while they are held over it, for the hint of what letting go does.
    *Would help:* on Android files from the app beside it on a split screen, and in the browser
    those from the desktop.
226. **A model's camera needs the room its animation takes (viewer).** `Model3D.min` and `max`
    are the box of the model as the file has it: a figure that jumps leaves a picture fitted
    to them. *Done:* `ModelPose.bounds`, asked at some moments of the animation once.
227. **`themed` changes the theme but not the colour of the type (W5).** The weather's page puts
    itself in a dark theme over the sky; every text that names no colour kept the window's,
    since a text inherits its colour from the box around it and not from the theme. In light
    mode the days and the values were near black on dark blue, on the phone too, and the
    screenshots only showed the top of the page. The KDoc's sample sets `textColor` beside
    `bg`, which is easy to read past. *Done:* `themed` sets the text
    colour of its box to the theme's, as `surface` does, also where the theme is the one around
    it: a rule that held only in light mode would hide the same mistake again.
228. **A month that shows more than numbers is not a date picker (calendar).** `datePicker` has the
    grid, the week's first day, the keyboard's arrows and the spoken dates, but nothing may stand
    in a day: the calendar's month, with dots and titles, wrote all of it once more, and went
    without the arrows. *Would help:* a `day: Div.(CalendarDate) -> Unit` slot that draws below
    the number, and the picker as wide as its box. *Done:* `datePicker(below = { date -> })`,
    with which the day of an event is chosen knowing what else is on it, and
    `style = { wFull() }`. The month's own page stays the calendar's: it is a `pager`, with
    the numbers of the weeks and the days of the months beside it.
229. **`select` takes a chosen `null` for nothing chosen (calendar).** "Never", "Off" and "No
    notification" are natural as `null` in a model, and the select shows its placeholder for
    them. Workaround: the options by their index. *Would help:* `selected in options` deciding
    what is shown, with the placeholder only for a value that is not among them.
    *Done* that way: `null` can be one of the options.
230. **A segmented button given a height fills only a part of it (calendar).** The segments are as
    high as the theme's `controlHeight` says: with `style = { h(44.px) }`, a finger's size, the
    chosen segment ends above the bar's lower edge and its label sits too high (Isle's seasons
    have it by 2 px). Workaround: a theme rule for `segmented.segment` with the bar's height less
    its border. *Would help:* segments that stretch to the bar. *Done:* they do.
231. **An app that syncs has a life without a window, and nothing in kpui covers it (calendar).**
    One account and one store for the screen, an hourly job, a reminder's receiver and a second
    app in the same process: `Backend.shared`, `OwnCalendars.of(context)`, `Sync.pause()` for
    "nobody looks", a `JobService`, an exact alarm with its fallback, and `goAsync()` around each
    were all written by hand, for Android only. *Would help:* work that a host runs without a
    view (`Kpui.background.every(1.hours, needsNetwork = true) { }`, `Kpui.background.at(time) { }`),
    which Android gives to its scheduler and a desktop runs while the program is open.
232. **`advance` cannot wait for work that is really done elsewhere (calendar).** Files are read on
    `Dispatchers.IO`; a virtual clock has nothing to move there, so a test or a screenshot either
    passes `Dispatchers.Unconfined` into the model or polls with `Thread.sleep` and `advance(0)`
    until the state is there (the notes' test does the same). *Would help:*
    `HeadlessWindow.awaitUntil { model.loaded }`, with a real time limit and what the window
    showed when it ran out. *Done* on the JVM; the PDF viewer's test waits with it.
233. **A test without a window runs entities on two threads, and nothing says so (contacts).**
    `Entity.launch` uses `Kpui.uiDispatcher`, which without a window is Swing's event thread: the
    sync's own round, started by signing in, ran beside the test's calls and changed the same
    lists, and one run in many failed with "Syncing". `Kpui.uiDispatcher = VirtualClock()` before
    the first entity cures it, once somebody knows. *Would help:* a `kpuiTest { clock -> }` in the
    test helpers that sets the clock and puts back what was there, and an entity that says so when
    its state is written from two threads. *Done in part:* `kpuiTest { clock -> }`; nothing says
    yet that two threads write.
234. **A file another app hands over is not a `PickedFile` (viewer).** What the picker answers
    has a name, a size and its bytes; the same file from an "open with" or a share is a bare
    URI, and `ViewerActivity` asks its provider for name and size and opens the stream itself,
    as `PdfActivity` and `LogsActivity` each do too. kpui has just that code, kept to itself
    (`pickedFile` in `AndroidFiles.kt`). *Would help:* it as a public function,
    `intent.pickedFiles(context)`, for `ACTION_VIEW` and the two sends. *Done:*
    `AndroidFiles.received(intent)`, which had the sends, answers for `ACTION_VIEW` too, and the
    viewer uses it. The PDF reader and the logs read parts of a file, which a `PickedFile`
    cannot (133).
235. **A click handler on a box takes everything in it away from a screen reader (launcher).** The
    apps of an open folder were missing in the tree: the page around the folder closes it on a
    tap and the panel swallows taps with `onClick {}`, and each was read as one button, with the
    texts inside as its label and the controls inside gone. The home screen had been bitten by
    the same and got `role(Role.None)`. Looking for it in the tests of all apps found some
    twenty more places: the close button of every editor tab, the switches of the settings and
    of the alarms, the call button beside a contact, the zoom and exposure of the camera, the
    launcher's own dialogs. *Done:* the window reads such controls after the button they are in,
    and the apps gave names to the icon buttons that had none. *Would help:* a check in tests
    that names every button without words. And what lies behind an open folder or a dialog is
    still read: nothing says that a page is covered for now.
235. **A `navHost`'s `back` is not asked on its first screen (W8, W7).** `navHost(nav, back =
    model::back)` reads as if every back went through the model, which closes its search, its
    card and its route before it pops. But the host registers its handler only while
    `nav.canPop`, and rightly so, or Android would never leave the app; so with a route open
    over the map, back closed Maps. The tests called `model.back()` and were content. *Now:* the
    map has an `onBack` of its own while something is open, and the KDoc of `navHost` says so.
    *Would help:* a condition beside the function (`navHost(nav, back = ..., closes = {
    model.somethingOpen })`), and tests that press `window.back()`. *Done:* `takesBack` holds on the
    first screen too: `takesBack = nav.canPop || model.closesOnBack`, as the map says it now.
236. **A swipe built every page again for every frame, and nothing showed it (launcher).** EST felt
    that turning the home screen's pages is a little jerky. The finger's place was a state of
    the view that holds all pages, so each move rendered, laid out and painted every icon of
    every page and the dock (343 KB of garbage a frame at the desk), and letting go changed the
    launcher's model, which rendered everything once more in the first frame of the glide. The
    motion itself was uneven too: the page jumped by the 10 pixels that tell a swipe from a
    tap, a second swipe during the glide jumped to where the first one was going, the glide
    took 280 ms however fast the finger was, and it began with a frame that stood still.
    *Done:* the strip of pages, each page and the dots are views of their own and the page that
    shows an entity of its own, for the home screen and the drawer; a frame of a swipe renders
    one view and allocates 5 KB. The strip is taken hold of where it is and goes on at the
    finger's speed, and a short flick turns the page. *Done since:* what a finger
    lets go of stood still for one frame, since `animate` started from rest; on a `Spring` (199)
    it does not. *Would help:* the inspector could say which views render in every frame of a gesture.
    *Done in part:* `FrameStats.rendered` names the views of each frame to a test.
236. **A view depends on whole entities, which nobody sees (W8).** `var turned by state(false)`
    stood beside `camera` in the maps' model "so that the buttons over the map are not rendered at
    every step of a drag", and the wedge on the phone's dot was a view of its own "so that a phone
    turned in the hand draws this and not the map". Neither did anything: a state property notifies
    its entity, and every view that read anything of the model rendered with every step (four
    views a step instead of one, found by a test that counted them). *Now:* what moves is in small
    entities of its own. *Would help:* reads tracked by property, or a word in the KDoc of `state`
    that a change reaches every reader of the entity, and a way for a test to name the views that
    rendered (`FrameStats` only counts them; the inspector knows). *Done:* the word in the KDoc,
    and `FrameStats.rendered`.
237. **What moved at the desk stood waiting on the phone (launcher).** With 236 done a swipe was
    even, and on the S24 one frame in nine still came late, as before. A trace said why: in 99
    of 100 late frames the main thread slept, 11 of 14 ms, waiting for the system. A page with
    Android widgets has their edges snapped to pixels one by one, so a widget on its way was
    now 1 pixel wider, now narrower; the launcher told Android each new size, two calls that
    wait for an answer for each widget and frame, and Android woke the widget's app for each,
    up to 62 times a second. *Done:* a native view in a `KpuiView` grows by
    that pixel once and keeps it, and a widget hears of its size once that has settled. That uncovered another: after an
    update of the app its own weather widget stayed empty, since Android's one request to draw it
    was lost with the old process, and the many sizes had hidden it. The launcher first had the
    weather drawn once after each update, which was lost in turn when Android stopped the
    launcher a second time; now the view of a widget asks this app to draw it whenever Android
    has nothing for it, the steps' and the calendar's too. *Would help:* nothing at the desk has a widget of
    Android's on it, so a swipe was measured without the one thing that cost. A measurement on a
    phone comes first, not last.
237. **kpui reads QR codes and cannot show one (account).** The camera app knows what a code says; for
    the key of an authenticator app the account page needed the other direction, some 250 lines in
    `QrCode.kt` that have nothing to do with accounts. An invite, a Wi-Fi password or a contact on
    the screen want the same. *Done:* `QrCode.of(text)` and `qrCode(code, label)` in the
    components, up to 2331 bytes, which draws modules on whole device pixels and keeps the white
    edge in dark themes; the account page uses it.
238. **The screen did not know how seldom the island draws (isle).** On a phone a calm island
    draws 30 frames a second, 20 once nobody touches it, but nothing said so to Android, which
    has a view as large as the window refresh at 60 Hz or faster whatever it does. With
    the frames themselves made cheaper, the system's own share (surfaceflinger and the display's
    composer, 13 s of CPU a minute) was larger than the app's main thread. *Done:* `KpuiView`
    asks for the rate `nextFrame(afterMillis)` comes to (Android 15), and the shadows of a
    `scene3d` no longer take a picture off screen as large as the window. *Open:* what a
    phone saves by it is not measured yet; the weather's 24 frames a second are not asked for,
    since they only go evenly into a screen faster than 60 Hz.
239. **What fades away still takes the finger (W8).** The card of a place stays in the tree while
    it fades, and afterwards at an opacity of 0; as soon as the card held a list that scrolls,
    the invisible list would have taken the drags meant for the map under it, and a test that
    asks `shows(...)` still found its words. The view now starts a coroutine that takes the card out
    once its motion is over. *Would help:* an end of `animate` to act on (`onEnd { }`), or
    elements at an opacity of 0 having no hitboxes. *Now:* `if (t == 0f) hidden() else opacity(t)`
    in the block of `animate` does it without a coroutine, and `animate`'s KDoc says so. An
    opacity of 0 keeps its hitbox: something shown only under the pointer needs it. While it
    still fades, `inert(!open)` keeps it from taking the finger.
240. **A home-screen widget made with kpui is a picture, and its rows are written twice (calendar).**
    `renderBitmap` draws the widget, but Android wants every tap and every spoken row as a view
    of its own in a `RemoteViews`. The calendar lays invisible rows over the picture, with the
    heights and margins of the kpui view repeated in four XML files; when one side changes the
    other must follow, and only a finger notices. *Would help:* the picture together with the
    places of its elements (`renderWidget(...)`: the bitmap, and for each element with an `id`, a
    label and an `onClick` its box), from which a host makes the transparent views itself. *Done:*
    `renderWidget` in `dev.kpui.android`, which the calendar's, the steps' and the weather's widgets
    use; their layout files are gone but for the weather's two clocks.
241. **A notification's button reaches only a process that already listens (calendar).** Android
    starts the app for the press of "Done" on a task's reminder, without any activity.
    `Kpui.notifications.respond` keeps a response until somebody asks for its channel, which is right
    for a tap and here means that nothing happens until the app is opened. The handler must be there
    from the process's start; the application is shared with apps that have no calendar, so an empty
    `ContentProvider` (`CalendarStart`) registers it. *Would help:* a handler named in the manifest,
    or a line in the log when a button's response finds nobody.
242. **A field of one line runs pasted lines together (account).** An invite is three lines of text,
    the server's address in the second and the token in the third. Pasted into a `textField` the
    line breaks go with nothing in their place, so the address ends in the next line's first word.
    Workaround: `Invite.read` expects that. *Would help:* a space for each line break, as address
    bars do it, or the pasted text as it was in a hook before the field cleans it.
    *Done:* a space for each break, when pasting and when a keyboard's own clipboard types it.
243. **No popover is a page (launcher).** The launcher's settings are a page over whatever is open,
    which should come and go with motion, keep presses from what is under it and hold menus of its
    own: a modal popover but for its place. `Placement.Bottom` stops 8 px below the window's top,
    and `Placement.Start`, the only one from edge to edge, is meant for a drawer, so it needs the
    window's width given and a motion of its own. *Would help:* a `Placement.Fill`, and a `page`
    beside `sheet` and `drawer` that takes it. *Done,* both; the launcher's settings are one.
244. **`HeadlessWindow.window.semantics()` is a frame behind (steps).** `shows`, `find` and `click`
    paint what is due before they look; the tree of a screen reader is asked from the `Window`
    itself and is the one of the frame before, so a test found "0" after a hundred steps.
    Workaround: a `shows` first. *Would help:* `HeadlessWindow.semantics()` that paints first, and
    `says("1,234 steps")` beside `shows`, which also finds a sentence that wraps. *Done in part:*
    `HeadlessWindow.semantics()`; `semantics().find(...)` finds a text whole.
245. **Bars are drawn by hand each time (steps).** The battery's page, the app usage and now the hours
    and the week are bars with rounded tops, a line for a goal and a label below, once on a
    `canvas` without anything to tap or to read out, once as boxes with a role each. *Done:*
    `barChart(values, labels)` in the components, with a marked bar, a goal line, taps, arrow keys
    and the spoken values; Health's hours and week and the steps' widget use it.
246. **A slider given a height loses its thumb (steps).** The thumb is placed for the height that
    `thumbSize` gives: with `style = { h(44.px) }`, a finger's size, the bar moves to the middle and
    the thumb stays above it, by 8 px here and by 6 on Isle's sliders. Workaround: a larger thumb
    and a margin. *Would help:* the thumb in the middle of whatever height the slider has.
    *Done:* the thumb is placed from the middle.
247. **A layer above shows through from behind (Isle).** The island's windows, the lamp and the
    mill's sails were on a layer over the buildings (see 111), which is right while the camera
    stays in front. Isle's turns: from behind the house its front windows were painted over the
    back wall, the sails over the mill. Workaround: the Blender models leave holes in the walls
    and set frame and glass into them in the wall's plane, and nothing but the lighthouse's beam
    is on a layer of its own. And `castShadow` takes a `Mesh`, not a `Model3D`, so the old
    meshes stayed as the outlines that cast the shadows. *Would help:* `castShadow(model)`, and
    in `layer`'s KDoc that it holds for one side only: a scene that is walked round needs its
    decals in the mesh.
248. **What is dragged to the edge of a list does not scroll it (calendar).** An event carried to the
    evening has to take the hours along while the finger rests near their edge. The gallery's
    selection wrote that loop first (a speed from how near the edge is, a coroutine that scrolls
    every 16 ms and works out anew what is under the finger), the calendar wrote it again.
    *Would help:* the scroller doing it for an `onDrag` inside it, and sending the drag a move
    whenever the content passed under a finger that rests. *Done:* `drag.scrollAtEdges()` on the
    drag's start, and `scrolledY`; the calendar uses it. The gallery still has its loop: its
    selection begins with the long press of a cell, which is gone once it has scrolled out.
249. **A test cannot pick something up (calendar).** `HeadlessWindow.drag` starts at once, which
    scrolls; `onDragAfterLongPress` needs a finger that waits, so the test presses, advances, draws a
    frame, moves and lifts by itself. *Would help:* `drag(..., pressMillis = 600)`. *Done:*
    `drag(..., longPress = true)`.
250. **Nobody says whether a screen reader listens (maps).** The stops of the map are drawn on a
    canvas, and for a screen reader each is an element of its own that draws nothing. The window
    knows whether a host asks for semantics, an app does not, so they are made for everybody and
    left out only while a finger drags the map (15 of them are 38 KB a frame). *Would help:*
    `cx.window.readsAloud`, a state, or semantics for parts of a `canvas`: a rectangle, a label
    and an action, asked for only when somebody listens.
251. **A style rule that makes a search field taller leaves its glass behind (messenger).**
    `searchField` places the glass and the cross by `metrics.controlHeight`, not by the height the
    field gets: 48 px from the rule `searchfield.input` put them 8 px too high. Workaround: the
    height in the theme's metrics, for every control at once. *Would help:* both centred in the
    field, whatever its height. *Done.*
252. **A time that sits beside the last line has no way to be laid out (messenger).** Every
    messenger lets the time share the last line where it fits and take one of its own where it
    does not. Text cannot flow around a box in the corner, so the bubble ends its text with
    no-break spaces as wide as the time and draws the time over them. *Would help:* an
    inline box in a rich text, or a trailing element `text` leaves room for.
253. **The variation selector for an emoji is not heard on the desktop (messenger).** "❤\uFE0F" and
    "☀\uFE0F" ask for the coloured picture, but the text's own font is used where it has the
    character. Inter has both, so a black heart stands in a row of coloured emoji. *Would help:*
    a character followed by U+FE0F going to the emoji font before any other. *Done:* also for the
    native desktop and the browser (`FontSystem.emoji`).
254. **A menu on a message cannot be a popover (messenger).** The bubble stands out of the
    darkened page with something above it and something below it, and all three move together to
    fit the window. A popover hangs on one side of its anchor and knows nothing of a second.
    Workaround: an overlay that keeps the bubble's bounds from the event and places three boxes
    itself. *Would help:* a popover with parts on both sides, or its placement as a function.
255. **The hover colours of a palette do not follow its window colour (messenger).** The suite's
    warm grey page with the standard palette had bluish icon buttons and tabs under the pointer,
    and each component needed a rule of its own. *Would help:* hover and pressed states mixed
    from the text's colour by default, so they fit any page.
256. **A picture's box does not take its height from the picture (notes).** `img(request)` is as
    large as it is told, and what it loads is only known to the loader, so a pasted screenshot
    and a wide photo both get a box 220 px tall, with bare sides beside the tall one. *Would
    help:* a mode in which the box keeps its width and takes the picture's aspect ratio once it
    is loaded, or a request that can say its size before.
257. **A field that takes the focus puts the caret at its end (notes).** A picture pasted into the
    middle of a text cuts it in two, and the part below the picture is a new field: writing
    should go on at its start, `autoFocus()` goes to its end. *Would help:* `autoFocus(caret = 0)`.
258. **A drag around a `pager` never begins on its pages (calendar).** The month is pulled larger by a
    vertical `onDrag` of the page it is on, the day's list below hands over at its top as it should, but a
    finger on the month itself did nothing: the pager takes the press as it goes down, for the way
    to the side, and a press that is taken goes to nobody around it, whichever way it moves. Workaround: the same
    handler on every page of the pager as well. *Done:* the pager is built on
    `onDrag(DragAxis.Horizontal)` and takes only the way to the side; its press is also that of
    what is around it. The month's pages have no handler of their own any more. A zoomed photo
    gives its press to the pager at its edge through the window, not through moves it lets pass.
259. **A box that is wider than its content keeps the height of the narrower one (calendar).** A `dialog` is
    at least 280 wide. With a row in it whose text is `flex1()`, everything in it asked for less, and in
    that width the text had no room at all: the row was measured as high as "Before" with a letter on
    each line, and that height stayed when the box became 280 wide. The dialog had a hand's width of nothing under its
    buttons. Workaround: a width of its own for the dialog. *Would help:* a column without a width
    that measures its children again once `minW` or its widest child has given it one, as CSS does.
260. **A canvas takes `opacity` and does nothing with it (weather).** The radar's bands lie over
    each other and should cover the map as one, so its `canvas` got `opacity(0.7f)`: it compiles,
    since `Canvas` is `Styled`, and paints as before. Only a `div` makes a layer. Workaround: a
    `div` with the opacity around the canvas. *Would help:* the canvas painting into a layer
    itself, or a style that says it is not used here.
261. **`opacity` on a small element costs a layer as large as what clips it (calendar).** The days
    of the months beside the shown one were pale by `opacity(0.55f)`, a dozen cells a month and
    three months in the pager. Android's renderer opens each with `saveLayerAlpha(null, …)`, so
    every cell got a layer of the pager's size, and on the phone the pale days flickered while
    the months were swiped. Workaround: paler colours (`withAlpha`) on the number, the ring and
    the dots, and no layer. *Would help:* a layer no larger than the element's box, and no layer
    at all for an element that paints one thing (a text, an icon, a filled box without children).
262. **A list that is out of the tree for a moment begins at its top again (photos).** The photo
    editor takes the place of the grids while it is open, and afterwards the grid of two
    thousand photos stood at today's. Its `ListHandle` was the view's all the time. Workaround:
    the grids' box stays in the tree, empty and `hidden()`, under the same id, which keeps the
    element state below it, as `navHost` does for its covered screens. *Would help:* a handle
    that keeps where its list was while the list is away, or a way to say "keep this subtree's
    state" without knowing about the hidden box.
263. **A box with a width in pixels does not follow the phone's text size (weather).** With
    Android's font size at "large" the day's name in a column 52 wide broke in two, "To" over
    "day", and at the largest the hours, 60 wide each, ran into each other; nothing in a test or
    a picture shows it, since both run at the normal size. Workaround: the view reads
    `SystemAppearance.fontScale` itself and multiplies its column widths.
    *Would help:* a length that follows the text's scale (`52.sp` beside `52.px`), and one
    picture of each app with large text among the screenshots, so that somebody looks at it.
264. **A text can be cut at its end only (files).** A camera's `20261206_101512.jpg` beside
    `20261206_101530.jpg` in a card 150 wide: `ellipsis()` shows the same `20261206_10…` twice, and
    without it the name broke in the middle of the number. A view cannot ask how wide a text is
    while it renders, so it cannot cut by itself where the name stops fitting. Workaround:
    `shortName` cuts the middle by a count of letters that fits the card's width in most fonts,
    and keeps `ellipsis()` for the rest. *Would help:* `ellipsis(keepEnd = n)` or
    `ellipsisMiddle()` on a single-line text, which the layout cuts by measured width.
265. **A search field's glass stands by the theme's control height (files, notes).**
    `searchField(...)` places its glass and its clear button for a field as high as
    `metrics.controlHeight`; the apps' search pills are 44 high, so a plain `h(44.px)` in `field`
    left both too high up. Workaround: `searchPill` in `Common.kt` wraps the field in a theme
    with that height. *Would help:* a `height` parameter, or the glass centred in whatever
    height the field's block gives.
266. **A list with top padding leaves that padding empty when scrolled back (every app's top).**
    With the content running on under the bar, each list got `pt(room)`. Scrolled down and back a
    little, the rows that belonged in the padding were missing: `list` built only the rows from
    its anchor on and two above, so a gap the size of the bar opened under it. *Done:* `list`
    now builds the rows that fill its top padding too (`WindowTest`,
    `aListScrolledUpIntoItsPaddingHasItsRowsThereToo`).
267. **Every app wrote its own top (all apps).** Weather reached behind the status bar with
    `mt(-statusBar)`, laid a gradient over it and floated its buttons; doing that 18 times means
    18 ways to get the status bar's height, the bar's height and the hit order wrong. *Done:*
    `underTop(bar = { }) { room -> }` in kpui-components, with `topShade` for a bar over a picture.
    A screen still has to pass `room` to its list as padding and as `scrollPadding`, and an
    "allow" page or a notice above the list has to know it too (`accessGate(top = room)`).
    *Would help:* a list that takes the room from the `underTop` around it by itself.
268. **The bar of an `underTop` came last for the keyboard (launcher settings, all apps).** It is
    painted over the content, so it comes after it in the tree, and Tab and the first focus of a
    popover go by the tree: "Name and icon" opened with its text field focused, which brings a
    phone's keyboard up, and Tab reached "Back" after everything else. `autoFocus()` on the back
    button is no way out: it shows the focus ring to a finger too. *Done:*
    `focusBeforeSiblings()` in kpui-core, which `underTop` gives its bar.
269. **A glow at a page's head and the shade over it (Chat, Phone).** The shade is the page's
    colour and not seen at rest, except over a `headGlow`, whose light it cut off under the bar.
    *Done:* `shadeOnceScrolled` in `Common.kt` lets the shade come with the first 16 pixels of
    scrolling on such pages.

270. **No picture request for bytes in memory (installer).** The installer gets each app's icon as
    the PNG's bytes from the repository's index. `img(Image)` wants it decoded, and a view that
    calls `decodeImage` in `render` decodes every icon again whenever a row changes, which an
    install does many times a second while its bar moves. `ImageRequest` has a file
    (`FileImage`) and a `content://` URI on Android, but nothing for bytes. Workaround: the view
    keeps a map of decoded icons by package. *Would help:* a `BytesImage(key, bytes)` request,
    which `Kpui.images` would keep and drop like the others.
271. **A second padding takes the first one's place (clock).** The world clock's large time without a
    city was `div { pt(room); here() }`, and `here` began with `pt(8.px)`: the room for the title was
    gone without a word, and the time lay under the title and the status bar. Nothing says that a
    padding was set twice. *Done here:* a box of its own, with a test. *Would help:* a styling
    function that adds to a padding, or a mark in the inspector for a value set twice.
272. **A title over the content could not go with it (all apps).** The app's name lies in the bar,
    over the list, and was to scroll away with it. Putting it into the list instead means another
    way for a column, a `list`, a grid and a page of an own view, and passing the scroll offset
    into 18 bars means a `ScrollHandle` in each. *Done:* `scrollAway()` in kpui-core asks for the
    scroll container under it when it is painted, also one in a view inside the page, whose
    scrolling alone did not paint the page around it.
273. **No public way to measure a contrast (skins).** The validator of skins has to know whether text
    can be read on its ground. kpui has `Color.luminance()`, but it is internal. *Done:* `contrast(a, b)` is
    public in `kpui-skin`, which still works the luminance out of `tone` again.
274. **Escape goes to the page under a sheet (calculator).** With nothing focusable in a `sheet`, the
    focus stays on the page, whose `onKeyDown` gets Escape first: it cleared the calculation and left
    the sheet open. *Done here:* the sheet's items are focusable and the page asks whether the sheet is
    open first. *Would help:* an open modal popover takes Escape before the page under it.
275. **A screen reader looked for a sheet's items where they had been on the way in (every sheet).**
    The semantics are built again only when a view was marked as changed, and a sheet that slides in
    moves its elements without that. With a screen reader on, the tree of an early frame stayed: on a
    phone the lower cards of the calculator's skins had no place at all, so a finger could not find
    them. *Done:* a popover that slides counts as a change in each of its frames
    (`SheetSemanticsTest`).
276. **Back leaves an app whose search has words in it (files, notes, contacts, messages, settings).**
    `searchField` empties itself on Escape, but the system's back goes past it: on an app's first page
    `navHost` takes none, so back closed the app instead of the search. *Done here:* `searchPill` in
    `Common.kt` has an `onBack` while words are in the field. *Would help:* `searchField` doing so
    itself, with a parameter for a page that is open only to search.
277. **What a `listItem` does not do for a page full of rows (settings, files, clock, phone, calendar, chat).**
    Their rows are list items now, which Tab reaches. What had to be worked around or kept by hand:
    - *One of a few:* there is a `switchItem` and no such row for a radio button. With `onClick` Tab stops
      twice, at the row and at the button in it. *Done here:* `choiceItem` in `Common.kt`. *Would help:*
      a `radioItem` beside `switchItem`.
    - A `switchItem`'s switch is called "switch" in every row, so a page's tests cannot name one.
      *Done here:* `toggleItem`. *Would help:* an id, or the row's own with something added.
    - `onClick` is handed no `ClickEvent`, whose window the clipboard and a file dialog need. *Done here:* an
      empty one, and the real one in `style`.
    - The title is one line and the detail wraps, always. A row whose first line may wrap (the launcher's
      accessibility note) or whose second must not (a file, a contact, a conversation) stays a `div`.
    - Neither line has a style of its own: a mark after a name (a contact's star), a second line in
      another colour (an access that is always allowed, a late task) or struck through needs a theme
      around the row or a row by hand. *Would help:* `titleStyle` and `detailStyle`, or a slot for the lines.
    - `icon` is always grey: a row that deletes has to bring its red one in `start`.
    - Nothing goes under the two lines: a storage's bar and a slider need their own row.
    - A rule for `listitem` is not told whether the row takes a click. `withAppRows` looks for the hand.
278. **A radio button or a check box that has the focus does not say so.** Its small box takes the focus and is no
    node of its own, so no node of `semantics()` is `focused`: a screen reader is not told where the
    keyboard is, and a test has to find it by where it lies (`RowsReachTest`). *Would help:* the row of
    the component reporting the focus of its box.
279. **`flexNone()` after `flex1()` leaves a box without a height (every empty list with more under it).** `flex1()`
    starts from a size of zero and `flexNone()` takes back growing and shrinking, not that zero, though it
    says "keeps the element at its own size". The note "No places yet" had no height of its own, and the
    card after it was drawn over its second line; the files, the blocked numbers of the phone and of the
    messages had the same box. *Done here:* `emptyPage(fills = false)`. *Would help:* a `flexNone()` that
    sets the basis back too, as CSS's `flex: none` does.
