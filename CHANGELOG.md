# Changelog

What changed in each release of the libraries on Maven Central (`io.github.est2374:kpui-*`).
Changes to the public API are listed here; the `api/` dumps of each module say exactly what the
API is (docs/STABILITY.md). Unreleased changes collect at the top until the next release.

## Unreleased

- `kpui-core`: a picture whose `ImageRequest.load` ends in a timeout counts as one that cannot be read
  and makes room for the next. Four of them stopped `Kpui.images` for good.
- `kpui-core`: `Entity.own` forgets a subscription once the one it returned is cancelled, so an
  entity that watches one thing after another no longer holds on to all of them. Cancel the
  returned one, not the one passed in.
- `kpui-core`: the first read of a `saved` property reads the store and runs `decode` without
  holding up the windows of other threads.
- `kpui-core`, Android: a `KpuiView` in a layout with an `android:theme` shades the signs in the
  system's bars and removes the scrim behind the buttons, as one directly in the activity does.
- `kpui-core`, desktop: the arrows of the number pad work with NumLock off on Linux, and Ctrl
  with `[`, `]` or `\` reaches key handlers.
- `kpui-native`: the number pad's keys reach key handlers: its digits and signs, and with NumLock
  off its arrows, Home, End and Delete.
- `kpui-core`: a `uniformList` or a `list` taller than 16 million pixels (700,000 lines of 24) scrolls
  as smoothly as a short one, ten million rows down too. The small steps of a finger, a touchpad or
  the end of a fling were rounded away there, rows stood unevenly, and `scrollToItem` missed by some
  pixels. `ScrollHandle.scrollY` stays a `Float` and says such a place only roughly; `ListHandle`
  names the item.
- `kpui-core`: `Div.onPinch` calls the handler of the element as it is shown now, as a drag does. A
  view that rendered during a pinch went on getting the steps in the handler, and with the
  bounds, of the frame the pinch began in, so a zoom written as `zoom = shown * event.scale` did
  not add up.
- `kpui-components`: `edgeSwipe` opens its drawer also on a page that changes while the finger moves.
- `kpui-components`: a `tab` can be reached with the keyboard, as its documentation said: Tab stops
  at every tab of a `tabBar`, Left, Right, Home and End move the focus among them, and Enter or
  Space selects. The focused tab has the focus ring's colour behind it.
- `kpui-core`: a right click on selected text keeps the selection, so that a context menu's Copy has
  something to copy, in `textInput`, `readOnlyText` and the fields made of them; beside the selection
  it puts the caret there. A press of the right or the middle button no longer stops a `pager`, a
  `wheel` or a `zoomPan` on its way.
- `kpui-components`: only the left button moves a `slider` or the hand of a `timePicker`, and only it
  folds or opens a row of a `tree`. A right click moved the slider without `onChangeEnd`.
- `kpui-core`: `Window.maxFrameRate` is the most frames a second a window draws while something in
  it keeps moving, for apps that spare the battery; 0, the default, draws as many as the screen
  shows. The first frame after a pause and the frame after a key, typed text or a click are never
  held back. The desktop's windows follow it (JVM and Kotlin/Native); a host of its own asks
  `Window.frameWaitNanos()` before it draws (`@ExperimentalKpuiApi`).
- `kpui-web`: `BrowserStorage.keepSecrets(app)` gives a page a place for `Kpui.secrets`,
  `BrowserSecrets`: each value encrypted under a WebCrypto key that the browser hands out to no
  script, key and values in the site's IndexedDB. For pages that serve no scripts but their own.
- `kpui-core`: `movableId(key)` gives an element an identity in its whole view instead of among its
  siblings. Put into another container it is still the same element: its scroll position, caret and
  focus go along, and those of everything in it.
- `kpui-core` (desktop): a window's first picture comes sooner. `application` begins to load Skia, the
  system's fonts and the shaper on a thread of its own while AWT starts, and a font family is asked
  of the font manager once, not once for each weight of each text: on a desktop with two thousand
  fonts the first frame spent 40 ms there. No API changed.
- `kpui-components`: `listItem(title, detail, icon, onClick) { }` is a row of a list or of a settings
  page, `switchItem(title, checked) { }` one that turns something on and off with a click anywhere on
  it, and `listGroup(title) { }` puts rows together. `swipeActions(start, end) { }` is a row that a
  finger pushes aside for one of two `SwipeAction`s, with their colour, icon and name behind it. New
  style rules `listitem`, `listitem.selected`, `listitem.title`, `listitem.detail`, `listgroup`,
  `listgroup.title`, `swipeactions` and `swipeaction`.
- `kpui-core`, Android: of what another app shares, `AndroidFiles.received(intent)` answers with
  `content` addresses only, and with none of the app's own providers: those are read with the app's
  own rights, whoever names them. Files an app is opened with (`ACTION_VIEW`) come as before.
- `kpui-core`: `swipeRow(start, end) { }` is the gesture under it, with a `SwipeSide` behind either
  side: the row follows the finger, leaves when it is let go of far enough or flicked, and its
  place closes before the action runs.
- `kpui-core`: an animated WebP with a chunk that says it is larger than the file is refused when it
  is read, or ends there if it has whole frames before it; a later frame that says so of its picture
  is left out. Such a file could throw an index error while it was painted.
- `kpui-core`: a Lottie keyframe whose value is an empty list counts as one without a value. The
  file was read and then threw an index error when it was painted.
- `kpui-core`: a glTF file is refused if its meshes, morph targets and animations would take far more
  numbers than it has data for. Where an accessor lies is looked at before its memory is taken, and
  zeros without data and data that many parts share are counted for the whole file.
- `kpui-core`, native desktop and browser: a JPEG or a WebP of more than 67 million pixels (8192 by
  8192) is refused with an `IllegalArgumentException`, however large its file is. The limit followed
  the file's size alone, and half a megabyte could ask for gigabytes. Skia and Android read their
  pictures themselves and have limits of their own.
- `kpui-web`: the one colour that a grey or an RGB PNG names as transparent (`tRNS`) is clear, as on
  every other platform. A PNG of more than 67 million pixels is no picture, and one whose rows are
  more bits than an `Int` counts no longer throws an index error.
- `kpui-native`: `decodePng` refuses a PNG of more than 67 million pixels, and `readPng` gives `null`
  for one: its number of pixels could be more than an `Int` counts.
- `kpui-components`: `navigationRail(expanded, onExpandedChange, header) { }` switches an app's main
  pages at the side of a wide or low window, with the same `navigationItem`s as a `navigationBar`:
  80 pixels wide with the labels under the icons, or expanded with them beside, gliding between the
  two. `navigationDrawer(open, onClose) { }` shows them in a `drawer` that closes when one is chosen.
  `navigationHeading` names a group of them, `navigationAction` is the rail's main button, and
  `navigationItem` takes a number, `badge`. New style rules `navigationrail`, `navigationdrawer`,
  `navigationheading` and `navigationaction`; new icon `Icons.Menu`.
- `kpui-core`: `VirtualClock.awaitBackground`, and with it `settle()`, waits for up to two seconds
  instead of 0.2 for a coroutine whose thread is held up while it hands a result back. On a busy
  machine a test could go on before that and fail now and then.
- `kpui-core`: `fadeFoot(height)` on a scroll container or a list lets what goes on below its foot
  fade out into the colour behind it instead of being cut at an edge: for a page above a bar that
  stays, tabs or the field for a message. The fade shrinks away as the content comes to its end,
  and what is revealed (a caret, a focused control) stays above it.
- `kpui-core`, Android: a `KpuiView` that is in no activity, a keyboard's or an overlay's, goes on
  showing what changes when the last activity of its process is closed. Phones with One UI 9 run no
  animation callbacks from then on, and its frames waited for one.
- `kpui-components`: `underTop(height, shade, bar) { room -> }` is a screen whose content runs on
  under its top bar and the phone's status bar instead of ending below them. The bar has no
  ground: its buttons and a search field float over the content, cut in the theme's corner style,
  the app's name goes up with the content, and the title of a page behind the first one stays in
  one pill with the way back. A `topBar` in it does so by itself, a bar built by hand uses
  `topTitle`, `topHeading { }` and `topActions { }`, and `floatingEdge()` is the edge of what
  floats. `Div.scrollAway()` lets any element that is laid over a scrolling content go with it
  like that title. The content's scroll container leaves `room` at its top. Only behind the status
  bar lies a shade of the page's colour; `topShade(color)` is that shade alone, for a bar placed
  over a picture or a map.
- `kpui-components`: a `topHeading { }` gives the text in it the size and the weight a `topBar` gives
  its title there, 20 px in medium weight, so that a bar built by hand looks the same without saying
  so. A second line in it takes a size and a weight of its own, and the style rule
  `undertop.heading` changes both.
- `kpui-core`: a screen reader finds what is in a sheet where it came to rest. The bounds it was
  told stayed those of a frame on the way in, and what was below the window's edge then had none.
- `kpui-core`: `Div.focusBeforeSiblings()` puts what is in an element before what is in the ones
  beside it for Tab and for the focus of a popover that opens, whatever order they are painted in:
  for a bar that floats over the content it heads. `underTop` gives it to its bar.
- `kpui-core`: a `list` or a `uniformList` with padding at its top builds the rows that are
  scrolled up into it, not only the few above its first row: under a bar that floats over the list
  they are seen.
- `kpui-core`: `floating { }` adds a box that floats over the window in what the system's bars,
  the on-screen keyboard and the bars along its edges leave, placed there by its own insets
  (`left(16.px); right(16.px); bottom(16.px)`). A bar says `Div.keepClear()` to be one of them; an
  element wider than tall counts for the top or the foot, a taller one for a side. It is a popover
  that is always open, with the new `Placement.Floating`: painted above the tree and below the
  other popovers, it takes no focus, holds no Tab and does not count for `Window.hasOpenPopover`.
- `kpui-components`: the floating `snackbar` floats in that room: above a `navigationBar`, a
  screen's own bar that keeps clear and the keyboard, without a number for their height, where it
  floated in the nearest positioned box before. It comes in and goes out with the new
  `Motion.floating` instead of only fading in. `navigationBar` and `topBar` keep clear.
  A caller that moved it by a bar's height, `bottom(64.px)`, drops that number.
- `kpui-core`: what scrolls on behind the system's three buttons fades out sooner and wholly: from
  16 pixels above the bar to the page's colour alone where the buttons' signs begin. The fade
  began at the bar and never closed, so half-cut lines stood right at the buttons and a ghost of
  the content behind their signs (seen on a Galaxy S24 Ultra).
- `kpui-core`, `kpui-native`: `Kpui.notifications` are shown on a Linux desktop, over D-Bus by
  whatever shows notifications there, once the program has said who it is:
  `DesktopNotifications.install("my-app", "My App")` on the JVM, `NativeNotifications.install` in a
  native program. Clicks and buttons come back to `onResponse`, a conversation shows its messages and
  its picture, a reply has a field where the desktop offers one. `FreedesktopNotifications` is the host
  (experimental); `host(...)` beside `install` makes one for a program that speaks for several apps.
- `kpui-native`, Linux: a `SessionLock` gives a screen that was unplugged and came back at once a
  window again. The compositor kept such a screen covered, but blank, with no field for the password.
- `kpui-native`: a program started with `KPUI_FRAME_LOG=<file>` writes down when each of its
  windows was asked for a frame and when it drew one, to tell afterwards why a picture stood still.
- `kpui-core` (desktop), `kpui-native`: a drawing that moves by itself (`nextFrame` with a time,
  a `scene3d`, a Lottie file) no longer stands still now and then until something else brings a
  frame. A frame that came for something else just before the time the window had asked for made
  the host drop the time asked for next.
- `kpui-native`: a program goes on working while its window cannot be seen. On Wayland an animated
  window on another workspace, below another one or on a screen that is off stopped the whole UI
  thread until it was seen again, timers and network answers included. Its frames now wait for the
  compositor to ask for them, and nothing else does.
- `kpui-native`: a focused field tells the on-screen keyboard what kind of text it takes, as on
  Android: a password is hidden and sensitive (no suggestions, nothing learnt), a text area
  capitalises sentences and breaks lines, code is neither corrected nor capitalised. SDL passes it
  to Wayland's text-input-v3, where squeekboard and Maliit read it.
- `kpui-native`: on Linux machines without a usable Vulkan windows are drawn with OpenGL ES 3.0
  instead of on the CPU, among them phones whose drivers wgpu cannot use. `KPUI_RENDERER=gles`
  asks for it.
- `kpui-native`: a program on a machine with neither Vulkan nor OpenGL ES 3.0 draws on the CPU, as
  it was meant to; wgpu ended it before its first window.
- `kpui-native`: `SystemAppearance.safeArea` keeps a window clear of the display's notch or camera
  hole on Linux phones whose compositor tells of them (`xx-cutouts-v1`, which Phosh's phoc has).
  The on-screen keyboard is not in it: the compositor makes the window smaller for that.
- `kpui-gpu`: `GlRenderer` draws a `GpuFrame` with OpenGL ES 3.0 or WebGL 2 through a `GlDevice`,
  which gives it the API's calls; `GlslShaders`, its shaders, moved here from `kpui-web`.
- `kpui-native`: `Window.performHaptic` is felt on Linux phones with feedbackd (Phosh and others),
  as strong as the phone's theme has it and not at all where the user turned it off. On a desktop
  nothing happens, as before.
- `kpui-native`: native programs open their windows through Wayland where there is one, also
  where XWayland runs beside it. SDL 3.4 took X11 there when the compositor lacked fifo-v1 (Sway,
  labwc, Wayfire, Phosh), so text fields could tell an on-screen keyboard nothing. `SDL_VIDEO_DRIVER`
  in the environment still decides.
- `kpui-components`: the dark theme's `track` is `#4A4E58` instead of `#34373F`. It was nearly the
  grey of `border` (1.1:1 between them), so a switch that is off, the rest of a slider and an empty
  progress bar looked like outlines. It now stands out from a surface at 1.8:1, a hairline at 1.4:1.
  The light theme is unchanged.
- `kpui-core`: `standingSheet(stops, stop, onStopChange) { }` is a sheet that stays open at the foot
  of the box it is in and leaves the rest of it usable, as a map's list of routes or a player's
  "now playing": no scrim, no focus of its own. It rests at one of its stops (`72.px` of it,
  `50.percent` of its height), follows a finger from one to the next and reports where it was let
  go; with `onDismiss` it is thrown down out of the box, and `open = false` lets it leave. A list
  in it scrolls once the sheet is all the way up.
- `kpui-native`: native programs keep their settings and secrets. `NativeStorage.install("my-app")`
  at the start puts `Kpui.settings` into `~/.config/my-app/` (`%APPDATA%` on Windows) and, on
  Linux, `Kpui.secrets` into the user's keyring through `secret-tool`. Folder, files and keyring
  entries are those of `DesktopStorage.install` on the JVM, so a program built both ways under one
  name shares them. Until now a native program forgot its settings when it ended and had no place
  for secrets. New, experimental: `FileSettingsHost` and `SecretServiceSecrets` in
  `dev.kpui.native`.
- `kpui-native`: a window under Wayland or X11 on a machine without Vulkan no longer ends the
  program. wgpu found an OpenGL adapter there that could not draw into the window, and setting up
  the surface aborted. The first window now opens the device for its own display and with its
  surface, so such a machine draws with OpenGL. Where no adapter can show anything in the window,
  or its driver has no storage buffers for vertex shaders (OpenGL ES before 3.1, Arm's driver for
  Mali), the window is drawn on the CPU and a line says why. `WgpuContext.open()` returns `null`
  for an adapter that gives no device instead of throwing.
- `kpui-wgpu`: `KPUI_RENDERER=gpu` on a Linux machine without Vulkan no longer ends the JVM when
  the window appears; the window is drawn with Skia and a line says why.
- `kpui-core`: a hidden element no longer keeps the views that were inside it. A view in a `hidden()`
  element that is built again under another `id` left its element state behind, and that state held
  the view's old elements for as long as the hidden element lived. A launcher with a closed drawer
  grew by a copy of the drawer's pages with every return to the home screen, until Android ended it
  for lack of memory after two days.
- `kpui-core`: a `pager` takes only a drag to the side. A drag up or down that begins on one of
  its pages now goes to what is around the pager, a sheet or a box with a vertical `onDrag`, which
  heard nothing of it before; a press on a page also reaches an `onMouseDown` around the pager.
  The pages no longer move before the press is a drag (8 px with a finger), and they leave that
  way out instead of following from the first pixel. A `zoomPan` that is zoomed takes its press:
  no drag around it begins on it until the picture's edge gives the press to the pager.
- `kpui-core`: pictures can be pasted. `TextInput.onPastePicture { event -> }` gets a picture from
  the clipboard (Ctrl+V or the "Paste" of a finger's toolbar) and, on Android, one from the
  keyboard's own clipboard, as a `PickedFile` with the text and the selection it was pasted at. On
  the desktop a copied picture file counts too. `Window.clipboardHasPicture` and
  `clipboardPicture()` are for a paste button of the app's own. A host of your own can override
  `WindowHost.clipboardHasPicture` and `clipboardPicture()`; without them it pastes text, as before.
- `kpui-core` on the desktop with the JVM: a notch of the mouse wheel scrolls its way over the next
  frames, in about a seventh of a second, instead of jumping there. A touchpad on Linux, which AWT
  only tells in whole notches, moves the page smoothly this way. A handler (`onScrollWheel`) still gets
  the whole distance at once.
- `kpui-components`: a finger that scrolls a page and happens to start on a `slider` leaves its
  value as it is. The slider took the value under the finger as soon as it came down. It now
  waits until the finger moves to the side or lifts without having moved; the mouse still picks
  where it is pressed.
  The new `onChangeEnd` of a slider is called once the pointer lets go or a key was pressed. An
  element around the slider no longer hears `onMouseUp` after a finger's drag; use this instead.
- `kpui-components`: the hand of `timePicker`'s dial follows a finger on a page that scrolls. A
  drag that began up or down changed the time once and then scrolled the page instead.
- `kpui-core`: `MouseEvent.isDragging` is `true` as well for the release of a press that moved too
  far to be a tap, so an `onMouseUp` can tell the two apart without keeping where it began.
- `kpui-core` on the desktop: `ApplicationScope.keepRunning()` keeps a program running without a
  window, until the subscription it returns is cancelled. A messenger can tell of new messages with
  its window closed, and open one again.
- `kpui-web`: `BrowserWindow.addPlatformView(key, element)` shows an element of the page, such as a
  `<video>`, where the UI has a `platformView(key)`. It lies behind the canvas, so kpui's own
  elements show over it. So far a page showed only what the view paints itself.
- `kpui-gpu`: `SceneBatcher.isBehind` and `GpuFrame.DRAW_HOLES`, the holes in the picture that this
  needs. A renderer that never sets the first gets none of the second.
- `kpui-web`: `Window.pickFiles` opens the browser's file picker and `Window.shareFiles` its share
  sheet, or downloads the files where the browser shares none of that kind. So far both did
  nothing in a page.
- `kpui-core`, `kpui-web`: files dropped onto a page reach `Div.onFileDrop { }`. The new
  `FileDropEvent.files` has them to be read, on the desktop as well; `paths` stays empty in a
  browser, which tells none. So far the browser left the page and showed the file. In a test,
  `Window.dropFiles("id", files = listOf(...))` drops as a browser does.
- `kpui-core` on Android: the signs of the status bar and of the three buttons follow pictures,
  maps, videos and 3D scenes that come to lie behind them, not only colours and gradients: white
  over a dark photo, dark over a bright one, while it is swiped or panned. The host looks at the
  pixels there, a few times a second while they change and not at all while nothing moves. A page
  says its theme with the new `reportPageBehindBars(dark, color)`, as `surface { }` does; a view
  that calls `reportContentBehindBars` keeps the last word, as before.
- `kpui-core` on Android: `KpuiView.onStatusBarGround` (experimental) hears the colour that the
  activity in front shows behind the status bar, whenever it changes, for a status bar of one's own
  that is to look like the app below it. kpui's own status bar uses it: over the weather at night
  it is as dark blue as the sky, where it had the theme's grey over every app.
- `kpui-components`: a `datePicker` that keeps `part` and `onPartChange` in state goes to a day far
  away in a few taps: its head is a button to the year's months, and to twelve years at a time.
  Style rules `datepicker.title`, `datepicker.month` and `datepicker.year`.
- `kpui-core`: `renderWidget(context, size, open, tap) { dark -> view }` (`dev.kpui.android`) makes the
  `RemoteViews` of an Android home-screen widget from a kpui view: its picture for the light and the
  dark theme, a tap on every element with an `id` and an `onClick`, and what a screen reader says.
  `widgetSize(options)` is the size the home screen gives it, `@layout/kpui_widget` an empty one for
  the provider's `initialLayout`.
- `kpui-core` on Android: a 3D scene in which something without a picture is drawn after
  something with one, such as a glTF model of which only some parts have a texture, no longer
  ends the app.
- `kpui-core`: `mesh(..., tint = )` in a 3D scene multiplies the mesh's colours, or its picture's,
  by a colour as it is drawn: `Color.White.withAlpha(0.5f)` fades it to half. So far a mesh that
  faded needed a copy for every step.
- `kpui-core`: `Mesh.picture(image, width, height)`, an image on a flat rectangle in a 3D scene: a
  sign, an icon, a photo in its frame. It takes the scene's light and shows what is behind it
  where it is clear. Before Android 10 it shows one colour instead.
- `kpui-core`: `Image.mainColor`, the colour a picture is remembered by, for a light behind a
  portrait or the background of a page that a cover heads. `null` for a picture of greys.
- `kpui-web`: on a phone, closing the keyboard or pressing its Done leaves the text field, and a
  tap elsewhere no longer opens the keyboard again.
- `kpui-core`: a text field left with `Window.blur()` or a `FocusHandle` stays left when its handle
  for a finger or its toolbar closes.
- `kpui-core`: pictures shown together that take more than `Kpui.images.maxBytes` no longer drive
  each other out. A zoomed photo flickered between sharp and blurred for as long as it was zoomed.
- `kpui-core` on Android: a permission whose question the user closed without an answer (back, or
  a tap beside it) is `Denied`, not `DeniedForGood`: the app may ask again. So far it sent the
  user to the settings instead.
- `kpui-core`: `drag.scrollAtEdges()` on the start of an `onDrag` or `onDragAfterLongPress` scrolls the
  list around while something is held near its edge; `DragEvent.scrolledX` and `scrolledY` say how far.
- `kpui-core`: a character followed by U+FE0F ("❤️", "☀️", "1️⃣") is drawn in colour on the desktop
  and in the browser too, where the text's own font has a black sign for it. A `FontSystem` of
  your own says where such a picture comes from with `emoji`.
- `kpui-components`: `navHost(takesBack = ...)` decides on the first screen as well, so that back
  closes a search or a card that is open over it before it leaves the app. It is `nav.canPop` unless
  given; whoever passed a condition of their own adds that to it.
- `kpui-components`: a `searchField` keeps its glass and its clear button in the middle at any height.
- `kpui-core` for tests: `HeadlessWindow.drag(..., longPress = true)` picks up what waits for a long press.
- `kpui-core`: the layer styles of a Lottie are drawn (roadmap K17): Drop Shadow, Inner Shadow,
  Outer Glow, Inner Glow, Color Overlay and Stroke, on shapes, images, text and compositions. Such
  a layer was drawn without them.
- `kpui-core`: `Camera.framing(center, radius, width, height, into, yaw, pitch, fieldOfView)`
  makes a 3D camera from what it should show, a ball of the scene that fills the canvas or a
  part of it, and `Camera.pixelsPerUnit(distance, height)` tells how many pixels a unit of the
  scene takes at a distance.
- `kpui-core`: `opacity(...)` and `rotate(...)` work on a `text`, an `img`, an `icon` and a
  `canvas`. They compiled there and did nothing: only a `div` faded and turned. Each paints
  into a layer now, as a `div` does, turned around the middle of its box; text or an icon that
  is only meant fainter is cheaper with a colour that has the alpha.
- `kpui-core`: a glTF model's vertices hang on all the bones the file lists for them, up to 32,
  and no longer on the first four alone.
- `kpui-core`: 3D lamps with a cone. `SpotLight(position, target, color, range, angle, softness)`
  goes into `Lighting.points` like the `PointLight` it extends, which is an open class now; the
  spots of a glTF file are ones, where they shone to all sides before.
- `kpui-core`: a glTF model brings its cameras and lights (roadmap K17). `Model3D.cameras` has the
  cameras of the file, `ModelPose.camera(camera)` what one sees, also while an animation moves
  it; `ModelPose.lighting(base)` lights a scene with the file's suns and lamps
  (`KHR_lights_punctual`) where `Model3D.hasLights`. The animation viewer has buttons for both.
- `kpui-core`: a `scene3d` in a page that scrolls keeps what it worked out. The size a `canvas`
  draws on (`PaintScope.width`, `height`) differed in its last digits from one place of the page to
  the next, which made it another canvas for the scene and had all of it projected and sorted
  again; and Android was handed all of its triangles in every frame, also in those in which the
  scene did not move. Nothing to do for an app.
- `kpui-core` on Android 12 and later: a page that scrolls is no longer recorded anew in every
  frame. Stretches of it that are what they were but for their place, its cards with their text and
  shadows, are recorded once and moved. Nothing to do for an app; what an app draws in a `canvas`
  that changes is drawn as before.
- `kpui-core`: a `scene3d` in which much goes by costs less: the triangles are sorted in two passes
  instead of three, what stands still between two things that move is not written again, and with
  `smoothEdges` upright and level edges of what is four pixels or more further in every frame go
  without their soft band, which nobody sees there. A frame of the weather's train takes 0.6 ms
  of 3D instead of 0.9 on a desktop JVM.
- `kpui-core`: a `ModelPose` of which nothing moved by a quarter of a pixel since it was last
  worked out is drawn as it was, so somebody who breathes or reads in a `scene3d` costs next to
  nothing in most frames; and what rests between its movements no longer has the scene around it
  sorted anew. The 3D of the weather's bedroom takes 0.03 ms a frame instead of 0.19 on a desktop
  JVM, on average, that of its living room half.
- `kpui-core`: what stands still before and behind the moving part of a `scene3d` is no longer
  written again in every frame, and Android records it once instead of taking it in anew. The
  picture is the same; the 3D of the weather's rooms takes half the time on a desktop JVM. A
  renderer of your own can make use of it too: `SceneVisitor.triangles` comes with an `edition`,
  which says that the same arrays hold what they did.
- `kpui-gpu`: a path with a gradient or a clip (a Lottie's layers) costs the processor less in every
  frame it changes. Of a shape wider than the clip it is seen through only what the clip's shapes
  can show is worked on and kept in the atlas, colours that run straight down or straight across a
  shape are looked up once for a row or a column, and the colours of a gradient are not laid out
  again while they are the same. The pixels are the same as before.
- `kpui-components`: a `switch` that a style rule or its own style makes larger slides its thumb to
  the end of the track. It always moved by 16 px, so in kpui Chat, whose switches are 48 px wide, the
  thumb of one that is on stood 6 px from the right end instead of 2.
- `kpui-core`: `zoomPan` zooms with a mouse and a touchpad. Ctrl and the wheel zoom about the
  pointer, a notch a quarter more or a fifth less; a touchpad's pinch does where the platform
  sends it as the wheel with Ctrl (a browser); a double click does what a double tap does.
  Zoomed, the wheel alone moves the content, and what it cannot move goes on to what is around.
  Until now only two fingers and a double tap zoomed, so on a computer nothing did.
- `kpui-core` on Android: an activity that is closed gives its memory back. Its window stayed in
  kpui's list of open windows until the process ended, and the activity, its views, models and
  pictures with it. `KpuiView` lets go of all of that when it leaves its window and takes it up
  again if it comes back, and the view `setKpuiContent { }` made is released with its activity
  (not when the activity is only made anew, for a rotation), which ends its coroutines and
  subscriptions.
- `kpui-core`: a frame allocates less, a fifth less where a list or a page of text scrolls
  (docs/PERFORMANCE.md). A text is laid out once instead of twice where it gets the room it
  asked for, which is most texts; `list` and `uniformList` keep the boxes that stand for the
  rows out of sight; a pointer resting over the window costs a frame nothing; the desktop's
  renderer shares the corners of boxes that have the same. Nothing looks or behaves differently.
- `kpui-core`: a column or a block that takes its width from its content, or from `minW`, lays its
  children out as high as they are at that width. A `dialog` or a `popover` with a row whose text
  is `flex1()` beside a button was as high as that text with a letter on each line, and had empty
  room under its content; `maxLines(1)` on such a text or a width for the box, set to get round
  it, can go.
- `kpui-native`: `decodeImage` refuses a PNG whose header claims more pixels than its data can
  hold before it takes the memory for them; a file of a hundred bytes could ask for two gigabytes.
- `kpui-native`: a text of emoji alone has a line's height. Where the machine's colour emoji are a
  font of bitmaps (Noto Color Emoji on most Linux desktops) such a line had no height at all: a
  label of one emoji took no room, and a text field that held only emoji could not be clicked.
- `kpui-web`: a damaged PNG no longer ends or hangs the page. A header that claims more pixels
  than the file's data can hold had the page ask for more memory than a browser gives, which ends
  it for good, and a chunk with a length that cannot be was read without end. Both are no picture
  now: `decodeImage` throws `IllegalArgumentException`, as it does for other damaged files.
- `kpui-web`: a font file with a damaged `CFF ` or `CBLC` table no longer holds the page up, for
  seconds to minutes a font, while it looked for hints and bitmaps where the table has none.
  Such a face is drawn without its own hints.
- `kpui-native`: screen readers in native Windows windows (roadmap M8): AccessKit's Windows
  adapter answers UI Automation, which NVDA and Narrator read, through the same tree as AT-SPI
  on Linux. `accesskit.dll` is loaded at run time; without it a program runs as before.
- `kpui-native`: on Windows fonts are found with DirectWrite, as Skia finds them for the JVM
  there, instead of fontconfig: Windows programs no longer link or ship fontconfig, start sooner
  and build no font cache on their first start. Linux keeps fontconfig. A variable font's bold
  (Cascadia Mono's, which `monospace` is there) is drawn and shaped as that instance, and a
  fallback font gets the bold or oblique the system makes of it.
- `kpui-core`: a Lottie file that asks for more than is ever seen gives its picture all the same.
  Precompositions that each use the next one twice, or repeaters in a row, made a file of thirty
  lines draw a thousand million shapes, so the picture never came and the memory ran out. A
  picture ends after 100,000 layers and shapes now, far beyond what animations hold.
- `kpui-core`: a matte of a Lottie that is an image, a gradient or text in a system font cuts exactly
  as it looks (roadmap K17), by its opacity or its brightness, no longer by the box around it.
- `kpui-core`: a Gaussian Blur of a Lottie that goes in one direction only, level or upright, is
  drawn (roadmap K17), for shapes, images and compositions. Before, such a layer stayed sharp.
- `kpui-core`: `BlendMode.Cut`, `MaskByBrightness` and `CutByBrightness` join `BlendMode.Mask` as
  layers that cut what is under them, on every renderer; `BlendMode.cuts` tells them from the
  others. A `when` over all blend modes needs the new ones.
- `kpui-core`: a blur of a Lottie's image that moves costs a fraction of what it did: the image is
  read once and blurred from kept smaller copies of itself, and a blur that comes back in a loop is
  not worked out again.
- `kpui-core`: a playing Lottie makes less garbage: the shapes of a layer that does not change keep
  their paths from frame to frame, also while the layer moves across the stage.
- `kpui-core`: the effects of a Lottie's layers work on images too (roadmap K17): Gaussian Blur,
  Drop Shadow in the image's own shape, Fill, Tint and Tritone. An image under them was drawn as
  it is, without a shadow.
- `kpui-core`: a Lottie file gets only so many layers of the scene, 500 in a picture and 16 in each
  other, soft edges counted like layers. Each is a picture as large as the animation, and a file
  could ask for enough of them to use up a graphics card's memory. The fullest animation of the
  tests has 29, three in each other.
- `kpui-core`: a Lottie animation whose file leaves a number out of a curve's handle (`"to":[5]`
  on a position that moves along a path) is drawn, the missing number read as 0. Painting it
  ended in an `IndexOutOfBoundsException`.
- `kpui-core`: `Div.onDragAfterLongPress { }`, a drag that begins once a finger has rested on the
  element: a row picked up out of a list that scrolls, an icon, a selection to draw. A mouse
  drags at once. A drag that is cancelled also says rightly that a finger made it.
- `kpui-core`: a finger that swipes over free space, or off the element it pressed, leaves focus
  where it is, as a scroll does: the soft keyboard of a search field stays open while something
  beside the field is dragged. So does a press taken with `Window.claimPress()`. A tap moves
  focus as before.
- `kpui-core`: a screen reader no longer reads what lies behind a modal popover (`dialog`, `sheet`,
  a drawer), on every platform. `Window.semantics()` leaves it out; it
  has the same ids again afterwards, and a live region in it speaks once the popover is gone, if
  it changed. The new `Div.modal()` does the same for something opened over a page that is no
  popover: it covers the siblings before it, for a screen reader, for Tab and for the pointer.
- `kpui-core` on Android: typing on a hardware keyboard (Bluetooth, USB, a foldable's) while a screen
  keyboard such as Gboard marks the word at the caret no longer loses or swaps letters. The key
  replaced the marked word, and Backspace and the arrows did nothing. `Window.finishComposition` leaves the caret
  where it is, and an `ImeEditable` keeps it there when `imeCompose` marks a word beside it.
- `kpui-core`: `Spring`, for what a finger lets go of. `animate(target, Spring(), held, velocity)`,
  on an element and on `Window`, has the value under the finger while it is held and then goes on
  at the finger's speed, without a jerk, without standing still for a frame and without ever
  passing the target. Sheets, drawers and `pager` move that way too: let go of, they keep the
  finger's speed instead of starting a glide of their own, a sheet caught on its way back stays
  under the finger, and a flick up keeps a sheet however far it was pulled down.
- The weather's scene is modelled in Blender at every hour of the day, and four people live in it:
  each place has its own, or one picked in the settings is in all of them (roadmap W5). When it
  snows, snow lies on the roofs, the trees and the ground.
- The weather's models are cleaner: round trees and bushes, a roof and a ceiling without shards,
  window frames of the train in one piece, and stripes on clothes with a sharp edge.
- The weather has room for larger text: with the phone's font size set up, the hours no longer
  run into each other, a day of the ten stays on one line, and the scene keeps its ground above
  the hours' card however high that gets.
- The weather tells of itself on a phone, if asked to: the day's weather once a day from a chosen
  hour, a word before rain begins, and a weather service's warning when it is new. Each is a switch
  under the places and off as the app comes. For them the place's weather is looked up about once
  an hour while the app is closed, with Android's `JobScheduler`, and never twice in half an hour
  together with the widgets (roadmap W5).
- The weather's people are cleaner: hair, beards, collars, hems, a headband and a nightcap end in
  smooth lines instead of teeth, and nobody sinks into a seat.
- The weather's people have hands with a thumb and four fingers, and fists where they run,
  stretch or hold a mug.
- A bun and a ponytail in the weather's scenes end at the head, with a band around their foot,
  instead of going through it.
- The weather's people have a clean line where the neck meets the collar, also while the head
  turns or bows.
- The weather's park is cleaner: the kerb is one even row of stones beside a path of sand, and
  the bench's iron no longer shows through its slats and its seat.
- The weather app has a rain radar for Austria, Germany and the places around them (roadmap W5):
  a map of where it rains in the next hours, with a slider through its moments and a line that
  says when it rains at the place itself. In Austria the rain is GeoSphere Austria's, three
  hours in quarters of an hour; in Germany the Deutscher Wetterdienst's, two hours in steps of
  five minutes, through Bright Sky.
- The weather's rain radar for Austria loads in half a second where it took three and a half, and no
  longer waits out a request that its service leaves hanging: it fetches 80 kilobytes instead
  of two and a half megabytes, and asks again after two seconds without an answer.
- Isle's island is modelled in Blender too: the house, the lighthouse, the mill, trees, rocks,
  the jetty, the boat and the clouds. Windows and doors are part of their walls, and the mill's
  sails, the smoke and the lamp are drawn with everything else, so nothing shows through a
  building from behind any more.
- Isle's island is cleaner from every side: no slivers of wall in the roof or of rock in the
  lighthouse's foot, a jetty and a boat whose planks and deck stay in place, firs with clear
  tiers, and mill sails without teeth.
- In Isle's winter snow lies on the house's roof, the mill's cap, the lighthouse, the rocks and
  the bench, and its gulls are birds with a body, a beak and wings that bend as they beat.
- Isle's shore is a curve, its meadow has soft patches in place of triangles in two greens,
  and its sea has a line of foam at the beach and lies still far out, where it was blotchy.
- `kpui-core`: `Model3D.recolored { place, normal, color -> ... }` is the same model in other
  colours, so that one file gives the red car and the blue one, or a tree and that tree under snow.
- `kpui-core`: of what moves through a `scene3d`, triangles beside the canvas are no longer lit and
  sorted, and what moves is put between what stands still in longer runs. The picture is the same;
  the 3D of the weather's train takes 1.6 ms a frame instead of 2.5 on a desktop JVM.
- `kpui-gpu`: a window drawn by the GPU gives up pictures it no longer shows. It kept each one it
  had ever drawn, with its texture, until it was closed: every wallpaper, cover and thumbnail.
  Now those that the last frame did not draw are kept up to 32 MB together
  (`ImageStore(maxUnusedBytes = ...)`), the longest unused go first, and one that comes back is
  uploaded again. A number of an `ImageStore` can therefore go to another image; a backend of
  your own holds its textures in the new `ImageTextures`, which sees to that.
- `kpui-core`: a space typed into an element that takes text and clicks alike
  (`textInputHandler` and `onClick`, as a code view has) is text and no longer clicks it. In the
  browser the space was lost.
- `kpui-web`: `fontFamily("monospace")` is the first family of fixed width among the page's
  fonts, as it is the system's on the other platforms. It was the page's first font.
- `kpui-core`: links in a terminal's output: `TerminalGrid.links { line -> listOf(TerminalLink(...)) }`
  says what in a line opens something. The one under the pointer is underlined, over the
  rows its line was wrapped into, and a click opens it.
- `kpui-components`: `confirmDialog(asking, onClose)`, a dialog that asks before something is
  done, with the question as a value (`Confirmation`: title, detail, the name of the action and
  what it does). The focus starts on the button that leaves things as they are.
- `kpui-core`: `Window.copy(text)` puts a text on the clipboard and `justCopied(text)` tells `render`
  for a moment that it did; `kpui-components`: `copyButton(text)` says "Copied" with them, and
  `Icons.Copy`.
- `kpui-core`: `focusWithin { }` styles an element while it or anything in it has focus;
  `kpui-components`: `bare()` in a text field's `style` takes the field's own look away, for one
  that sits in a frame of the app's.
- `kpui-core` for tests: `FrameStats.rendered` names the views a frame rendered.
- `kpui-core`: `ColorMatrix` and `img(photo) { colorFilter(ColorMatrix.Sepia) }`, also for loaded and
  animated pictures and in a `canvas`: a photo's filters and its sliders for light and colour,
  drawn by every renderer without making new pixels. `Scene.picture` and `SceneVisitor.picture` take
  one too.
- `kpui-core`: `windowDensity()` beside `windowSize()`, how many of the screen's pixels a logical one
  is, for what is loaded in pixels.
- `kpui-core`: `Div.touchOutset(...)` lets an element take input around its box too, for a small
  icon or the gaps in a row of keys: a gap goes to the nearest, and a box beside it keeps its own.
- `kpui-core`: `Placement.Fill` for a popover over the whole window; `kpui-components`: `page`, a
  page of its own over whatever is open, with `Motion.page` and the style rule `page`.
- `kpui-core`: a view that reads `ListHandle.firstVisibleIndex`, the new `lastVisibleIndex` or
  `isAtEnd` renders again when they change, for a page number or a scroll bar beside a list; and
  `uniformList` takes a `ListHandle` too, to go to a row and to tell which are in view.
- `kpui-core` on Android: `AndroidFiles.received(intent)` also answers with the file of an "open
  with" (`ACTION_VIEW`).
- `kpui-core` for tests: `HeadlessWindow.longPress` (an id or a place) and `longPressText` hold a
  finger down, and `scrollTo(key)` scrolls a row further down into view.
- `kpui-core`: `inert()` takes an element and what is in it out of input while it is still drawn: a
  panel that fades out no longer takes the taps meant for what is under it.
- `kpui-core`: `contentSize()` is the room an app has in its window, `windowSize()` less the system's
  bars and the keyboard.
- `kpui-components`: `slider(track = ..., fill = ...)` colours the bar of one slider; the theme's
  rules are for all of them.
- `kpui-core` for tests: `shows` and `clickText` find a text that wraps by its whole sentence;
  `find(within = "rows") { }` and `clickText("3", within = "rows")` look inside one element; and a
  lookup that fails says when the element is there but has no size, is scrolled away or is inert.
- `kpui-core`: `img(picture) { tint() }` draws the picture's shape in the colour of the text around
  it, as `icon` does, and `tint(color)` in that colour; `Scene.picture` and `SceneVisitor.picture`
  take a `tint` for it.
- `kpui-components`: `datePicker(below = { date -> })` adds what an app knows of a day under its
  number, such as dots for its appointments.
- `kpui-core`: `ScrollHandle.reveal(key)` glides to the element with that `id` inside its container,
  and `revealOnShow()` on a row opens a long list there.
- `kpui-components`: `barChart(values, labels)` shows a series as bars, with a goal's line, a bar
  that can be chosen and what each says for the pointer and for screen readers. Style rules
  `barchart`, `barchart.bar`, `barchart.bar.selected`, `barchart.goal` and `barchart.label`.
- `kpui-components`: `qrCode(code, label)` shows a QR code, black on white in any theme and on
  whole pixels of the screen; `QrCode.of(text)` makes one of up to 2331 bytes. Style rule `qrcode`.
- `kpui-core`: `PaintScope.scale` says how many pixels of the screen one unit of a canvas is, for
  drawings that have to be sharp.
- `kpui-core`: `gridColsFit(220.px)` gives a grid as many equal columns as it has room for, each at
  least that wide, as CSS's `repeat(auto-fill, minmax(220px, 1fr))`.
- `kpui-core`: several lines that reach a single-line `textInput` at once as typed text, as a
  keyboard's own clipboard sends them, get a space between them, as pasted ones do; they ran
  together before.
- `kpui-core` for tests: `HeadlessWindow.awaitUntil { model.loaded }` waits for work that other
  threads really do, and `HeadlessWindow.semantics()` draws the pending frame before it answers.
- `kpui-components`: `null` can be one of the options of a `select` ("Never"), and is then shown
  like any other when it is chosen. The segments of a `segmentedButton` fill the bar whatever height
  it is given.
- `kpui-core`: `wheel(count, index, onIndexChange) { index -> }`, items on a wheel that a finger
  turns, with the one in the middle chosen. A flick lets it spin on, a tap takes the item under it.
- `kpui-components`: `timeWheels(hour, minute) { h, m -> }`, a time of day on two such wheels, beside
  the dial of `timePicker`. Style rules `timewheels`, `timewheels.band` and `timewheels.wheel`.
- `kpui-core`: two fingers moving sideways on a touchpad, a wheel that tilts and Shift with the
  wheel turn the pages of a `pager`, one page for each gesture. So far only a drag did.
- `kpui-core`: a slow swipe between the pages of a `pager` no longer clicks what it began on. The
  page follows the finger, so the button that was pressed was still under it when it lifted.
- `kpui-core`: swipes between pages that got lost. Where a finger lifts counts as the end of its
  way, also when the app was too busy to hear of the last moves, and a flick that catches a `pager`
  still gliding turns the page after the one it was going to.
- `kpui-core`, `kpui-native`, `kpui-web`: tests that wait by themselves. `HeadlessWindow.settle()`
  draws frames until nothing moves any more and, on the JVM and the native desktop, waits for
  what coroutines left to other dispatchers (`VirtualClock.awaitBackground()`). `kpuiTest { }`
  has a `VirtualClock` in place before the test makes its first model and puts back what was
  there; windows made inside use it (`VirtualClock.current`). `VirtualClock.runOne()` runs one
  turn of one coroutine.
- `kpui-core`: `Entity.launch` runs on `Kpui.uiDispatcher` as it is at that moment, not as it was
  at the entity's first launch. An app that sets it once sees no difference; a test's clock now
  also reaches a model made before it.
- `kpui-core` on Android: `KpuiView.takeSafeArea()`, for an input method whose settings are an activity
  of the same process. That activity's edges stayed in the shared safe area, and an empty strip as tall as
  the navigation bar stood under the keys afterwards. Call it from `onStartInputView`.
- `kpui-core`: a keyed `list` keeps its place when items come or go above it in the same frame as it
  is scrolled. It used to land as many items off as there were new ones, so a chat that reads its
  older messages while a finger or a fling moves it jumped.
- `kpui-components`: `confirmDialog(asking, onClose)`, a dialog that asks before something is
  done, with the question as a value (`Confirmation`: title, detail, the name of the action and
  what it does). The focus starts on the button that leaves things as they are.
- `kpui-core`: a space typed into an element that takes text and clicks alike
  (`textInputHandler` and `onClick`, as a code view has) is text and no longer clicks it. In the
  browser the space was lost.
- `kpui-web`: `fontFamily("monospace")` is the first family of fixed width among the page's
  fonts, as it is the system's on the other platforms. It was the page's first font.
- `kpui-core`: links in a terminal's output: `TerminalGrid.links { line -> listOf(TerminalLink(...)) }`
  says what in a line opens something. The one under the pointer is underlined, over the
  rows its line was wrapped into, and a click opens it.
- `kpui-core` on Linux with the JVM: two fingers moving sideways on a touchpad, or a wheel that
  tilts, scroll sideways. AWT passes them on as buttons, and the one to the left was taken for the
  mouse's back button; that one works now.
- `kpui-core`: `TextInput.literal()` for a field whose text is meant to the letter (a command, an
  address, a user name): a phone's keyboard neither corrects nor capitalises it. Input methods
  read it as the new `TextKind.Literal`; a `when` over `TextKind` needs a branch for it.
- `kpui-core` on Android: while nothing but a slow canvas moves (`nextFrame(afterMillis)`), the
  whole screen refreshes less often, on phones too that pass over the rate a view asks for: 30
  times a second for a scene at 30 frames, 48 for one at 24, instead of 120. A touch, or anything
  else that moves, has the fast screen back at once. An app that sets its window's
  `preferredRefreshRate` keeps its own.
- `kpui-core` on Android: the status bar and the navigation bar, with three buttons too, look like
  the app behind them. The background of an element that ends at a bar (a header, a
  `navigationBar`) goes on behind it, a list that ends at the buttons scrolls on behind them and
  fades out there (with gestures it shows to the edge as it is), the system's scrim is gone, and each bar gets light or dark signs by the
  colour drawn behind it. `setKpuiContent` draws edge to edge before Android 15 as well; an
  activity that makes its `KpuiView` itself calls the new `Activity.drawBehindSystemBars()`.
  Nothing to do for an app that uses `surface { }`. A window over a picture or the wallpaper can
  say for each bar by itself what is behind it: `reportContentBehindBars(dark, darkBehindButtons,
  color)`.
  Nothing to do for an app that uses `surface { }`. Under an input method's keys the strip with
  the buttons has the colour the keys lie on.
- `kpui-core`: on a phone held sideways the pages beside a `pager`'s page no longer show behind
  the camera and the system's buttons.
- `kpui-components`: a `dialog` taller than the window scrolls, as a form is on a phone held
  sideways with its keyboard open. Its ends lay outside the window.
- `kpui-core`: `KeyEvent.text` is the character a key types with its modifiers in the user's
  layout (Shift+8 is the key `"8"` and types `"*"` or `"("`), `null` for keys that type nothing.
  Hosts pass it to `Window.keyDown(..., text = )`; AWT, SDL, Android and the browser do. For
  elements that take keys without being a text field.
- `kpui-components`: text inside `themed(theme) { }` and `themed(themes) { }` has the theme's text
  colour. So far it kept the colour of the box around, near black in a dark part of a light
  window, unless the block set `textColor(theme.palette.text)` itself; that line can go. A part
  that relied on the colour from outside sets it in its block now.
- `kpui-core`: a text field's caret that stands at the end of the text stays at the end when the
  owner changes the text: when it formats what was typed, or when two fields show one value. It
  stayed where the old text had ended, and the next letter went into the middle.
- `kpui-native`: a program can be on every monitor. `ApplicationScope.screens` lists them by
  their connector's name (`DesktopScreen`), `onScreensChange` tells when one comes or goes, and
  `LayerOptions.screen` puts a layer on one of them. `SdlWindow.onClosed` says that a window is
  gone, as a layer is whose monitor was unplugged; `application(quitWithLastWindow = false)`
  goes on without any until `quit()`.
- `kpui-native`: `ApplicationScope.lockSession`, for a lock screen on Wayland compositors with
  ext-session-lock: a window on each screen, following those that come and go, and `SessionLock`
  to open the session again. A lock whose program ends stays locked.
- `kpui-native`: `SdlWindow.onModifiers` tells when Control, Shift, Alt or Super goes down or up,
  and `heldModifiers` which are held, for what lasts as long as a key is held.
- `kpui-native`: a program no longer keeps the screen from going dark while it runs, which SDL
  does for games unless it is told otherwise.
- `kpui-components`: `Metrics.cornerStyle` (`CornerStyle.Round`, `Drop`, `Pill`, `Square`,
  `Leaf`) says how a theme cuts the corners of buttons, fields, cards, menus and dialogs, with
  `Theme.withCorners(style, radius)` to change them all at once and `corners(radius)` for
  surfaces of one's own. The default, `Round`, looks as before. `material3Theme(seed, dark)` is
  the component set in the style of Material 3, its colours made out of one.
  `Color.withTone(tone, maxChroma)` gives a colour's hue at another lightness,
  `Color.tone` says the one it has. `Themes.current`
  is open, for a theme with the user's own choice on top. New style rule `switch.thumb.on`,
  and `StyleSheet + StyleSheet` for the rules of both.
- `kpui-core` (Android): an app that the user leaves forgets most of the pictures `Kpui.images`
  kept, down to a quarter of its limit (16 MB of 64). What was on the screen last stays. Before,
  they went only once Android counted the app among the background ones that it may end.
- `kpui-core` (Android): settings work in an app with several processes (`android:process`).
  With `Kpui.settingsHost = AndroidSettingsHost(this)` in `Application.onCreate`, a further
  process reads and writes them through the main one, and its stores hear of every change.
  Before, two processes overwrote each other's values. `Window.ask` and `pickFiles` get their
  answer there too: kpui's request activity runs in the process that asked.
- `kpui-core`: `Div.onSizeChange { size -> }` tells how large an element is, when it is first
  shown and whenever layout gives it another size. A state it sets is drawn before the frame
  shows. `windowSize()` stood in for it, which holds the system's bars and the panels beside the
  element, too.
- `kpui-core`: once an element's `onDrag` has begun, the other elements that had the press hear
  `onPressCancel` and not the release. A flick on an element in a `pager` turned the page as
  well. A finger's drag also leaves focus, and with it the soft keyboard, where it is.
- `kpui-core`: a pager whose press a list on its page takes over glides back onto its page. It
  stayed the few pixels off that the finger had moved it before the list scrolled.
- `kpui-core` (Android): a scroller of Android's around a `KpuiView` leaves a drag that an
  element has taken with `onDrag` to it, as it does a scroll.
- `kpui-core`: `Div.onDrag(axis) { }`, a drag as one gesture for a finger and the mouse: its
  start, every step and its end with how far it went (`DragEvent.deltaX`, `movedX`), the
  finger's speed when it lifted and whether it was cancelled. It begins once the pointer has
  moved a little in the direction of the `DragAxis`, makes no click and keeps lists from
  scrolling. `Window.claimPress()` is public, for a gesture built from `onMouseMove`: it holds
  the press as `holdPress()` does and takes its click away.
- `kpui-core`: `tabularNums()` (`Style.tabularNums`, `TextStyle.tabularNums`), digits that are
  all as wide as the widest, so that a number that counts does not shift: in every font, also in
  one without such figures of its own.
- `kpui-core`: `ellipsis()` keeps a `maxLines(...)` given before it. It set the text back to one
  line, so only the other order cut off after several.
- `kpui-core`: `VirtualList.fillFromBottom()` puts the rows of a `list` that do not fill it at its
  bottom, as a chat shows its first messages above the composer. They were always at its top.
- `kpui-components`: a menu's entries can have a picture in front of their label:
  `item`, `action` and `submenu` of `MenuScope` take `icon = { }`, a block that draws it. Style
  rule `menu.icon` for its room.
- `kpui-core`: `flexWeight(3f)` gives an element three times the share of the free space that
  `flex1()` gives its sibling, and `Color` times a number is that colour dimmer or brighter.
- `kpui-core`: a native program or a web page no longer ends with a
  `ConcurrentModificationException` when the pictures of `img(request)` fill
  `Kpui.images.maxBytes` (64 MB unless set) for the first time. The JVM and Android were not
  affected.
- `kpui-core` (Android): an activity that does not draw edge to edge (any before Android 15 that
  does not ask for it) keeps clear of the system bars once, not twice. When its window got the
  focus, `KpuiView` took the insets that the window's frame had already used up.
- `kpui-core` (Android): `KpuiView` follows the display size the user picks in Android's settings
  while the app is open. An activity that lists `density` in `configChanges` kept the scale it
  was made with until the app was started again.
- `kpui-core` (Android): a field that takes the focus before its window has the input focus
  (`autoFocus()` in an activity that is just starting) asks for the keyboard again once the
  window has it. Android ignored the first request, and what a keyboard typed there never
  reached the field until it was tapped.
- `kpui-core`: the inspector says what 3D costs: how long the `scene3d` scenes of a frame took,
  how many triangles they had, and how many of those were worked out and sorted again because
  something moved. The benchmark harness gets the same numbers in `FrameStats` (`scenes3d`,
  `scene3dNanos`, `trianglesCopied`, `trianglesWorkedOut`, `trianglesSorted`).
- `kpui-core` (Android): a field hears its keyboard where Android asks for an input connection
  while the window gets the focus and then goes on with the one before (Android 17 does).
  kpui took the latest one for the live one, and everything typed was dropped.
- `kpui-core`: a window knows whether it is the one the user works in: `Window.isWindowActive`,
  set by the hosts with `Window.setWindowActive` (AWT, SDL, Android, the browser), and
  `windowActive()` / `WindowInfo.isActive` as state for views. In a window behind another one a
  focused `textInput` or `textArea` shows no caret and a terminal the hollow cursor, and neither
  asks for two frames a second to blink in any more.
- `kpui-core` on Android: a question to the system (`Window.ask`, `pickFiles`) that Android ends
  without an answer is answered as refused. The Home key in a launcher built with kpui, or a
  crash of the system's file picker, left it open for good, and since a window asks one thing at
  a time, no later question was ever shown.
- `kpui-core` (desktop): the file dialog of `Window.pickFiles` is as large as the window it
  belongs to where AWT's unit is not a logical pixel (XWayland left unscaled by the compositor,
  `KPUI_SCALE`); it was half the size on a screen scaled by 2. `sizedForScreen(owner) { }` and
  `JFileChooser.fitScreen(units)` do the same for a Swing dialog of the program's own.
- `kpui-core`: `PinchEvent.turn`, how far two fingers turned since the last event, in degrees
  clockwise, for content that can turn with them (a map).
- `kpui-core`: files and folders dragged out of another program onto a window:
  `Div.onFileDrop { }` with `FileDropEvent.paths`, sent by the desktop hosts through
  `Window.dropFiles` (AWT's drop target, SDL's drop events); `Window.acceptsFiles` tells a host
  whether a point would take them, and `Window.dropFiles("id", path)` drops in a test
  (`HeadlessWindow.dropFiles` too).
- `kpui-core`: a desktop window asks its views before it closes: `Div.onCloseRequest { }`
  hears that the user closed the window and can keep it open (`CloseRequestEvent.keepOpen`,
  for "Save changes?"), and `Window.close()` closes it afterwards without asking
  (`WindowHost.closeWindow`). Hosts call `Window.closeRequested()`; the AWT and the SDL window
  do. `DesktopWindow.close()` closes without asking, as before; `HeadlessWindow.isClosed`
  says in a test whether a view closed the window.
- `kpui-core` on Android: a native view in a `platformView` box keeps its size to the pixel while
  the box moves. The box's edges snap to pixels one by one, so the view grew and shrank by a pixel
  on its way and laid itself out again; now it grows once at most.
- `kpui-core`: `smoothEdges = true` in a `scene3d` block smooths the outlines of the meshes and
  grounds drawn after it, with every renderer: a band one pixel wide along each that fades
  outwards. It is off unless asked for, since a mesh that moves costs up to about twice as much
  with it.
- `kpui-core`: `mendOverlaps = true` in a `scene3d` block puts triangles right that the sort by
  their middles gets wrong, for renderers without a depth buffer (Skia, Android): a bottle no
  longer shows through its holder. It is off unless asked for, since it takes a desktop a
  millisecond or two, and a phone more, in each frame that moves. `WindowHost.hasDepthBuffer`
  (and `DesktopSurface.hasDepthBuffer`) says that a renderer needs none of it.
- `kpui-core`: metal, gloss, relief and glow in `scene3d`. `mesh.finish = Finish(metallic,
  roughness, glow, ...)` has the mesh lit at each pixel: round highlights, a reflection of the
  `Lighting.surroundings` (a sky and a ground as bright as the light, unless given), and
  pictures that say where it is rough, metal, uneven or glowing. A model from a glTF file brings
  all of that with its materials, so shiny ones look different now, and cost the graphics card
  more; `Lighting(finishes = false)` draws them as before. With Skia on the desktop and on
  Android from version 13 and with the GPU renderers; elsewhere they are lit at their vertices
  as before.
  `TrianglePictures` hands a renderer what it needs for it (`finishes`, `faces`, `tints`,
  `finishLight`).
- `kpui-gpu`: triangles with a `Finish` are instances of their own (`FinishTriangleInstance`,
  `GpuFrame.finishTriangles`, with the lights behind them; the commands `DRAW_FINISH_TRIANGLES` and
  `DRAW_DEPTH_FINISH_TRIANGLES`, the shaders `Shaders.FINISH_TRIANGLE_VERTEX` and `_FRAGMENT`). A backend
  of your own draws them as it draws triangles with a picture, from one texture;
  `GpuFrame.drawsDepth` says which commands need a depth buffer.
- `kpui-core`: `img(request) { play() }` plays a picture that is loaded when it is shown, if it
  is an animated GIF, WebP or PNG; without `play()` it shows its first frame, as before. `FileImage`
  and `ContentImage` read such files, a request of an app's own gives the frames through
  `ImageRequest.loadAnimation`. `LoadedImg.placeholder(request)` shows another picture, a
  thumbnail for instance, until its own has come. The photo viewer, a note and a message's
  bubble play them with it.
- `kpui-core`: `decodeImage` and `AnimatedImage.webp` read WebP on the native desktop and in the
  browser, too: lossy, lossless, with transparency, still and animated, turned the way up its
  EXIF orientation says. The pixels are those Skia gives; there is no library to link and no
  decoder to install for it.
- `kpui-core`: `decodeImage` reads JPEG on the native desktop and in the browser, too, baseline
  and progressive, turned the way up its EXIF orientation says: photos, and the pictures of
  most glTF models. The pixels are those Skia gives, and there is no library to link and no
  decoder to install for it; `NativeImageDecoder` and `WebImageDecoder` are asked for every other format.
- `kpui-core`: a model from a glTF file shows its pictures (base colour textures) between its
  vertices too, with every renderer: a box with a picture on it, a painted face. They were
  only looked at once per vertex. `Scene.triangles` and
  `SceneVisitor.triangles` take `TrianglePictures` for it, a `TrianglePicture` for each
  triangle with its places in it; a renderer that does not override the new function draws the
  triangles' own colours as before.
- `kpui-gpu`: the GPU renderers draw the pictures on triangles as instances of their own
  (`PictureTriangleInstance`, `GpuFrame.pictureTriangles`, the commands
  `DRAW_PICTURE_TRIANGLES` and `DRAW_DEPTH_PICTURE_TRIANGLES`). A backend of your own has to
  draw both, and to go on with the depth buffer of the command before where
  `GpuFrame.sharesDepth` says so. A picture seen from afar is drawn from a smaller copy of it, so
  that it does not flicker.
- `kpui-core`: `PaintScope.image(image, bounds)` draws a picture on a canvas, a frame of an
  `AnimatedImage` for instance. `ModelPose.bounds(box)` says what room a model takes as it
  stands, for a camera that must see all of it, and `ModelAnimation.sharesNodesWith(other)`
  tells the animations of a scene's objects, which play together, from those of one figure.
- `kpui-core`: the text layers of a Lottie are drawn: set from the left, the right or the middle,
  tracked, wrapped in a box, filled and stroked, changing at a keyframe, and with the animators
  that move, turn, grow, fade and colour its letters, words or lines one after the other. The
  letters are the shapes that the file brings with it; those it has none of come from the
  system's fonts.
- `kpui-core`: `Path.evenOdd()` fills a path by the even-odd rule, SVG's `fill-rule="evenodd"` and
  Android's `fillType="evenOdd"`: every second shape within another is a hole, whichever way it
  runs. An icon drawn for that rule no longer has to have its holes turned round.
- `kpui-core`: merged paths and even-odd fills of a Lottie are drawn (roadmap K17). After Effects'
  Merge Paths makes one shape of several, their union, what the first has alone, what all share or
  what one has and not the other, and what is below it fills, strokes and trims that shape.
- `kpui-core`: `Scene.pushLayer(opacity, blend)` lays a group down mixed with what the layer
  around it holds so far, in one of the sixteen modes that design tools and CSS share or added to
  it (`BlendMode`: multiply, screen, overlay, ...), on every renderer; Android before version 10
  knows five of them. The blend modes of a Lottie's layers are drawn with it (roadmap K17).
- `kpui-core`: the text of a Lottie stands along a path where the file says so (After Effects'
  path options: its margins, reversed, upright or turning, spread over all of it).
- `kpui-core`: the effects Fill, Tint and Tritone of a Lottie's layers are drawn.
- `kpui-core`: `Path.blurred(blur)` gives a path a soft edge wherever it is drawn, filled,
  stroked or as part of a `PathClip`, in every renderer. `BlendMode.Mask` is a layer that keeps of
  the layer around it only what it covers.
- `kpui-core`: soft masks, shadows and blurs of a Lottie are drawn (roadmap K17): a mask's feather
  and expansion, and the effects Gaussian Blur and Drop Shadow. An image or a text in a system
  font is cut along its mask, no longer by the box around it.
- `kpui-core`: animated PNG (roadmap K17). `AnimatedImage.png(bytes)` reads one (APNG), and
  `AnimatedImage.read(bytes)` takes it beside GIF and WebP: full colours and soft edges without
  loss, on every platform. A still PNG gives a single frame.
- Example animation viewer: it plays animated PNGs (`.png`, `.apng`).
- `kpui-core`: a playing Lottie draws each frame of its file once. The time of the next one was
  rounded down, so that a frame could come just before it and another right after.
- Example animation viewer: a Lottie is drawn as often as its file has frames in a second, at
  every speed, and its timeline in the same frames. The picture followed the screen's refresh
  rate: a file of 25 frames a second was drawn 144 times a second on a screen of 144 Hz. A GIF
  or WebP is drawn once for each of its pictures, not twice.
- `kpui-core`: `PaintScope.nextFrame(afterMillis)` with 1 to 4 ms asks for the next frame. It
  asked for none, and the canvas stood still until something else brought one.
- `kpui-core`: a Lottie layer that starts elsewhere than at frame 0, as one that was cut or moved
  in After Effects does, plays its own keyframes at the right time. They were moved by the start.
  What a Lottie animation has outside its stage is no longer drawn.
  Masks of the mode "difference" show their inside, and an inverted matte that has masks of its
  own takes away only what they let through.
- `kpui-core`: `PaintScope.line(x0, y0, x1, y1, color, width)` and
  `PaintScope.circle(centerX, centerY, radius, color)`, for a canvas that draws hundreds of small
  things a frame: plain numbers all the way to the renderer, no `Point`, `Path` or `Rect` each.
  `Scene` and `SceneVisitor` have the same two; a renderer that does not override them gets a
  path and a box as before. The weather's heavy rain allocates 34 KB a frame instead of 150.
- `kpui-gpu`: a line of a canvas (`PaintScope.line`) is no longer drawn into the atlas as a mask:
  a level or upright one is a box with round corners, a slanted one some twenty triangles.
- `kpui-core` on Android: while nothing but a canvas moves that asks for 30, 20 or fewer frames a
  second (`PaintScope.nextFrame(afterMillis)`), the system is told so (`View.setRequestedFrameRate`,
  Android 15 and later) and may refresh the screen less often. A touch or any other change
  makes it fast again. Nothing to do for an app.
- `kpui-core`: the shadows cast in a `scene3d` are put together in a picture off screen as large
  as they are, not as large as the window.
- `kpui-core`: a `scene3d` in which one figure moves and the rest stands still sorts only the
  figure's triangles and puts them between the others, which it keeps sorted: the picture is
  the same, the weather's frame at the desk takes less than half the time to paint.
- `kpui-core` on Android: a frame in which only a canvas moves (the weather's scene, an island in
  3D, a spinner) no longer has the system draw the whole window again. What is painted before
  the canvas and after it is kept as two pictures on the GPU from the third such frame on, and
  only what moves is recorded and drawn. Nothing to do for an app; Android 10 and later.
- `kpui-core`: a `scene3d` whose lamps flicker or whose things move costs less. A lamp that
  changes has only the meshes it reaches lit again, a mesh wholly outside the view is left out
  before its vertices are moved, and the shadow a mesh casts is kept apart from the mesh.
  `Scene3DScope.castShadow(mesh, transform)` casts a shadow alone, so that a simpler mesh can
  cast it, or the same one in coarser steps: the soft shadow of a small moving thing costs
  more than the thing.
- `kpui-core`: an element that was hidden once (`hidden()`, a page that slides in) no longer
  keeps the state of everything that was ever inside it after it shows again. A field there
  that asks for the focus when it appears (`autoFocus()`) got it only the first time.
- `kpui-web`: `BrowserWindow.backButton`. With it the browser's back button, and a phone's
  back gesture, is the window's back action while there is somewhere to go back to (an open
  dialog, a page with `onBack`), instead of leaving the page. `BrowserStorage.install(app)`
  keeps `Kpui.settings` in the browser's `localStorage` (`LocalStorageSettingsHost`), so a
  page's settings are there again on the next visit.
- `kpui-core`: a GIF that says how often to repeat plays once more than that, as in browsers:
  three repeats are four times.
- `kpui-core`: the pages of a `pager` that is narrower than its window (beside a panel, in a
  dialog) take the pager's width. They kept the window's, which is what the pager guesses
  before its first paint, so the shown page was cut off and moved until it was built again.
- `kpui-core`: a screen reader now reaches what takes input inside a button or another element
  that takes clicks: the close button of a tab, the switch of a settings row, everything on a
  card whose background takes clicks. Such controls were swallowed with the texts around them.
  They come after the button, as nodes beside it; a switch or slider without words is read with
  the words of its row, and an element that takes clicks but has only controls in it is a group.
  `Role.Text` given to an element says that it is only text, whatever takes clicks inside it.
- `kpui-core` on Android: a keyboard's Done takes the word that is still being composed. Keyboards
  built on AOSP's send it without ending the word first, and `onSubmit` found the text without it.
- `kpui-core`: the element that would take dragged files shows it while they are over it:
  `Div.filesOver { bg(...) }` for its look, `Div.onFilesOver { }` for anything else. Hosts tell
  of the drag with `Window.dragFiles` and `Window.dragFilesExit`; a test with
  `Window.dragFiles("id")`.
- The weather's line above the hours says when the rain it speaks of is tomorrow's: "Rain likely
  around 11:00 tomorrow", where an afternoon used to read "around 11:00".
- `kpui-core` on Android: a canvas that draws hundreds of small things a frame costs less. A
  single straight stroke (`PaintScope.line`, a streak of rain) is drawn as a pill turned
  into place and an evenly rounded box as one, without a path object of Android's each; and
  a blurred circle or a blur thinner than four pixels on the screen (a drop, a streak of
  light) is drawn from a kept picture too, where so far only the wide ones were.
- `kpui-core`: the semantics of a window are no longer built again for a frame in which nothing
  but a canvas that moves by itself (`PaintScope.nextFrame`) was painted: with a screen reader
  or another accessibility service on, drifting clouds had the whole tree built and compared
  for each of their frames. `Window.semantics()` returns the same tree for such frames.
- `kpui-core` on Android: `AndroidSceneRenderer.scale`, the device pixels a logical one is, which
  a host sets before it renders. A shadow whose blur is wide for its shape (a pill's, the soft
  shapes of `PaintScope.soft`) is drawn from a small kept picture of the blurred shape instead
  of being rendered off screen and blurred in every frame it moves in.
- `kpui-core`: `PaintScope.nextFrame(afterMillis)`, for a canvas that moves more slowly than the
  screen refreshes (`nextFrame(1000L / 24)`): between its frames it is shown from its kept
  picture. `PaintScope.inSight` says whether any of the canvas shows; out of sight `nextFrame`
  asks for no frame any more, so a spinner or a scene scrolled away no longer keeps the window
  drawing, and it moves on when the next frame finds it in sight.
- `kpui-core`: `Div.liveRegion(mode)` with `LiveRegion.Polite` and `Assertive`: a screen reader
  says what the element shows when it changes, without the user going there.
  `SemanticsNode.liveRegion`, `SemanticsTree.spokenText` and `SemanticsUpdate.live`; Android
  marks the node as a live region, the browser says it through an ARIA live region, the native
  Linux desktop through AccessKit. `kpui-components`: a snackbar's message is a live region.
- `kpui-core`: Tab in a popover's menu no longer scrolls the containers around its anchor:
  an entry below a short list scrolled the list, moved the anchor out of view and closed the
  menu. `ImageLoader` keeps a picture that alone is larger than `maxBytes` instead of loading
  it again on every frame it is shown.
- `kpui-core`: a one-line `textInput` without the focus shows the start of its text, as
  Android's and a browser's fields do, instead of the end where its caret waits; a tap puts the
  caret where it lands, and the focus from the keyboard brings the caret into view as before.
- `kpui-core`: `Div.keepScreenOn()` keeps the screen on while the element is shown, through
  `WindowHost.setKeepScreenOn` (Android's `View.keepScreenOn`, a screen wake lock in the
  browser) and `Window.keepsScreenOn`; `HeadlessWindow.screenKeptOn` for tests. The maps
  example's journey uses it instead of a callback of its own.
- `kpui-core`: a desktop window that is closed while the program goes on with others no longer
  throws `IllegalStateException: SkiaLayer is disposed`. A picture that finished loading or an
  animation's next step asked the layer for a frame between the frame's disposal and the event
  that tells of it; `SkiaDesktopSurface.requestFrame` and a closed `DesktopWindow` now ignore
  such requests.
- `kpui-gpu`: a text's soft shadow (`textShadow` with a blur) is drawn from blurred glyphs in
  the atlas, `GlyphAtlas.shadowTile(font, glyph, size, blur)`, one instance per glyph, and
  looks as Skia's and Android's does. Before, the WebGPU and WebGL renderers laid 17 faint
  copies of the sharp glyphs around the shadow's place, which showed as copies of the text
  under small text with a wide blur.
- `kpui-core`: `scrollPadding(top, right, bottom, left)` on `Styled` (`Style.scrollPadding`), as
  CSS's `scroll-padding`: a scroll container keeps what it brings into view, such as the caret
  of a field being written in, that far from its edges, clear of a floating button over it.
- `kpui-core`: `Div.onScrollWheel(fingers = false) { }` hears only a wheel or a touchpad. A
  finger's drag that starts on the element stays a drag (`onMouseMove`, `onMouseUp` with its
  speed) or scrolls a container around it; with the plain `onScrollWheel` the element counts as
  scrollable and takes the swipe as scroll events. The Maps example uses it, so one finger
  moves the map and only two zoom it.
- `kpui-core`: `rotate(degrees)` on `Styled` (`Style.rotation`) paints an element and what is
  in it turned around its middle, clockwise, without changing layout, as CSS's
  `transform: rotate()`. Input follows the picture: a pointer finds a turned element where it
  is drawn, and its handlers get positions, wheel deltas and drag speeds along the element's
  own axes. In a canvas, `PaintScope.rotate(degrees, around) { }` turns part of a drawing.
  Under it `Scene.pushLayer(opacity, scale, originX, originY, rotation)`,
  `SceneVisitor.pushLayer` with a rotation and `DrawOp.PushLayer.rotation`; the Skia and
  Android renderers turn the canvas, the GPU renderers (WebGPU on the JVM, Kotlin/Native and
  in the browser, WebGL 2, the CPU reference) turn the layer's picture, which holds only what
  was inside the window before the turn. `MouseEvent.position`, `ScrollEvent.position`,
  `deltaX`, `deltaY`, `PinchEvent.position`, `panX`, `panY` and `TouchEvent.position` are now
  `var`s that only the window sets. `kpui-gpu`: a layer's instance grows from 4 to 16 floats
  (`GpuFrame.LAYER_FLOATS`, `layerInstance`, `layerRotation`), and WebGL 2 now draws layers at
  another size, which it left out.
- `kpui-core`: `Mesh.roundedBox(width, height, depth, radius, color, segments)`, a box with
  rounded edges and corners, shaded smooth; as thick as twice the radius it is a capsule.
- The weather's scene is smoother and clearer, rounded models in pastel colours, and when it
  rains drops run down the glass in front of it (roadmap W5).
- The weather's page: the temperature in large thin type, the next hours on a card of glass
  over the scene with a curve through the temperatures and the chance of rain, rain that falls
  in the wind, drops on the glass that merge, and a choice of the weather the scene shows.
- The weather's scene in more detail and colour: a furnished room, a garden in flower, the
  person dressed, the train, the town and the park filled in (roadmap W5).
- `kpui-components`: `topBar(title, onBack, subtitle, leading, style) { actions }`, the 60 px
  bar at a screen's top with a round back button, a title that ends in an ellipsis, and the
  screen's actions at its end; style rules `topbar`, `topbar.title`, `topbar.back`. The
  messages and settings apps use it instead of their copies.
- `kpui-web`: screen readers in the browser (roadmap M8). `BrowserWindow` lays the window's
  semantics over the canvas as ARIA elements, so NVDA, VoiceOver and TalkBack read and operate
  a page as they do HTML. It is off until a screen reader presses the page's hidden "Turn on
  screen reader support" button, or the page sets `BrowserWindow.screenReader`.
- `kpui-core`: on Android, `KpuiView.isOverlay` for a view in a window over other apps (a
  service's `WindowManager` window): it no longer writes its own edges into the safe area that
  the app's activities read.
- `kpui-core`: on Android, an `OnApplyWindowInsetsListener` set on a `KpuiView` is asked too when
  the view reads its insets again because its window is back in front.
- `kpui-core`: a `translate` inside `animate { }`, `hover { }` and the other state styles moves
  the box itself (background, clip, hitbox) and not only what is in it.
- `kpui-core`: `scene3d` keeps what each call of `mesh`, `ground` and `softShadow` worked out
  and copies it in the next frame while the call, its mesh, the camera and the light are the
  same, so only what moves is lit again (roadmap K16); a canvas that is the root of its view
  now keeps its scene between frames as well. Make meshes once, outside the block.
- `kpui-core`: models and animations from files (roadmap K17). `Model3D.gltf(bytes)` reads
  glTF 2.0 (`.glb` or `.gltf`), which Blender and every other 3D tool exports: meshes with
  their materials' colours, the node tree, animations (translation, rotation, scale, morph
  weights; stepped, linear, cubic), skins and morph targets. `model.pose()` is a figure:
  `pose.rest().animate(model.animation("Walk")!!, seconds)`, with a `weight` to blend, and
  `scene3d { model(pose, transform, castsShadow = true) }` draws it. A file that cannot be
  read throws `ModelFormatException` with the reason. A material's picture (base colour
  texture) gives each vertex the colour where it points, with the sampler's repeating and
  `KHR_texture_transform`: a sheet of colour fields comes out exactly, a painted skin as
  finely as the mesh is cut.
- `kpui-core`: animated pictures (roadmap K17). `AnimatedImage.gif(bytes)` reads an animated
  GIF, and `img(animation)` plays it, at the file's own pace and as often as the file says;
  `img(animation, playing = false)` holds it still. Between two frames nothing is drawn, and a
  file with more pixels than `AnimatedImage.MAX_BYTES` plays with fewer frames. The reader is
  kpui's own, the same on every platform.
- `kpui-core`: animated WebP (roadmap K17). `AnimatedImage.webp(bytes)` reads one, lossy or
  lossless, with soft edges; `AnimatedImage.read(bytes)` takes a GIF or a WebP by its first
  bytes. The file's frames, places, times and blending are read in common code, each frame's
  pixels by Skia on the JVM and by Android's own decoder.
- `kpui-core`: Lottie animations (roadmap K17). `Lottie.parse(json)` reads what After
  Effects' Bodymovin and LottieFiles export, `lottie(animation)` plays it at the file's own
  frame rate, and `PaintScope.lottie(animation, frame)` draws a frame on a canvas. Read and
  drawn in common code on every platform: shape layers (paths, rectangles, ellipses, stars,
  groups, fills, strokes, trim paths, repeaters), solids, nulls and parents, precompositions,
  eased, held and curved keyframes, linear and radial gradients with their opacity, masks and
  track mattes, dashes, the ends and corners of strokes, and images that are in the file.
  Effects, blend modes and a mask's feather are not drawn yet.
- `kpui-core`: `PaintScope.path(path, PathPaint(...))` fills a path with a colour or a
  `PathGradient`, linear or radial, that lies where one says and not along the path's box, and
  cuts it by other paths (`PathClip`: inside any of some shapes, or outside of all of them;
  several clips cut together). `Scene.path` and `SceneVisitor.path` are the same for hosts; a
  renderer that does not override the latter fills the path with the plain colour, uncut.
- `kpui-core`: `Window.performHaptic(Haptic)`, touch feedback (roadmap K4): `KeyPress`,
  `LongPress`, `Tick`, `Drop`, `Confirm`, `Reject`, `TextHandleMove`. `KpuiView` plays them
  with `View.performHapticFeedback`; other hosts ignore them (`WindowHost.performHaptic`), and
  `HeadlessWindow.haptics` records them. A long press that is taken and a pager's snap to
  another page are felt by themselves. `View.performHaptic(Haptic)` plays one from code with no
  event at hand. The launcher example feels a drop that lands and a page it turns.
- `kpui-web`: the WebGL 2 renderer draws triangles with depths (3D in a canvas, K16) with a
  depth buffer too, so meshes that cut through each other meet where they cross without
  WebGPU as well; they go into a texture with a depth buffer of its own and onto the frame.
- `kpui-web`: touches in a page go to the window's common gestures (roadmap I4), as on
  Android: long press, double tap, two-finger pinch and touch text selection work in the
  browser too, and a fling decays as on the phone. Before, the page knew only taps and
  one-finger scrolling.
- `kpui-core`: a `TextInput` keeps its own keys and focus handling when a view calls
  `onKeyDown` or `onFocusChange` on it (roadmap K18). Before, the view's handler replaced the
  field's: with an `onKeyDown` for one key, Backspace, the arrows and the clipboard did nothing
  in the field. The caller's handler gets a key first, and what it passes on with `propagate()`
  is the field's; its focus handler runs after the field's own. `Div.onKeyDown` and
  `Div.onFocusChange` are `open` for it.
- `kpui-core`: `TextInput.selectAllOnFocus()` (roadmap K18): the field's text is selected
  whenever it takes focus by a key or from code, so that typing replaces it, as a rename field
  or "go to line" wants; a press that brings the focus puts the caret where it pressed.
- `kpui-core`: `FocusHandle`, focus from code (roadmap K18). A view keeps one and gives it to
  an element with `Div.trackFocus(handle)`; `focus()` moves focus there, at once or, for an
  element that only shows with the next frame, when it is painted; `blur()`, `isFocused` and
  `containsFocus` do and tell the rest. Focus stays with a handle's element when it comes back
  under another id. A popover that opens on an `autoFocus()` element gives focus back to where
  it was when it closes; before, it was lost (a `select` left its field without focus).
- `kpui-core`: soft keyboards drawn with kpui (roadmap K15). `Div.onTouch` takes each finger
  that comes down on an element by itself (`TouchEvent`, `TouchPhase`), several at once and
  without gestures; `Div.inputMethodArea()` and `Window.inputMethodArea()` name the part of a
  keyboard that covers the app; `Window.contentHeight(width)` measures the content's own
  height. On Android, `KpuiView.isInputMethod` makes the view work in an
  `InputMethodService` (no focus, no keyboard of its own, the height of its content) and
  `KpuiView.computeInsets` reports its keys from `onComputeInsets`.
- Android: a keyboard's Done in a single-line field hides the keyboard, as it does for an
  `EditText`; the field keeps its focus, and a tap on it brings the keyboard back.
- The weather's scene stands in 3D (roadmap W5 with K16): the house cut open with its
  furniture, a person with jointed limbs, the train past a town and the park, lit by the sun
  or the moon of the hour, lamps at night, fog and soft shadows; the sky and the weather stay
  2D.
- `kpui-components`: `navigationBar` is not laid out while the on-screen keyboard is up
  (`SystemAppearance.keyboardHeight` above zero), so it stays behind the keyboard instead of
  riding on top of it, and the page above gets its room.
- Depths for 3D in a canvas (roadmap K16). `kpui-core`: `Scene.triangles` and
  `SceneVisitor.triangles` take `depths`, one per corner, and `DrawOp.Triangles` has them;
  `scene3d` writes them, with each layer in a band of its own, so that its layers keep their
  order. `kpui-gpu`: `GpuFrame.DRAW_DEPTH_TRIANGLES` and `TriangleInstance.DEPTHS` (an instance
  is eight `vec4`s now); such triangles are drawn with a depth buffer of their own, so meshes
  that cut through each other meet where they cross, in `CpuRenderer` and with WebGPU on the
  JVM, natively and in the browser (`Shaders.DEPTH_TRIANGLE_FRAGMENT`). Skia, Android and
  WebGL 2 draw them in their sorted order as before.
- `uniformList { stickToBottom() }` shows rows added at its end in the frame that adds them,
  instead of after a blank frame.
- `boundsOf(id)` and `click(id)` on an element that is shown but takes no input say so,
  instead of reporting that there is no such element.
- `Text.id(...)` exists only to be an error: inside a text's block, `id(...)` used to name the
  element around the text where that one was in reach; now it says to put the text in a
  `div { id(...) }` or to find it by what it says.
- `HeadlessWindow.drag(...)` and `swipe(key, dx, dy)`: a finger's drag in tests, with the clock
  moving along. A fling no longer stops at a frame drawn at the same time as the one before.
- `kpui-native`: windows that are part of the desktop, such as a bar or a wallpaper, on Wayland
  compositors with wlr-layer-shell: `ApplicationScope.layer(LayerOptions(...))` with
  `LayerLevel`, `LayerEdge` and `LayerKeyboard`, `SdlWindow.resizeLayer`,
  `SdlWindow.setLayerInput` and `SdlWindow.setLayerKeyboard`. Their background may be
  transparent. Experimental; the example `examples/shell` is a desktop shell made with it.
- `kpui-native`: `delay` and `withTimeout` on `Kpui.uiDispatcher` are kept by the window's event
  loop, which sleeps until the next one is due. Before, each waited on a thread of
  kotlinx.coroutines that wakes ten times a second for as long as it is pending, so a program
  with a clock never let the processor rest.
- `kpui-native`: the first page of emoji in a window no longer sorts every installed font for
  each of them (70 emoji: 157 ms before, 3 ms now, without drawing them).
- `aspectRatio(width / height)` on `Styled` (`Style.aspectRatio`): a box with one side known
  gets the other from the ratio, as a page, a photo or a video needs.
- `kpui-web`: a character that no font of the page has (an emoji a person types, a name in
  another script) is drawn in the browser's own fonts, through a 2D canvas, instead of as a
  box. `WebFonts.browserFallback` turns it off.
- `kpui-web`: a phone's keyboard works in a page as it does in a field of the page. The
  hidden textarea of `BrowserWindow` holds the text around the caret of the focused field, so
  the keyboard corrects, suggests and capitalises from it, deletes before the caret, replaces
  a word it corrects and composes over a word that is already there; the field's `TextKind`
  says what it corrects and capitalises. A password is kept out of the page.
- `kpui-components`: `searchField(value, placeholder, onSubmit) { }`, a rounded text field with
  a magnifying glass and, while something is typed, a button that clears it; Escape clears,
  Enter calls `onSubmit`. Style rules `searchfield` and `searchfield.input`. `Icons.Search`
  joins the icons.
- `kpui-core`: `SettingsStore.observe(key) { value -> }` runs whenever the value under a key
  changes through the store, and `Entity.saved` properties follow their key: a value another
  screen writes there becomes theirs and redraws the views that read it, until the entity is
  released.
- `kpui-components`: `badge(count)`, a count ("99+" past `max`) or, without one, a dot that
  says something new is waiting; nothing at 0. Style rules `badge` and `badge.dot`.
- `kpui-core`: a button or row that merges what is in it into its label also takes the label of
  an element in it that only shows (no click, no focus), such as a badge's "3 unread".
- `kpui-components`: `progressCircle(progress)`, progress as a ring, and `progressCircle()`, an
  arc that turns while the time is unknown; `size`, `thickness`, style rule `progresscircle`.
- `kpui-core`: `PaintScope.frameTimeNanos` and `PaintScope.nextFrame()`, for a canvas that
  moves by itself: it paints again in the next frame without its view rendering again.
- `kpui-components`: `select(options, selected, open, onOpenChange) { option -> }`, one choice
  out of a list in a field that opens a menu with the chosen option checked; `label`,
  `placeholder` and `name`. Enter, Space or Alt+Down open it, Up and Down change the choice
  without opening it. Style rules `select` and `select.option.selected`.
- `kpui-core`: a popover that takes focus moves it to an element in it marked `autoFocus()`,
  before the first one that takes focus.
- `kpui-components`: `segmentedButton(options, selected) { option -> }`, one choice out of a
  few as segments of one rounded bar, all as wide as the widest or sharing the bar's width;
  `label` and `icon` per option. Left, Right, Home and End choose, and a screen reader hears
  radio buttons. Style rules `segmented`, `segmented.segment` and `segmented.segment.selected`.
- `kpui-components`: `datePicker(value, month, onMonthChange) { day -> }`, a day chosen on a
  month's calendar, with `today`, `min`, `max`, `firstDayOfWeek` and `names`; arrows, Page Up
  and Down, Home and End move the day, and a screen reader hears each day by its date. Style
  rules `datepicker`, `datepicker.header`, `datepicker.weekday`, `datepicker.day`,
  `datepicker.day.today` and `datepicker.day.selected`. `CalendarDate` counts days in common
  code (`epochDay`, `ofEpochDay`, `dayOfWeek`, `plusDays`, `plusMonths`), `DateNames` holds the
  words, and `Icons.ChevronLeft` joins the icons.
- `kpui-components`: `navigationBar` is not laid out while the on-screen keyboard is up
  (`SystemAppearance.keyboardHeight` above zero), so it stays behind the keyboard instead of
  riding on top of it, and the page above gets its room.
- `kpui-components`: the dark theme's `onAccent` and `onDanger` are dark (`#0F1218`, `#150A0A`),
  since white on its lighter accent and danger fills stays under WCAG AA's 4.5:1, and its
  `track` (`#34373F`) is no longer the colour of `border`. A disabled primary or danger
  button is drawn in `track` and `textMuted` instead of half transparent. `slider` takes
  `thumbSize` (16 px) and `showThumb` (true); without a thumb it is its bar alone, and in a
  dark theme the thumb has no ring. `Metrics.dropCorner` (4 px) is the nearly square corner of
  the drop shape (docs/LOOK.md), so apps take it from the theme.
- `kpui-web`: a browser without WebGPU draws with WebGL 2 instead of on the CPU.
  `WebGlRenderer` draws the GPU renderer's frames from the same shaders written in GLSL, with
  the instances in textures; `BrowserWindow` picks WebGPU, WebGL 2 or the CPU, in that order,
  says which (`renderer`, a `BrowserRenderer`) and takes `open(renderer = ...)` or `?webgl` and
  `?cpu` in the page's address to start further down. A lost WebGL context is built again
  when the browser gives it back. `drawsWithGpu` is true for WebGL too.
- Menus as desktop programs have them (the rest of roadmap A2). `kpui-components`:
  `MenuScope.submenu(label) { }` hangs a menu from an entry and keeps its own state; `item`,
  `action`, `submenu` and `MenuBarScope.menu` take a `mnemonic`, the underlined letter that
  chooses an entry in an open menu and, with Alt, opens a bar's menu from anywhere in the
  window; F10 opens a bar's first menu. `commandPalette` highlights the letters that matched.
  Style rule `menu.submenu`. `kpui-core`: `Div.onAccessKey(keys) { }` gives an element a key
  from anywhere in its window; `Text.underline(start, end, color)` and `Text.highlight(start,
  end, color)` mark part of a text; `popoverOnHover` has `lingerMillis`, and `Popover.show`,
  `hide` and `isShowing` open, close and ask about a popover that shows by itself. A popover
  beside an entry of a popover that is beside its anchor now goes to the same side.
- Popups move in and out instead of appearing and vanishing (roadmap I3b). `kpui-core`:
  `PopoverMotion` (`fade`, `shift`, `slide`, `None`) and `Popover.motion(...)` say how a
  popover comes in and goes out; one that is told nothing fades out of its anchor's side, a
  modal sheet or drawer slides, one shown on hover fades. A popover takes input from its first
  frame and none on its way out, where `Window.find` no longer lists it. `Easing.EaseIn`.
  `SystemAppearance.motion` (`MotionPreference`: `Full`, `Reduced`, `None`) is the system's
  wish for less motion, set on Android, in the browser and on the JVM desktop.
  `kpui-components`: `Theme.motion` (`Motion`) holds the motions of tooltips, menus, dialogs
  (and the command palette) and sheets (and drawers); `Motion.None` and `scaled` change all.
  `Theme`'s constructor and `copy` have the new parameter at their end.
- `kpui-components`: `snackbar(message, action, onAction)`, a short message at the bottom of its
  box with at most one action ("Moved to trash · Undo"), in the palette's colours turned round;
  it shows while it is in the tree, so the model decides how long it stays. `floating = false`
  lays it out in place. Style rules `snackbar` and `snackbar.action`. The notes and files
  examples use it instead of their own bars (roadmap step 5, the component set).
- Keeping a window's state across Android dropping it (issue #28): an activity made again
  after a configuration change it does not handle, and the process ended in the background.
  `kpui-core` has `SavedState` (plain values by key, as text with `encode`/`decode`) and
  `StateSaver`; `Window.saveState()` and `Window.restoreState()` keep where scroll containers
  and lists are, by the chain of element keys, and what each saver registered with
  `Window.keepState(key, saver)` writes. On Android `KpuiView` saves and restores it with the
  activity's views (`setKpuiContent` gives it an id) and has `keepState`. `kpui-components`:
  `Nav.saver(encode, decode, restore)` keeps a stack of screens. The example apps keep their
  screens: messages (the open conversation), gallery (album, tab and the photo shown), files,
  notes (the open note), clock and weather.
- `kpui-components`: navigation between an app's screens (the navigation library of the
  roadmap's step 5). `Nav<S>` is a stack of screens as plain values (`push`, `pop`, `popTo`,
  `replace`, `reset` for deep links); `navHost(nav) { screen -> }` shows the top one, slides
  screens in and out, and takes back (Android's button and predictive gesture, the mouse's back
  button, Escape) while there is a screen below. It comes from the example apps, which used it
  since U4. Each screen now draws into a column of its own inside the box that slides, so a
  screen's own styles (`relative()`) no longer undo the slide; style rules `navhost` and
  `navhost.screen`.
- The camera example also reads passkey sign-ins (`FIDO:/`, handed to the system as the phone's
  own camera does), two-step code keys (`otpauth://`, for an authenticator app), text messages,
  contact cards (vCard, MECARD) and calendar events from QR codes.
- The example apps ask before they delete: photos and videos (to the trash, for good, emptying
  the trash), files, notes, alarms, the calculator's history and weather places each get a
  dialog with Cancel first (`confirmDialog` in the apps' `Confirm.kt`).
- `kpui-core`: carets go by characters as a reader counts them. A letter with combining
  accents, an emoji of several code points (skin tones, families, keycaps) and a flag are one
  step of an arrow key, one click target, one press of Delete and never cut by a line break or
  an ellipsis, whatever glyphs the font has for them; Backspace takes a whole emoji but only
  the last mark of a letter; word steps and double clicks take a word's accents with it. New:
  `Graphemes` (`isBoundary`, `next`, `previous`, `floor`, `count`, `backspace`), Unicode's
  extended grapheme clusters with the data of Unicode 17.0, for code that keeps a caret of its
  own. `TextLayout.moveCaret`'s default steps by them too.
- `kpui-components`: `iconButton(icon, label)`, a round button with an icon and no text, as
  tall as a button and sized with `size` and `p` (the icon fills it inside its padding);
  `selected` draws the icon in the accent colour, `filled` fills it instead of outlining it.
  Style rules `iconbutton` and `iconbutton.selected`. The chat, notes, files, logs and
  calculator examples use it instead of their own, and their icon buttons now have a label for
  screen readers and keep the focus where it was (roadmap step 5, the component set).
- `kpui-components`: `navigationBar { navigationItem(label, icon, selected) { } }`, the bar at
  the bottom of a phone's screen that switches between an app's main pages: icons over short
  labels that share its width, the selected one in the accent colour. Style rules
  `navigationbar`, `navigationitem` and `navigationitem.selected`. The clock, phone, gallery
  and music examples use it instead of their own bars; the phone's and the music player's
  icons are drawn with the line the others have (1.8 instead of 2 and 2.2).
- `kpui-components`: `timePicker(hour, minute, part, onPartChange) { h, m -> }`, a time of day
  chosen on a dial as on a phone's alarm clock: the time in large type over a dial with the
  hours on two rings or the minutes; `part` (`TimePart.Hours` or `Minutes`) is controlled like
  the time. Up and Down change the focused part, and a screen reader gets two values. Style
  rules `timepicker`, `timepicker.part`, `timepicker.part.selected` and `timepicker.dial`. It
  comes from the clock example, which uses it for an alarm's time.
- `kpui-components`: `chip(label, selected)`, a small rounded button for one of a few choices
  side by side, filled with the accent colour while selected, with an optional leading icon.
  Style rules `chip` and `chip.selected`. The calculator's converter categories and scientific
  groups and the database client's tables use it.
- The camera example reads QR codes in the preview (links, phone numbers, e-mail, places,
  Wi-Fi, text) and offers to open or copy what they hold; the volume keys take a photo.
- `kpui-core`: a key binding's context can be a condition, as in GPUI's keymaps:
  `bind("ctrl-d", DeleteLine, context = "Editor && !ReadOnly")`, `"Editor || Terminal"`,
  `"Workspace > Editor"` (inside, however deep), and `"mode == insert"` or `"mode != insert"`
  for a context with a value, which an element gives itself with the new
  `keyContext("mode", "insert")`. `!` and `!=` speak of the whole focus path. A context that
  cannot be read fails when the binding is made. A key context's name may no longer contain
  `!`, `&`, `|`, `(`, `)`, `>` or `=`.
- The camera example records videos (with sound, a light, the self-timer and the volume
  keys), has an exposure slider beside the focus ring and a level with the grid; a swipe
  across the preview changes between photo and video, one up or down turns the camera.
- Chains take conditions: `applyIf(condition) { }` runs its block on the element when the
  condition holds and `applyNotNull(value) { }` when the value is there, and both return the
  element, so the chain goes on (`kpui-core`; GPUI's `when` and `when_some`). The spacing
  scale takes parts of a step: `gap(1.5f)`, `p(0.5f)`, `rounded(1.5f)` and the others
  (`kpui-components`).
- `kpui-core`: a terminal (roadmap K14). `Terminal` keeps a grid of cells with a scrollback and
  understands what `xterm` does (cursor moves, erasing, scroll regions, 16, 256 and 24-bit
  colours, the alternate screen, bracketed paste, mouse reports); `terminalGrid(terminal)`
  shows it, fits it to its box, and sends keys, typed text, pastes and the mouse to the
  program through `Terminal.onSend`. Running the program is the host's part.
- `kpui-core`: a `hidden()` element keeps the element state of what is inside it (scroll
  offsets, carets, a list's row heights) as long as it stays in the tree, even with no
  children, so content that shows again under the same id finds it. `navHost` uses it: a
  screen below the top shows as it was left (where it was scrolled to) when the screens above
  it close, while a replaced screen, or one pushed where another was, starts afresh.
- `kpui-core`: a terminal's cursor blinks while its grid has the focus, as a text field's
  caret does. A program that asks for a steady cursor gets one (DECSCUSR, private mode 12;
  `Terminal.cursorBlinks` says which), and `terminalGrid(terminal) { cursorBlink(false) }`
  keeps it steady whatever the program says.
- `kpui-core`: a terminal grid draws line-drawing and block characters itself (U+2500 to
  U+259F, but for the three diagonals) instead of taking them from the font: frames, tables
  and bars have no gaps between rows or cells and sharp lines at every scale.
- `kpui-core`: a terminal wraps its lines anew when its width changes, the scrollback's too:
  a narrower one loses nothing, a wider one joins what it broke, and the cursor stays on its
  character. `Terminal.resize` cut the lines before. The alternate screen is still cut, and a
  grid drops its selection.
- `textDirection(TextDirection.Rtl)` mirrors the boxes too: a row fills from the right,
  start and end of `justify` and `items` swap sides, a grid's first column is the rightmost,
  and left and right swap in paddings, margins, borders, corners and absolute insets.
  `LayoutNode.rtl` says so to the layout engine.
- `TextSpan.hover { }` and `TextSpan.active { }`: a link inside a text looks its own way while
  the pointer is over it and while it is pressed, on every line it is on, without its view
  rendering again. The gallery's link shows it.
- Popups can grow into place (the rest of roadmap I3b). `kpui-core`: `PopoverMotion.grow(in,
  out, from)` fades and grows a popover from a part of its size out of the side that faces its
  anchor, or around its middle; `Scene.pushLayer(opacity, scale, originX, originY)` and
  `SceneVisitor.pushLayer` with the same arguments draw a layer's picture at another size;
  `DrawOp.PushLayer` carries them. `kpui-gpu`: `GpuFrame.layerScale`, `layerOriginX` and
  `layerOriginY`. `kpui-components`: `Theme.motion` lets menus unfold from 95 % and dialogs grow
  from 96 % instead of travelling a few pixels.
- `SystemAppearance.keyboardHeight`: how much of the safe area's bottom the on-screen keyboard
  takes (Android; zero elsewhere), for screens that keep their layout under the keyboard. The
  launcher example's home screen does, while a folder's name is edited above it.
- The launcher example moves apps aside for a widget: one dragged onto apps lands there, and
  the apps move on in reading order into the page's free cells (shown while the finger rests);
  one added from the picker takes the top of the page shown, before it goes to another page.
  The weather example has a 2×1 widget, the temperature and the place in one row.
- The launcher example asks before "Remove page" takes a page, and says how many apps and
  widgets go with it.
- The launcher example places widgets narrower than the page (a 2×2 left, in the middle or
  right, with apps beside it), and the weather example's small widget is such a 2×2.
- `kpui-native` on Windows (roadmap M6 part 6): built on a Windows machine with
  `-Pkpui.allNativeTargets` against MSYS2's libraries, it has a `mingwX64` target whose SDL
  windows draw with WebGPU through their `HWND`; the native gallery runs there. Releases, built
  on Linux, do not publish it yet. No change to the public API.
- `kpui-wgpu`: `KPUI_RENDERER=gpu` draws desktop windows with WebGPU on Windows too, into the
  AWT canvas's `HWND` (roadmap M5b). It needs
  `--add-exports=java.desktop/sun.awt.windows=ALL-UNNAMED` there, besides the `--add-opens`
  of `java.awt` that Linux needs as well. No API changed. The jar carries the wgpu-native
  library of the machine that built it, so on Windows it draws when built there.
  `KPUI_WGPU_BACKEND=dx12` (or `vulkan`, `metal`, `gl`; the property `kpui.wgpu.backend`)
  makes wgpu draw with that graphics API instead of the one it prefers.
- `kpui-core`: stretches of a text in their own look. `text("Saved 12 files").span(6, 8) { bold() }`
  and `text { append("Read "); span("the guide") { textColor(accent); underline() } }` give a
  part of a `Text` its own colour, weight, slant, family, underline, strikethrough or
  background (`TextSpan`); the text stays one paragraph that is shaped once and wraps where a
  line is full. `Text.content` grows with `append`. For text systems: `StyleRun` and
  `TextSystem.layout(text, style, runs, ...)`, whose default draws one look (experimental).
  A span with `onClick { }` is a link inside the text: clicks and taps on its characters, a hand
  for the pointer, Tab and Enter, a focus ring; `id(key)` names it for `window.click(key)`.
- `kpui-core`: paragraphs that run right to left. `textDirection(TextDirection.Rtl)` (inherited,
  `TextStyle.direction`) starts a paragraph at the right edge: start is the right side, the
  ellipsis is at the left, a one-line text field keeps its text at the right; `Auto` goes by
  each paragraph's first letter. `TextShaper.shape` has a variant with `rtl` (the default
  ignores it), `TextLine.isRtl` says which way a line runs. The spaces a line ends in now take
  the paragraph's direction after a right-to-left word too (Unicode's rule L1).
- `kpui-core` (Android): `renderBitmap(width, height, density) { view }` draws a view once,
  without a screen, into a bitmap, for pictures that leave the app: home-screen widgets (whose
  `RemoteViews` carry bitmaps), notifications, images to share. Experimental.
- Every example app has a feedback button: a form for a wish or a bug that opens as a filled-in
  issue of the project, to look over and send.
- `PaintScope.soft(bounds, color, blur)`: a soft, fully rounded shape whose edge is blurred, for
  glows, haze and clouds in a `canvas`, which quads with falling alpha showed as rings. Drawn
  as the shadow of a box of no area, so every renderer has it already.
- The notes' editor has a round insert button that unfolds into a Markdown menu (headings,
  lists, quote, code, link, divider) and a Components menu (checklist item, table, toggle
  list, callouts), in place of the bar's single "Insert".
- The camera example's shutter sound can be turned off, and stays off on a silenced phone;
  only where the law wants it does it always sound.
- `Window.pickFiles` and `Window.shareFiles` (roadmap K5): picking files through the platform's
  picker (Android's document picker, a Swing file chooser on the desktop, SDL's file dialog on
  native), each answer a `PickedFile` with name, size, type and readable bytes; sharing files
  out through the system's chooser (on Android staged read-only through a `KpuiShareProvider`),
  and `AndroidFiles.received` hands an app the files another app shared to it.
- `kpui-core`: 3D in a canvas (roadmap K16). `PaintScope.scene3d(camera, lighting) { mesh(m, transform) }`
  draws `Mesh`es (built with `Mesh.box`, `plane`, `cylinder`, `cone`, `sphere`, `lathe`,
  `extrude`, put together with `add`) placed by a `Transform3D`, seen through a perspective
  `Camera` and lit per vertex by `Lighting` (a sun, ambient light, `PointLight`s and `Fog`);
  `ground` and `softShadow` lie under the rest. Common code transforms, lights, culls, clips
  and sorts the triangles back to front and writes them as one new scene operation,
  `Scene.triangles` (`DrawOp.Triangles`, `SceneVisitor.triangles`, which a renderer of its own
  now implements), drawn by Skia and Android with `drawVertices` and by the GPU renderer with
  a triangle pipeline (`GpuFrame.DRAW_TRIANGLES`, `TriangleInstance`, `Shaders.TRIANGLE_*`).
  A `scene3d` benchmark turns 5000 lit triangles; the gallery has a 3D section.
- `kpui-core`: shadows cast in 3D (roadmap K16). `mesh(m, transform, castsShadow = true)` lays
  the mesh's outline flat on the ground along the sun, opaque inside a layer with the opacity
  of `Lighting.shadows` (`CastShadows(color, groundY)`), so that overlapping shadows are no
  darker; they grow and fade as the sun sinks, vanish below the horizon and fade with the fog.
  Layers of `mesh` now go from -64 to 63. `CastShadows(softness = ...)` gives them rims that
  fade outwards, wider the higher the edge that casts them, so they stay sharp where a thing
  touches the ground. The gallery's house and tree cast theirs, and the `scene3d` benchmark
  measures the ring with its shadows.
- The calculator shows its scientific keys upright on request, one group at a time (Trig,
  Powers, Log, More), with "2nd" for the inverse angle functions, "hyp", `log₂`, `nCr`, `nPr`,
  `mod` and "Rand", and has a programmer's mode: 64-bit whole numbers in hexadecimal,
  decimal, octal and binary with the bitwise operators and the shifts.
- `kpui-core`: `TextInput.onEnter { event -> }` hands Enter in a text area to the app before
  it becomes a line break. The `EnterEvent` carries the text and the selection, and
  `event.replace(start, end, text)` edits it once, while the handler runs, with the caret
  after the edit. Like every handler it takes the event; `event.propagate()` leaves the break
  to the field. A soft keyboard's Enter, which commits a line break, arrives the same way.
- `kpui-core` (Android): `KpuiView.addPlatformView(key, view, inPlace = true)` draws a native
  view where its `PlatformView` lies among kpui's elements, inside their clips and layers,
  instead of above the whole canvas, so what kpui paints later lies over it (roadmap K12). For
  views that draw into the window, such as a `TextureView` with a video or a camera's preview;
  the gallery's videos now take the whole screen with their controls over them.
- The files example shows pictures and videos as previews, in their rows and as wide cards
  among the recent files, from the system's thumbnails on Android.
- A camera example (APPS-ROADMAP.md, W6), photos for now: Camera2 into a `TextureView` drawn
  in place (K12) with the grid, the focus ring and the zoom steps over it, flash, self-timer,
  front and back, and other apps' `IMAGE_CAPTURE`.
- `kpui-core`: `Div.onPressCancel { }` tells the elements of a press that it ended without a
  release (it became a scroll or a pinch, a native view took it, or Android sent
  `ACTION_CANCEL`). The launcher uses it: a pull of the drawer that the system took away left
  the home screen half faded, like a pale veil, until the drawer was opened once.
- A files example (APPS-ROADMAP.md, W4): the phone's storage with recent files, categories,
  folders with a path bar, sorting and a search, a selection to share, copy, move, rename and
  delete, and a trash with undo; on Android with access to all files, opening and sharing
  through a provider of its own.
- `kpui-core`: `NotificationStyle.Chronometer(base, countDown)` shows a clock that the system
  counts in the notification, up from `base` or down to it, so a stopwatch or a timer needs no
  code running to show its time. The example clock app (W1) uses it.
- `kpui-core`: `TextInput.password()` hides what is typed: every character shows as a dot,
  copy and cut do nothing, a double click or a word step takes the whole text, and screen
  readers read the dots. Input methods learn it from the new `TextKind.Password`; on Android
  `KpuiView` asks for a password field without suggestions or personalised learning, so the
  keyboard neither shows nor remembers it.
- A weather example (APPS-ROADMAP.md, W5): the weather now, the next 24 hours and ten days,
  with humidity, wind, UV and the sun's times, for the phone's place and places found by name,
  from Open-Meteo without an account; each forecast is kept, so the app opens offline and says
  how old it is.
- `kpui-core`: `TextInput.includeComposition()` reports what an input method is still composing
  through `onChange` too. Android's keyboards compose every word until a space commits it, so a
  search field that filters as one types needs it; the command palette uses it, and the example
  apps' and the editor's search fields do.
- The notes example reads Markdown: a reading view with headings, lists, checklists ticked by a
  tap, quotes, code, tables, pictures and inline bold, italic, code and links; "Insert" adds
  such blocks while writing; and a presentation mode shows a note as slides, one per section,
  turned by a tap, a swipe or the arrow keys (APPS-ROADMAP.md, W3).
- The notes example gains Notion-like blocks (APPS-ROADMAP.md, W3): its editor shows a table
  block as a grid of cells, with keys under it for rows and columns, and a callout
  (`> [!NOTE]`, GitHub's alerts) shows as a card in its kind's colour with an icon, in the
  reading view and the presentation.
- The notes example folds toggle lists (APPS-ROADMAP.md, W3): in the reading view and the
  presentation, an item with deeper items under it hides them on a tap of its chevron, on
  screen only, the file keeping the list as it is written; "Insert" adds the pattern. It also
  reads `==highlight==` as a wash behind the words, kept in the file as it is written.
- `kpui-core`: `Text.singleLine()` keeps a text on one line and makes it exactly as wide as its
  characters, where other texts round their width up to a whole pixel. A row of such texts puts
  each character where one text of them all would: the editor's code, coloured token by token,
  no longer drifts to the right of its caret and selections.
- `kpui-core`: conversations in notifications are conversations to the system.
  `NotificationStyle.Conversation` takes a `key`, which on Android 11 and later publishes a
  long-lived conversation shortcut, so the shade lists it among conversations and the user can
  change it on its own in the system's settings, and an `icon`; `NotificationMessage` takes
  the sender's picture (`senderIcon`). `Notifications.openSettings(channel, conversationKey,
  conversationName)` opens the system's settings of a channel or of one conversation, which
  on Android 11 and later gets a channel of its own there (`RecordedNotifications.settingsOpened`
  lists the calls in tests). The messages example answers from its notifications
  with them (APPS-ROADMAP.md, S5).
- `kpui-core`: settings and secrets (roadmap K7). `Kpui.settings` keeps a few values between
  runs, by key and in stores by name, with typed calls (`int`, `boolean`, `lines`, ...);
  `Entity.saved(key, initial)` is a `state` property kept there. `Kpui.secrets` keeps tokens
  and keys encrypted: in the Android Keystore, and in the Linux desktop's Secret Service. Android
  needs no setup (`KpuiInitProvider` in kpui-core's manifest); a desktop program calls
  `DesktopStorage.install(app)`. Hosts are experimental: `SettingsHost`, `SecretsHost`,
  `AndroidSettingsHost`, `AndroidSecrets`, `FileSettingsHost`, `SecretServiceSecrets`, and
  `MemorySettingsHost` and `MemorySecrets` for tests.
- The editor example keeps its undo history when Android ends the process (roadmap EM2):
  `Document.encodeHistory` and `restoreHistory`, written on pause next to the open files.
- The editor example opens projects on another machine (roadmap EM4): `--serve` serves a folder
  and its language servers, and the phone (or `--remote=` on a desktop) edits it with the
  desktop's diagnostics and completion.
- `kpui-core`: `ZoomPan` and the `zoomPan` builders (roadmap K9): a container a pinch zooms and
  a drag pans, as a photo viewer's picture. The pinch zooms about the point between the fingers
  and stops at 1 and `maxZoom`, a double tap zooms one step about the tap and a second goes
  back, a drag pans and rubber-bands past the edges, and a lift glides the picture back to
  where its content covers the box. At a zoom of 1 the drag belongs to the container around it;
  zoomed in, it hands the press to a `pager` there once the picture's edge is reached, and the
  pager adopts it where the finger is.
- `kpui-core`: `Styled.translate(x, y)` moves an element's paint from where it is laid out, as
  a pressed tile sinks a pixel; what a press grabs moves with it. Inside, the pager and the
  zoom paint their children moved and scaled the same way, without laying them out again, and
  views kept in their cache move with them. `Style` gains `translateX` and `translateY` as its
  last properties.
- `kpui-core`: `Pager` and the `pager` builders (roadmap K11): pages side by side that a drag
  follows and a fling turns, as a launcher's home pages or a photo viewer's pictures. Only the
  pages near the shown one are built, as a list's rows are, and the page index is controlled
  state: a `page` set from outside jumps there, a release reports the page it decided on, and a
  caller that refuses the report sees the pages go back. A flick turns one page, a slow release
  keeps the page the position is more than half into, and the glide there follows the finger's
  speed; past the first and the last page the drag stops at the edge. Each page is a column as
  tall as the pager, and so is a `zoomPan`: what they hold with `flex1()` fills them.
- `kpui-core`: real input methods on Android (roadmap M7, part 2). `KpuiView` gives keyboards
  a normal text field instead of a password-like one, so suggestions, autocorrection, gesture
  typing and Japanese or Chinese keyboards work: what they compose is shown underlined in the
  field, they read the text around the caret and edit it, and their candidates go next to the
  caret. The common calls for that are `Window.imeText` (`ImeText`), `setImeSelection`,
  `setCompositionRange`, `deleteSurroundingText` and `finishComposition`. A press on an element
  with `keepFocus()` inserts what is composed first, so a send button finds the last word in
  the field's value; a commit of nothing deletes the selection it replaces. Text areas ask for
  a capital letter at the start of sentences. On the JVM, input methods can read the committed
  text for reconversion.
- `kpui-core`: text on Windows and macOS. `fontFamily("monospace")` (and `serif`,
  `sans-serif`) finds the system's fixed-width font there (Cascadia Mono, Consolas, Menlo)
  instead of falling back to the proportional UI font, which put the editor's caret and
  clicks in the wrong column. A strikethrough is as thick as the font says
  (`FontMetrics.strikeoutThickness`, new), no longer as thick as its underline: Segoe UI's
  and Arial's are thinner. In fonts with a leading (Helvetica Neue, Arial) a line is as tall
  as in a Skia paragraph, a pixel taller than before. Found by the new Windows and macOS
  workflow.
- `kpui-core`: screen readers read texts an element draws itself, with lines (roadmap E4,
  part 2): `Div.accessibilityText { }` gives the text, selection, caret positions and line boxes
  (`AccessibilityText`, built with the element's size in `AccessibilityTextScope`), and
  `onAccessibilitySelect` and `onAccessibilitySetText` take back what a screen reader sends.
  `SemanticsText` has lines (`lineCount`, `lineStart`, `lineEnd`, `lineOf`, `lineBounds`);
  AccessKit gets a multi-line text input with a run per line, AWT `MULTI_LINE` and
  `AccessibleExtendedText`. New roles `Tree`, `TreeItem` and `TabList`, and `selected`,
  `expanded` and `level` on elements and `SemanticsNode`; a focused list, tree or tab list
  passes the screen reader's focus to its selected row. `kpui-components`: `tree` and `tabBar`
  use them.
- `kpui-core`: notifications in the system's status bar and shade (roadmap K6).
  `Kpui.notifications.post(Notification(...))` with a `NotificationChannel`, buttons
  (`NotificationAction`, with a text field for a reply), and a text, conversation or call
  `NotificationStyle`; what the user does comes back to `Kpui.notifications.onResponse(channel)`.
  On Android `AndroidNotifications` shows them (installed by `KpuiView`, or by the app where its
  process starts); `RecordedNotifications` keeps them for tests. Other platforms post nothing yet.
- `kpui-wgpu`: the jar carries the licenses of the wgpu-native library it bundles, under
  `META-INF/licenses/wgpu-native/`.
- The editor example completes names without a language server (roadmap EM3): the names of
  the open files and the language's keywords, also while a soft keyboard composes a word. It
  lists a file's declarations (Ctrl+F12) and jumps between brackets (Ctrl+Shift+M).
- The messages example sends and fetches MMS (APPS-ROADMAP.md, S4, first part): pictures from
  the photo picker with a text, group conversations, and announced messages fetched, stored and
  acknowledged; voice messages play in their bubble. The MMS PDUs are built and read in common
  code (`messages/Mms.kt`).
- The messages example records voice messages and sends videos and files (APPS-ROADMAP.md, S4,
  second part): a mic button in the composer records with a bar that shows the running time,
  cancel and stop, and as long as the message still has room for (three minutes at most); a
  video from the photo picker shows a frame of itself with its length and opens in the viewer;
  any other file goes as a part of the MMS. An attachment larger than one MMS takes is refused
  with a word above the composer, and a message the network would not take comes back to the
  composer instead of going without it. An MMS that asked for a delivery report turns
  "Delivered" when the network's M-Delivery.ind arrives, and the phone learns its own number
  from the "to" of the MMS it receives once two senders named it, so group messages find
  their conversation.
- `kpui-core`: a drawer and system gestures (roadmap EM2). `Placement.Start` lays a popover
  along the window's left edge, as tall as the window; it slides in, and when it is modal and
  dismissible a drag to the left closes it, as a sheet's drag down does. `Div.systemGestureExclusion()`
  keeps the system's own edge gestures (Android's back swipe) off an element, so the app gets
  the touch there; the window tells hosts through `WindowHost.setSystemGestureExclusion`, and
  `KpuiView` passes it to Android. A `Placement.Top` popover that is too tall to fit below its
  offset moves up. `kpui-components`: `drawer` (style rule `drawer`) and `edgeSwipe`, a strip
  that opens one with a swipe from the left edge. A finger's tap now opens or folds a `tree`
  row at once, and on a phone the `commandPalette` fills the window above the keyboard.
- `kpui-core`: elements other than text fields can tell input methods what text they hold
  (roadmap EM1, for the editor's code view): `Div.imeEditable(ImeEditable)` gives the text
  around the caret, selects, composes a word again and deletes around the caret, and
  `ImeText.offset` lets a long text give only the part near the caret; the window's calls take
  offsets in the whole text. `TextKind` says what an element takes, and `Window.focusedTextKind`
  tells hosts: on Android `TextKind.Code` asks the keyboard for no corrections and no capitals,
  keeping suggestions and gesture typing. `Popover.anchorIn { bounds -> rect }` anchors a
  popover to a place inside its element that is found each time it is painted, such as a caret
  in text that scrolls. On Android, hardware keys with a character are named by it, as on the
  desktop, so Ctrl+/ and the like reach shortcuts; Insert is named too.
- `kpui-components`: `textToolbar(actions)`, the toolbar a text field shows over a finger's
  selection, for editors of their own.
- `kpui-core`: a keyed `list` scrolled to its very top stays there when items are inserted
  above, and shows them, as an inbox or a feed does; before, it kept its first item at the
  top edge and what came in was out of view. Lists that start at their end or stick to the
  bottom keep their item as before, since what comes above there is older.
- `kpui-core`: on Android, a result asked for with `window.ask(ActivityResultRequest(...))` keeps
  the access to the pictures or files it carries; before, a photo picker's grant ended with the
  request's activity, and every picture after the first could no longer be read.
- `kpui-core`: desktop windows follow the screen's scale on Wayland desktops that leave
  XWayland windows unscaled (Hyprland with `xwayland:force_zero_scaling`, KDE's "apply scaling
  themselves"), where AWT reports 1; the scale comes from the compositor, fractional ones
  included. `KPUI_SCALE` (or the property `kpui.scale`) sets a scale by hand, and
  `desktopScale(component)` tells a `DesktopSurface` the scale to draw at.
- `kpui-core`: a view whose `render` returns an element that is already a child of another
  element now fails with an error that names the cause, instead of being drawn twice. This
  happened to views declared as `object : View()` inside a builder block, whose `div { }`
  added to the block's element; declare such views as classes.
- `kpui-core`: `Entity.observe` and `subscribe`, and cancelling what they return, are safe from
  any thread; two threads at once could lose one's observer. Where threads wait for each other
  inside kpui (entities shown by windows on several threads, changes reported from background
  threads), a waiting thread sleeps instead of spinning, which on Android could keep a
  background thread from finishing for as long as the UI thread waited for it.
- `kpui-core`: `icon(svgPath)` in a frame gives every icon made from the same data the same
  `Path`, which the window parsed once, instead of a new one in every render. The renderers
  build their own path, and the GPU atlas its mask, once per icon instead of after each render.
  An icon's path is therefore not to be changed; `icon(path)` takes a path of one's own.
- `kpui-core`: a model that many views read (a selection all rows of a long list look at) costs
  a window the same per view however many there are; adding and dropping such views searched
  all of them, which with 50 000 rows took three to four times as long.
- `kpui-gpu`: `GlyphAtlas` forgets paths that cover no pixel a few frames after they were last
  drawn; before, it kept each of them, and so every empty path a canvas made, for good.
- `kpui-core`: `Path` keeps its coordinates in a `FloatArray` instead of a list of boxed
  numbers, and is read with `verbCount` and `verb(index)`, `coordinateCount` and
  `coordinate(index)`. `verbs` and `points` are deprecated read-only views of them (they were
  `ArrayList`s, whose changes bypassed `revision` and `platformPath`, so renderers kept drawing
  the path as it was): code that added to them builds the path with `moveTo`, `lineTo` and the
  others instead.
- `kpui-components`: a `slider` that is given a height (`style = { h(44.px) }`, a finger's size)
  keeps its thumb on its bar. The bar went to the middle and the thumb stayed near the top.
- `kpui-gpu`, `kpui-native`, `kpui-wgpu`, `kpui-web`: an area of one colour with straight edges on
  whole pixels, which most of a window is, is drawn without working out its corners, its border and
  its clip for each pixel. Scrolling takes the graphics unit less time.
- `kpui-core` on Linux: a window on a workspace that is not shown no longer holds up its program
  on Wayland. Every frame waited there for a screen that never came, about a second each on the
  event thread, so a program that was started unseen loaded its data at that pace. Such a window
  now draws four frames a second at most and does not wait for them.
- `kpui-core`: `Path.svg` says that a number behind `z` is a mistake (`IllegalArgumentException`), as
  for any other. It never ended and took all memory.
- `kpui-core`: a tab in a text is a gap up to the next stop, one every eight spaces, as in a
  browser. So far it was drawn as the box of a missing glyph.
- `kpui-core`: a `list` made again while its box gets lower, as in a view that reads `windowSize()`
  when a phone is turned on its side, keeps its place. It jumped to its end if all its rows had
  fitted in the height before.
- Examples: the music player is gone, a made-up library in the looks of the well-known streaming
  apps, since it was no part of the family the other apps are and nothing was measured with it.

## 0.1.0

The first release. kpui is a UI framework in the style of GPUI with the ergonomics of Jetpack
Compose, for the desktop (JVM and Kotlin/Native) and Android.

### Libraries

- `kpui-core`: views and entities with `state`, elements and the Tailwind-like styling DSL in
  blocks or chains, flexbox layout, input (mouse, keys, touch on Android, IME composition),
  text shaped in common code, scrolling, `uniformList` and `list` for rows of any height,
  popovers, typed actions with keymaps, window size classes, themes and inherited values, the
  inspector, finding elements and a virtual clock for tests, semantics for screen readers
  (`role`, `label`, `valueText`, `checked`, `onAccessibilityAction`; TalkBack on Android), and
  the desktop (AWT and Skia) and Android hosts. Targets: JVM desktop, Android (API 24+), Linux,
  macOS and Windows on Kotlin/Native, and the browser (Kotlin/Wasm) for common code only, with
  no browser host yet.
- `kpui-components`: theming in three layers (palette, style rules, instance) and buttons,
  checkboxes, radio buttons, switches, sliders, text fields, progress bars, cards, menus, a menu
  bar, context menus, tooltips, dialogs, sheets and a command palette.
- `kpui-gpu`: the GPU renderer's common part: batching a scene into instances, the glyph atlas,
  and a CPU reference of the shaders.
- `kpui-wgpu`: the WebGPU backend for the JVM, through wgpu-native and Java's foreign function
  interface (Java 22 or later, Linux).
- `kpui-native`: Kotlin/Native on Linux: text with HarfBuzz, FreeType, fontconfig and ICU, an
  SDL3 window host and a WebGPU renderer.

### Since the libraries were first described

What came in between that description and the release itself.

- `kpui-core` and `kpui-components`: text that can be selected and copied but not edited
  (roadmap I5, part 2). `selectableText(...)` in the components, `readOnlyText(...)` in the
  core, is a `TextInput` with `isReadOnly`: it wraps like a text, a mouse selects by dragging
  or a double click and copies with Ctrl+C, and a finger selects a word with a long press, with
  the handles, the magnifier and a toolbar to copy or select all. It shows no caret, opens no
  soft keyboard, Tab passes it by, and a screen reader reads it as text (inside a button, as
  part of its label). Style rules `selectabletext`, `selectabletext.handle` and
  `selectabletext.magnifier`.

- `kpui-components`: `splitPane` (two panes and a divider that the mouse, a finger or the
  arrow keys move, controlled through `size`/`onResize` within `minSize` and `maxSize`),
  `tabBar` with `tab` (selected underline, a dot for unsaved changes, a close button and
  middle click), and `tree` with `TreeRow` (a virtualised tree of the rows the caller
  flattens, walked with the keys like a file manager). Style rules `splitpane`,
  `splitpane.divider`, `tabbar`, `tab`, `tab.selected`, `tab.close`, `tree`, `tree.row`,
  `tree.row.selected`. They come from the editor's IDE shell (roadmap E2).

- `kpui-core`: `PaintScope.layout(content, style)` lays out a text without drawing it, so a
  `Canvas` can measure what it draws next to text: the code editor (roadmap E1) places its
  carets and selections with it.

- `kpui-core`: a `uniformList` moved by its `ScrollHandle` (`scrollTo`) showed the rows of
  where it had been until something else asked for a frame, since the offset is applied while
  the list is painted, after it chose its rows. It now builds the rows for its new place in the
  next frame by itself.

- `kpui-core`: `margin: auto` (roadmap L3). `mAuto()`, `mxAuto()`, `myAuto()`, `mtAuto()`,
  `mrAuto()`, `mbAuto()` and `mlAuto()` take free space in flex lines before `justify`, place
  an item across its line instead of stretching it, centre a child of a block up to its
  `maxW`, in its grid cell, or between the insets of an absolute box. `Style.margin` keeps an
  `auto` side as NaN.

- `kpui-core`: on Android, `KpuiView` no longer shows the system's default focus highlight.
  After any key press (a stylus button, a keyboard) Android laid a translucent white over the
  whole view, and since the view keeps its focus in touch mode it stayed until the next
  configuration change: a launcher over the wallpaper looked washed out. kpui draws its own
  focus rings.

- `kpui-core`: on Android, `SystemAppearance.safeArea` follows the `KpuiView` in front. Every
  activity of a process wrote its insets there, so one left behind with its keyboard open could
  leave the keyboard's room in the safe area of the one in front: a launcher showed its dock in
  the middle of the screen. A view now writes them only while it is in front, and again when
  its window gets the focus back.

- `kpui-core`: grid layout (roadmap L1). `grid()`, `gridCols(…)`, `gridRows(…)` and
  `gridAutoRows(…)` take tracks (`GridTrack`): lengths, `auto`, `Fr` (`1.fr`) and `MinMax`
  (`minmax(0.px, 1.fr)`); `gridCols(3)` makes three equal columns. Children are placed row by
  row, or with `colStart`, `rowStart`, `colSpan`, `rowSpan` and `colSpanFull`, and aligned in
  their cells with `items*`/`self*` and the new `justifyItems*`/`justifySelf*`. `Display` has
  `Grid`, `Style` the matching properties, and `Length` is now a `GridTrack`.

- `kpui-core`: `textArea(value, onChange)`, a `TextInput` of several lines (roadmap I1). Enter
  breaks the line, Ctrl+Enter (Cmd+Enter) calls `onSubmit`; Up and Down keep the caret's
  column across shorter lines; Home and End act on the line on screen, Ctrl+Home and Ctrl+End
  on the text; Page Up and Page Down move by the visible height. Lines wrap at its width unless
  `wrap(false)`; it is `minLines(...)` tall and grows with its text up to a height or maximum
  height, then scrolls and keeps the caret in view. Pasted and typed line breaks are kept, as
  `\n`. On Android the soft keyboard offers a line break instead of "done". `TextLayout` gains
  `lineAt`, `lineStart`, `lineEnd`, `lineTop` and `lineHeight`, with one-line defaults, and
  `Window.acceptsMultiLineText` tells a host that the focused editor takes several lines.

- `kpui-components`: `textArea(value, placeholder, minLines = 3, ...)`, a text area with the
  look of `textField`; it follows the `textfield` style rules, then `textarea`
  (`StyleSheetBuilder.textArea { }`).

- `kpui-core`: an animated style (`animate`, `Window.animate`) whose target changes again within
  50 ms of its last change takes the new target at once, so a value driven continuously keeps
  up: `progressBar` no longer trails behind a dragged slider. A single change still glides, and
  so does a glide after changes with no duration (a panel that followed a finger and settles).

- `kpui-core`: a finger closes the popovers it touched outside of when it lifts, no longer when
  it lands. A touch the platform takes back (`touchCancel`) closes nothing, so Android's back
  gesture started over a sheet's scrim closes only the sheet, not the screen behind it as well.

- `kpui-core`: a sheet (a modal `Placement.Bottom` popover, what `sheet()` makes) slides up from
  the window's bottom edge when it opens, its scrim fading in with it.
- `kpui-gpu`: on Kotlin/Native a window no longer crashes when the glyph atlas empties a page
  of several path masks (`ConcurrentModificationException` in `GlyphAtlas`), as the native
  gallery did after some scrolling.
- `kpui-core`: Escape is back. A plain Escape that no element used closes the popover on top
  or runs the `onBack` painted last, as the mouse's back button does; a field that handles
  Escape keeps it.
- `kpui-core`: predictive back. `onBackProgress { }` (`BackGestureEvent` with
  `BackGesturePhase` and `BackEdge`) follows the system's back gesture while it runs, so that a
  screen can move with the finger; it reaches the element that `onBack` would go to, and
  nothing while a popover that back closes is open. On Android 14 and later `KpuiView`
  registers an `OnBackAnimationCallback` and sends it through `Window.backStarted`,
  `backProgressed` and `backCancelled`; the desktop sends nothing.
- `kpui-native`: touch. A native window takes SDL's finger events as the window's touch
  gestures (taps, drags, scrolling with fling, long presses, pinches), as on Android, without
  counting the mouse events SDL makes of a finger a second time.
- `kpui-core` and `kpui-components`: a sheet (`sheet`, or a modal `popover` at
  `Placement.Bottom` that is `dismissible`) follows a finger or the mouse that drags it down.
  Let go past a quarter of its height, or flicked down, it asks to close (`onClose`); let go
  before, it glides back. Its scrim fades as it goes. A button the drag started on is not
  pressed, and a list inside scrolls as before.
- `kpui-core`: baseline alignment. `itemsBaseline()` and `selfBaseline()` (`Align.Baseline`) line
  up the first baselines of the children of a row: texts of different sizes and text inputs.
  `TextLayout.firstBaseline` says where a text's first line stands (by default its bottom), and
  `LayoutNode.baseline` (`BaselineFunction`) where a leaf's content has its baseline.
- `kpui-core`, `kpui-components`, `kpui-gpu` and `kpui-native`: the target `linuxArm64`, for
  64-bit ARM Linux (phones with a mainline Linux, boards such as the Raspberry Pi, ARM laptops).
  It is cross-compiled on x86-64; a program built for it links the arm64 builds of FreeType,
  HarfBuzz, fontconfig, ICU, libpng, SDL3 and wgpu-native.
- `kpui-core`: a picture whose `ImageRequest.load` gives `null` or throws is no longer loaded
  again on every frame while it is shown (on a phone, a file the app could not read was asked
  for about 140 times a second); its element keeps the placeholder. `ImageLoader.hasFailed`
  tells, and `forget` or `clear` let it be tried again.
- `kpui-core`: `MouseEvent.velocityX` and `velocityY` give the speed a finger lifted at on the
  `mouseUp` that ends a touch's drag, so a short fast flick can open a drawer.
- `kpui-core`: platform views. `platformView(key) { }` reserves a box for a native view, and
  `Window.platformViews` and `WindowHost.placePlatformViews` say where each is, what of it
  shows and whether kpui content painted later covers it. A press on one is shared
  (`Window.platformViewAt`, `mouseDown(sharedWith = ...)`, `WindowHost.takePlatformPress`).
  On Android `KpuiView` is now a `ViewGroup`: `addPlatformView(key, view)` shows a `View` there.
  `Scene` has the operation `platformView`, `SceneVisitor` a method for it with an empty
  default, and `DrawOp` the class `PlatformView`.
- `kpui-native`: screen readers on Linux. Windows tell AT-SPI (Orca) what they show through
  AccessKit's library, which a program loads when it starts and runs without.
- `kpui-core`: `Div.rangeValue(value, range)` gives a slider's or progress bar's value as a
  number; `SemanticsNode.range` (`RangeValue`). The components' sliders and progress bars set it.
- `kpui-core`: `Window.holdPress()` keeps the press in progress from becoming a scroll, so a
  long press can pick an item up and drag it out of a scrolling list.
- `kpui-core`: `Div.animate(..., from = ...)` and `Window.animate(..., from = ...)` start an
  animation at a value of their own when the element appears, so that a panel can slide or fade
  in when it is added to the tree.

### Stability

The API that applications write against is stable within 0.1.x. What hosts and renderers
implement is marked `@ExperimentalKpuiApi`; `kpui-gpu`, `kpui-wgpu` and `kpui-native` are
experimental as a whole (docs/STABILITY.md).
