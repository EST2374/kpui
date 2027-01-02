# Everyday apps roadmap

The launcher ([LAUNCHER-ROADMAP.md](LAUNCHER-ROADMAP.md)) is the maintainer's home screen on a
Galaxy S24. This roadmap takes the next step: replace the phone's everyday apps with kpui apps,
one at a time, each until it is good enough to use every day. The order is a gallery for
photos and videos, then text messages (SMS and MMS), then the phone app (dialer, call screen,
call log), then the rest of a phone's everyday apps (clock, calculator, notes, files, weather,
camera and others, "More apps" below).

The order follows the risk. A gallery only reads and writes media, and a bad build costs
nothing but a restart. An SMS app takes over a system role: while it is the default, messages
that it fails to store are lost. A phone app takes over calls, including emergency calls, and a
crash during a call is felt at once. Each app becomes the default only after the one before it
has been used daily.

As with the launcher, the apps have two purposes. They become apps worth using, and every item
tests kpui on something a real app needs. What is missing in the framework goes into
[FEEDBACK.md](../examples/apps/FEEDBACK.md) and into a framework item below, never into a
workaround in the example that hides the gap.

## Status

Shared groundwork

- [x] U1 Asking Android: permissions, roles and confirmations · Depends on: K10
- [x] U2 Settings that survive · Depends on: K7 (its plain half)
- [x] U3 Contacts as a source · Depends on: U1
- [x] U4 Navigation inside an app: screens, back stack, back gesture · Depends on: —

Gallery (daily use first)

- [x] G1 A media source and the photo grid · Depends on: U1, K8
- [x] G2 The viewer: swipe, zoom, details · Depends on: G1, K9, K11 (I4 for the fling)
- [x] G3 Videos · Depends on: G2, K12 (the controls lie over the picture since K12)
- [x] G4 Albums · Depends on: G1
- [x] G5 Share, delete, trash, favourites · Depends on: G2, U1, K5 (sharing)
- [x] G6 The default viewer: opening photos from other apps and the camera · Depends on: G2
- [x] G7 Selection, a fast scroller and pinch for columns · Depends on: G1, I4
- [x] G8 Search and places · Depends on: G4
- [x] G9 Simple edits: rotate, crop, save a copy · Depends on: G2

Messages

- [x] S1 Reading the phone's messages · Depends on: U1, U3
- [x] S2 Becoming the default SMS app · Depends on: S1, K6
- [x] S3 Writing: the composer, sending, delivery · Depends on: S2, I1, M7 part 2
- [ ] S4 MMS: pictures and group chats · Depends on: S3, G1, K5
- [x] S5 Notifications with reply · Depends on: S2, K6
- [x] S6 Two SIMs, blocking, spam, search · Depends on: S3
- [ ] S7 Backup and moving back · Depends on: S2
- [ ] S8 RCS chats through the notifications of the system's app · Depends on: S1, S3, U1, K6

Phone

- [x] T1 The dial pad and placing a call · Depends on: U1, U3
- [x] T2 Call log and favourites · Depends on: T1
- [ ] T3 Becoming the default phone app: the call screen · Depends on: T1, K6, K13
- [ ] T4 Incoming calls on a locked phone · Depends on: T3, K13
- [ ] T5 During a call: audio routes, keypad, hold, conference · Depends on: T3 (built; to be tried on a phone)
- [ ] T6 Voicemail, blocking and two SIMs · Depends on: T3, S6 (built; to be tried on a phone)
- [ ] T7 Contacts as an app · Depends on: U3, T2

More apps (added 2026-12-10, after the phone app)

- [x] W1 Clock: alarms, timer, stopwatch, world clock · Depends on: U2, U4, K6
- [x] W2 Calculator · Depends on: U4
- [ ] W3 Notes · Depends on: U2, U4, I1
- [ ] W4 Files · Depends on: U1, U4, K5
- [ ] W5 Weather · Depends on: U2, U4 (its scene in 3D: K16)
- [ ] W6 Camera · Depends on: U1, U4, K12, G6 (photos and videos in; daily use to come)
- [ ] W7 PDF reader (maybe) · Depends on: W4, K9, K11
- [ ] W8 Maps (maybe) · Depends on: U1, U4, K9
- [ ] W9 Settings (maybe) · Depends on: U1, U2, U4
- [ ] W10 Keyboard · Depends on: U2, I4, K4, K15
- [ ] W12 Calendar · Depends on: U1, U2, U4, K6, W1 (built; daily use to come)
- [ ] W13 Health: steps, screen time, water · Depends on: U1, U2, K6 (built; steps counted on a walk with the S24, the rest not checked point by point)

Work order: U1 and K8 come first; with them, G1 and G2 make a gallery that can replace
Samsung's for looking at photos, and G3 to G6 make it the one the phone opens. Messages start
only when the gallery is in daily use, and S2 only when S1 shows every existing conversation
correctly. The phone app follows the same rule after the messages. U3 is shared by S and T, and
T1, T2 and T7 can be built before the role, since they need none. The W apps come after the
phone app, from the simplest (clock, calculator, notes) to the ones that need the most from
the framework (camera, PDF reader, maps); U4 comes before the first of them, since every one
has more than one screen. The keyboard (W10) can start whenever K15 is in, as it shares no
code with the others; it becomes the phone's keyboard only after weeks of typing with it
beside Samsung's.

## Checkpoint, then the feedback

Decided by the maintainer on 2026-12-15. Once every app above has a first working part (the
items marked "maybe" aside), new app features pause for a checkpoint:

- [x] C1 Checkpoint: for each app, what works, what is used daily on the S24, and what is left;
  the open points of [FEEDBACK.md](../examples/apps/FEEDBACK.md) grouped by what they ask of
  the framework (text, input, layout, testing, platform) and ordered by how many apps they hold
  back · Depends on: a first part of every app
  Written on 2026-12-22: [APPS-CHECKPOINT.md](APPS-CHECKPOINT.md).
- [ ] C2 The feedback worked into kpui: each group becomes a framework item (in this roadmap's
  K list or in ROADMAP.md) with an issue, and the apps lose their workarounds as the items land;
  points that are fixed are marked *Done* in FEEDBACK.md · Depends on: C1
  [#574](https://github.com/EST2374/kpui/issues/574) (2026-12-23): `kpuiTest { }`, `settle()` and
  `VirtualClock.awaitBackground()` ([ARCHITECTURE.md](ARCHITECTURE.md), "Testing through a window");
  the example apps' tests with a `settle()` of their own use it now, and the files' tests read the disk as
  the app does. The other apps' tests drop their `Dispatchers.Unconfined` as they are touched.
  [#575](https://github.com/EST2374/kpui/issues/575) (2026-12-24): `confirmDialog` is in
  kpui-components, and the keyboard and the apps ask with it.
  First part of [#573](https://github.com/EST2374/kpui/issues/573) (2026-12-23): `onSizeChange`
  tells an element's size ([ARCHITECTURE.md](ARCHITECTURE.md), "An element's size"); the photo
  editor's stage and Maps' directions card use it. Second part (2026-12-28, K20 in
  [ROADMAP.md](ROADMAP.md)): `floating { }` and `keepClear()`, the room that bars and the
  keyboard leave for floating things; the snackbar floats there, and the calendar, chat, files,
  gallery, Isle and notes dropped their numbers for it. Left there: the other apps that still
  take `windowSize()`.

  Third part (2026-12-29): the apps that took `windowSize()` for their own room take
  `contentSize()` or hear it through `onSizeChange`. The calendar's month was laid out by the
  window less what was known to stand around it, and a card that says what is new pushed its last
  week under the tabs. What still takes `windowSize()` means the window: scenes from edge to edge
  (Isle, the photo viewer, the status bar's panel), the launcher's home screen, which the
  keyboard covers without moving it, and breakpoints. `OwnRoomTest` holds the rest. The
  notes' list, which counted its columns by the window, followed once it ran under its title,
  and with it #573 is done.

Until then, friction is still written into FEEDBACK.md as it comes up, but fixed in the
framework only where an app cannot go on without it.

## Where the code goes

- Models and views in `examples/apps`, next to the launcher: `gallery/` (the app is called kpui
  Photos), `messages/`, `phone/` and so on, a folder an app. The module `examples/gallery` is
  something else, the component gallery, and the APK's id is `dev.kpui.examples.gallery` for historical reasons.
- Each model talks to the platform through an interface (`MediaSource`, `MessageStore`,
  `CallSource`, `ContactSource`), as the launcher does with `AppCatalog`. The desktop, the tests
  and the screenshots fill it with made-up data; `examples/android` implements it on Android.
  So everything about the model and the view is tested headless, at phone width, on a virtual
  clock.
- On Android each app is an activity in `examples/android`, in the same APK as the launcher.
  One package may hold the home, SMS and dialer roles at once. That makes every install of the
  APK an install of the home screen too: the rules of the launcher hold (a build that contains
  current `main`, `install -r` only, never clear its data).

## What kpui already has

- **Lists.** `uniformList` for a grid of thumbnails (each row holds a fixed number of cells) and
  `list` (V2) for rows of any height, with `ListHandle`, `startAtEnd()` and `stickToBottom()`:
  a conversation, the call log, a photo timeline with day headers.
- **Images.** `Img` with `ObjectFit` (`Cover`, `Contain`, `Fill`), and on Android
  `Image(width, height, bitmap)` takes an `android.graphics.Bitmap` directly, which is how the
  launcher shows icons (FEEDBACK, launcher 6). `decodeImage(bytes)` decodes whole files:
  `BitmapFactory` on Android, Skia on the desktop; on the native desktop and in the browser
  common code reads JPEG and WebP beside PNG (K17).
- **Platform views (K2).** A `PlatformView` box shows an Android `View`, placed and clipped by
  the window; the launcher's app widgets use it. A video player's `TextureView` or
  `SurfaceView` can go there today.
- **Input and navigation.** `onBack`, `windowSizeClass()`, `contextMenu` and menus (A2),
  popovers and sheets (I3), scrolling from code (`ScrollHandle`, I2), `Window.holdPress()`.
- **Motion.** `animate(target, from = ...)`, which the launcher's drawer glides with.
- **Accessibility.** TalkBack reads kpui's tree on Android (M8 part 1) and finds shown
  platform views.
- **Patterns from the launcher.** A text layout format in common code saved through a store
  interface (H1), activity results routed from the activity to a helper (`AndroidWidgets`),
  catching `SecurityException` and `ActivityNotFoundException` around every `startActivity`,
  child views and entities split so that a moving panel does not render a long list again
  (FEEDBACK, launcher 15), and measuring on the phone with `dumpsys gfxinfo` and a release
  build (the launcher's "Measurements").

## Framework work this needs

Items that already exist:

- **I4 · Touch gestures** ([ROADMAP.md](ROADMAP.md), input track): long press on a photo or a
  message, fling in the viewer's pager, pinch to zoom and to change the grid's columns, a swipe
  down to close the viewer, swipe to answer a call.
- **I1 · Multi-line text input** and **M7 part 2 · IME on Android**: the SMS composer. Both have
  landed: keyboards compose in the field and read the text around the caret, so suggestions,
  autocorrection and swipe typing of Samsung's keyboard work, and a send button that keeps
  focus (`keepFocus()`) finds the last word in the value.
- **I5 · Touch text selection:** copying a part of a message or a number (S3 starts with "Copy"
  in the menu instead).
- **K4 · Haptics** (launcher; done 2026-12-21, see [ROADMAP.md](ROADMAP.md#framework-items-from-the-example-apps-k)): the dial pad, a long press, answering a call.
- **K5 · Picking and sharing files** (messenger): sharing photos (G5), attaching them (S4), and
  receiving `ACTION_SEND` from other apps.
- **K6 · System notifications** (messenger, done on Android, see ROADMAP.md): new messages
  with a reply (S5), and for calls `Notification.CallStyle` with a full-screen intent (T3, T4).
- **K7 · Secrets**, whose plain half is a key-value store for settings (FEEDBACK, launcher 7): U2.
- **L1 · Grid layout** would help the dial pad and the details pages; rows of `flex1()` cells
  do until then.

New items continue the numbering after the messenger's K7. Each gets a branch of its own and
lands in the framework with tests. Once one starts, it moves into [ROADMAP.md](ROADMAP.md).

- **K8 · Loading images.** A gallery shows thousands of pictures that arrive late. Needed: an
  image source that decodes off the UI thread and shows a placeholder meanwhile (the element
  invalidates itself when its picture arrives), decoding to the size it is drawn at
  (`BitmapFactory.Options.inSampleSize` or `ImageDecoder.setTargetSize`, and on Android 10+
  `ContentResolver.loadThumbnail`), the EXIF orientation applied (`BitmapFactory` ignores it,
  `ImageDecoder` applies it: today a portrait photo from the camera shows on its side), HEIF
  and the phone's other formats, a cache with a limit in bytes that drops what scrolled far
  away, and cancelling the work for rows that left before their picture came. Decoding stays
  platform code (`dev.kpui.android`); the cache, the placeholder and the cancelling go into
  common code, so the desktop and the tests have them too. JPEG on the native desktop belongs
  here as well (the messenger's C7 notes it; done with K17, 2026-12-23).
- **K9 · Zoom and pan.** A container that scales and moves what is in it, paint and hitboxes
  together, without laying it out again: the viewer's zoom, and the `translate(x, y)` that
  FEEDBACK, launcher 10 asks for. Double tap and pinch from I4 drive it, it rubber-bands at the
  edges, and it hands the drag to the pager around it once the picture's edge is reached.
  A photo of the S24 Ultra's 200 MP camera is 16 320 × 12 240 pixels, which no single bitmap
  holds; zoomed in, the viewer draws tiles from `BitmapRegionDecoder` at the zoom's resolution,
  which K8's cache keeps.
- **K10 · Asking the platform and waiting for its answer.** Runtime permissions, roles
  (`RoleManager.createRequestRoleIntent`), the system's confirmation dialogs (`IntentSender`s
  from `MediaStore.createDeleteRequest` and its kin) and activities started for a result, as a
  `suspend` call that a handler can await (`val granted = window.requestPermission(...)`).
  Today every activity routes `onActivityResult` by request codes by hand, as the launcher does
  for widgets. On Android, `KpuiView` (or a small helper in `dev.kpui.android`) registers the
  callbacks; the desktop answers at once; the tests answer what the test says.
- **K11 · A pager.** The component that LAUNCHER-ROADMAP.md's H5 planned for
  `kpui-components`: pages side by side, a drag that follows the finger, a snap by distance and
  velocity (I4's fling), only the pages near the current one built, and a page index as
  controlled state. The viewer swipes through tens of thousands of photos with it, so pages
  are virtual like a list's rows.
- **K12 · Painting over video.** K2 hides a native view as a whole when anything painted later
  covers part of it (FEEDBACK, launcher 18), so a video's play button and seek bar, which sit
  on the picture, would hide the video. Either the host clips the native view around what
  covers it where the shapes allow (rectangles and rounded rectangles; on Android a
  `SurfaceView` in its own layer below a hole in kpui's canvas), or a video is a picture in the
  scene (frames from a `SurfaceTexture` or `ImageReader` drawn as an image). The PR decides
  after measuring both on the phone.
  Done, a third way: on Android `KpuiView.addPlatformView(key, view, inPlace = true)` draws
  a view that draws into the window (a `TextureView`) where its marker lies in the scene,
  within the scene's clips and layers, so whatever is painted after it lies over it, with no
  hole and no extra layer. A `SurfaceView` still goes above the canvas. The viewer's video
  takes the whole screen with the bars and its controls over it; checked on the S24 with a
  test video in portrait, which played in real time under the bars.

- **K13 · A window over the lock screen.** The call screen shows on a locked phone, turns the
  screen on, and goes dark when the phone is at the ear. Activity flags (`setShowWhenLocked`,
  `setTurnScreenOn`) are the app's, but a `KpuiView` that is shown before the keyguard is gone,
  and that the proximity wake lock (`PROXIMITY_SCREEN_OFF_WAKE_LOCK`) turns off and on, must
  keep drawing and keep its input right. The item is to check this, fix what breaks in
  `KpuiView`, and say in its KDoc what an app sets.
- **K15 · A view in an input method's window** (for W10, added 2026-12-12; done 2026-12-21, see
  [ROADMAP.md](ROADMAP.md#framework-items-from-the-example-apps-k)). A keyboard is an
  `InputMethodService`, not an activity: its view comes from `onCreateInputView`, lives in the
  system's input method window at the bottom of whatever app has focus, and stays alive across
  apps for hours. `KpuiView` must work there: never take focus or ask for a keyboard itself
  (it would ask for its own), report the height it wants and the part that covers the app
  (`onComputeInsets`, so that a key preview above the top row does not push the app up), follow
  the system's light or dark mode and its insets (the navigation bar under the keys), hold
  several fingers at once (the next key goes down before the last one is up, which I4's
  gestures must not mistake for a pinch), and get a touch to `commitText` within the frame it
  came in. Its memory stays small, since the system kills a keyboard that grows. Tests drive
  a window of keyboard size with a fake `InputConnection`; the PR measures touch-to-commit on
  the phone.
- **K16 · 3D in a canvas** (for W5's scene, added 2026-12-18). The maintainer wants the
  weather's scene in 3D, as Samsung's is. Samsung's are pre-rendered; kpui's would be live, so
  that the house, the person and the train move and the light follows the hour. GPUI and
  Compose have no 3D to borrow from; the design keeps to what kpui's renderers already do.
  - *Models.* A `Mesh` in common code: positions, normals and a colour per vertex, indices, in
    kept float and int arrays. Builders for what a scene is made of: `box`, `cylinder`, `cone`,
    `sphere` (low-poly, by segments), `extrude(path, depth)` and `lathe(profile)`, and `merge`
    with a transform. A `Transform3D` (a 4×4 matrix: translate, rotate, scale, multiply) places
    a mesh and moves its parts per frame (an arm, a wheel).
  - *Drawing.* `PaintScope.scene3d(camera, light) { mesh(m, transform) }` inside a `canvas`, so
    that a 2D sky and 3D ground mix. A perspective `Camera` (position, target, field of view);
    `Lighting` with one directional light (the sun or the moon), ambient light, a few point
    lights (lamps) and distance fog towards a colour (the sky's, which gives Samsung's soft
    air for nothing).
  - *First path, every renderer.* Common code transforms the vertices, lights them (Lambert
    per vertex plus ambient and fog), drops faces turned away, clips at the near plane, sorts
    the triangles back to front and writes them into the `Scene` as one new op,
    `triangles(xy, colours, count)`, from kept arrays (hot paths do not allocate). Skia and
    Android draw it with `Canvas.drawVertices`, the GPU batcher with the triangle pipeline
    that paths already use, the CPU reference by rasterising it. Sorting whole triangles is
    enough for scenes of a few thousand that do not cut through each other; a model that
    does is split by its maker, and the KDoc says so.
  - *Shadows.* First a soft blob under each object (`PaintScope.soft`), then the silhouette
    projected on the ground along the light, blurred.
    *Done:* `softShadow`, and `mesh(m, t, castsShadow = true)`, whose outline is laid on the
    ground along the sun and drawn opaque in a layer with the shadows' opacity
    (`Lighting.shadows`, `CastShadows`), so overlaps are no darker; longer and fainter as the
    sun sinks, gone below the horizon, faded by the fog. Instead of a blur, `softness` gives
    them rims that fade outwards, wider the higher the edge that casts them, built along the
    outline the sun sees.
  - *Later, the GPU only.* A depth buffer for the 3D part (drawn into its own texture and laid
    into the frame) for large or intersecting meshes; the other renderers keep the sort.
    *Done* for WebGPU (on the JVM, natively and in the browser), WebGL 2 and the CPU
    reference: the triangles of `scene3d` carry depths, and each such operation is drawn in a
    pass of its own with a depth buffer onto the target itself, so no texture is laid in.
    WebGL 2 has no depth buffer on its canvas, so there each operation is drawn into a texture
    with one and laid onto the target. Layers are bands of depth and keep their order. Skia
    and Android keep the sort, which `mendOverlaps` puts right where parts lie close together
    (on a grid of points, for models from files). The scene still sorts, for them; leaving the sort out where the
    renderer has depths would be the next saving for very large meshes.
  - *Smooth outlines.* Triangles have no anti-aliasing in any renderer, and on the S24 the
    steps showed. *Done:* `smoothEdges = true` in the `scene3d` block lays a band a pixel wide
    along each mesh's outline that fades outwards; the weather, the viewer and the gallery use
    it. Edges inside an outline (two faces of a box, one mesh cutting through another) keep
    their steps. Not yet measured on a phone.
  - *Costs and tests.* A benchmark scenario with 5000 lit triangles turning, on the JVM, on
    Kotlin/Native and on the S24; the budget is 1 ms a frame for transform, light and sort.
    Projection, culling, clipping and the sort tested in `commonTest`; pictures of a lit cube
    and a lathe against the CPU reference in `kpui-gpu`; a 3D page in the gallery.
    *Since:* what a call of `mesh`, `ground` or `softShadow` works out is kept for the next
    frame and copied while the call, the mesh, the camera and the light stay the same, so only
    what moves costs its light again; the weather's scene costs half as much while the person
    moves. Leaving the sort out with a depth buffer was measured first: a tenth of the 3D
    work, on the GPU only, so it stays as it is.
  - *Then W5.* The scene rebuilt from low-poly models (the house, its furniture, a person
    with jointed limbs, the train, trees) with the sun or the moon as the light on its arc,
    the lamp as a point light and the fog in the sky's colour; the 2D sky, clouds and weather
    stay as they are.
    *Done* (`DayStage`): the house cut open like a doll's house (bed, table, desk with a
    laptop, armchair, a cat), the person with jointed limbs who sleeps, stretches, sips, types,
    reads and runs, the train past a town whose windows light up at night, and the park with
    its lamp post; lit by the sun or the moon on its arc, a lamp in the room or the park at
    night, fog in the colour of the far hills, and soft shadows that follow the hour. The
    camera frames the house as wide as the 2D one was. The whole page paints in about 0.7 ms
    on the laptop with it (`WeatherTest`). Not yet looked at on a phone.
- **K17 · Models and animations from files** (added 2026-12-22). K16's meshes are written in
  Kotlin, which nobody who models or animates does. The maintainer wants artists to bring
  their work as it leaves their tools, so a scene reads the format every 3D tool writes:
  glTF 2.0 (`.glb`, or `.gltf` with its buffers), which is what Blender's exporter makes.
  - *Reading.* `Model3D.gltf(bytes)` in common code, without a dependency: the container, a
    small JSON reader, accessors of every number type (packed, interleaved, sparse), triangle
    lists, strips and fans, the node tree, and per material one colour (base colour times the
    vertices' own, moved from linear to sRGB; what glows or is unlit is not shaded). A file
    that cannot be read says why in words (`ModelFormatException`); compressed meshes (Draco,
    meshopt) are refused by name.
  - *Moving.* Animations by name: translation, rotation, scale and morph weights, stepped,
    linear or cubic. Skins and morph targets, both worked out
    on the CPU into a mesh the pose keeps, so every renderer draws them. A `ModelPose` is one
    figure: `pose.rest().animate(walk, seconds)`, a second animation with a `weight` to blend
    or to lay a wave over a walk, and `nodeTransform(name)` for what a hand holds.
    `scene3d { model(pose, transform) }` draws it, with shadows as any mesh.
  - *Costs and tests.* A pose that did not change is not bent again and its calls stay in
    K16's cache; one that did allocates nothing. Files written number by number in
    `commonTest`; Khronos' sample models and a file from Blender for the pictures; the
    gallery's 3D section shows a figure rigged and animated in Blender
    (`examples/gallery/models/walker.py` makes it).
    *Done* as above: the figure (1400 triangles, 13 bones) costs about half a millisecond a frame on the desktop
    in a new pose, and 48 bytes.
  - *Pictures as vertex colours* (added 2026-12-22). kpui's triangles carry colours, not
    pictures, so a material's base colour texture is looked at once per vertex while the file
    is read: the colour where the vertex's coordinates point, times the material's and the
    vertex's own. What low-poly models use a picture for, one sheet of colour fields that
    every face points into, comes out exactly; a painted skin comes out as finely as the mesh
    is cut. With the sampler's repeating, mirroring and holding at the edge, mixing between
    pixels unless it says nearest, `KHR_texture_transform` and a second set of coordinates.
    The picture is decoded by `decodeImage`: PNG, JPEG and WebP everywhere; one
    that is missing or unreadable is left out.
    *Acceptance:* the rules in `Model3DTest` with pictures of its own making, real PNG and
    JPEG files through Skia (`ModelTextureSkiaTest`), a model coloured from a sheet in
    Blender and Khronos' painted fox looked at as pictures. *Done.*
  - *Pictures on triangles* (added 2026-12-23). A painted skin on a coarse mesh came out as a
    blur, and a box with a picture on it as a grey box, since its eight corners lie on the
    picture's rim. Where a picture is finer than its mesh, the mesh now carries it and
    `scene3d` hands it on with the triangles (`TrianglePictures`), multiplied by the light.
    Large triangles are cut into smaller ones while the file is read, since a renderer's
    triangles know no perspective.
    *Acceptance:* a board of squares lies where the camera's own projection puts it, straight
    ahead and turned by 50 degrees (`ModelTextureSkiaTest`); the kept order with pictures gives
    what sorting afresh gives (`Scene3DTest`); Khronos' avocado, bottle, helmet, duck and walking
    man looked at as pictures; the `scene3d` benchmark as fast as before. *Done* with Skia and on
    Android, and since with the GPU renderers (WebGPU on the JVM, natively and in the browser,
    WebGL 2, the CPU reference), held against Skia by `PipelinesTest` and against the CPU
    reference by each backend's tests.
  - *JPEG everywhere* (added 2026-12-23). Most models carry their pictures as JPEG, and phones
    send photos so, but the native desktop and the browser read PNG only until then: libjpeg would be one
    more library to link, and a browser's decoders answer later than `decodeImage` must. Common code
    reads them there (`Jpeg.kt`: baseline and progressive, grey, YCbCr, RGB and print colours, restart
    marks, EXIF orientation).
    *Acceptance:* the very pixels of libjpeg-turbo for eleven files of every kind on every
    platform (`JpegTest`), and Skia's on the JVM (`JpegSkiaTest`); damaged files give a picture
    or an `IllegalArgumentException`. *Done.* Colour profiles are not looked at.
  - *Metal, gloss, relief and glow* (added 2026-12-23). Everything looked like painted plaster: a
    helmet of metal and glass came out grey. A material that is not matt gives its mesh a
    `Finish`, which is lit at each pixel: metallic and rough shares, normal maps, creases
    (occlusion) and glowing parts, with a sky and a ground to mirror. `mesh.finish = ...` does
    the same for a mesh made in Kotlin.
    *Acceptance:* a matt finish looks as none does, metal mirrors what is above and below it,
    highlights are where the lamp says, normal maps lean the right way and glow is seen in the
    dark (`FinishSkiaTest`); kept and sorted calls give what drawing afresh gives
    (`Scene3DTest`); Khronos' helmet, bottle and avocado looked at as pictures. *Done* with Skia
    on the desktop and with the GPU renderers, held against Skia (`PipelinesTest`) and against the
    CPU reference by each backend's tests; written for Android 13 and up, where looking at it on
    a phone, with its frame times and battery, is still open.
  - *Cameras and lights* (added 2026-12-25). An artist frames a scene and lights it, and both
    were left out: a camp at night came out in plain daylight, seen from wherever the app
    stood. `Model3D.cameras` has the file's cameras and `ModelPose.camera` says what one sees in
    a pose, so an animated camera flies; `ModelPose.lighting` puts the file's suns and lamps
    (`KHR_lights_punctual`) in place of a scene's own. A file counts light in lux and candela
    without an upper end; here all of it together is white light at the middle of the model,
    each source with its share. Blender writes no area lights.
    *Acceptance:* the rules in `Model3DTest`; the viewer's `camp.glb`, a fire and a swinging
    lantern under a moon, made in Blender, looked at through both of its cameras. *Done.*
  - *Spots with a cone* (added 2026-12-27). A headlight or a stage's lamp lit everything around
    it. `SpotLight` is a `PointLight` with a target, the angle of its cone and how soft its rim
    is, for scenes written by hand too, on vertices and in the shader of every renderer; a file's
    spots become ones, with their angles. White is then the brightest of the places they light,
    or three lamps over a stage would each give a third of what one does.
    *Acceptance:* the rules in `Scene3DTest` and `Model3DTest`, every renderer against the CPU
    reference; the viewer's `stage.glb`, three spots that sweep over a dancing robot, made in
    Blender and looked at. *Done.*
  - *More than four bones per vertex* (added 2026-12-27). Of a face or a hand that hangs on more,
    only the first four pulled, so it creased. All that a file lists (up to 32) count now; Blender
    writes them all with "Include All Bone Influences" under Data, Skinning. *Acceptance:* the rule
    in `Model3DTest`; a model with fewer costs no more than before. *Done.*
  - *Animated pictures for 2D* (added 2026-12-22). What an artist draws frame by frame comes
    as a GIF: `AnimatedImage.gif(bytes)` reads it in common code (kpui's own reader, since the
    platforms' decoders give one frame, or frames only on some of them) and `img(animation)`
    plays it. Frames are made as they come up and then kept, one picture each, because the
    GPU renderers keep every picture they were given; the element asks for its next frame
    when the shown one's time is up, so a sticker costs nothing between its frames.
    *Acceptance:* files from a real encoder (Pillow: frames cut down to what changed, clear
    colours, palettes per frame, interlaced rows, every way of clearing a frame away) come
    out pixel for pixel as that encoder's own decoder shows them, on the JVM and in the
    browser; a damaged file is refused in words or played, nothing else; pictures of the
    frames through Skia (`AnimatedImageTest`, `AnimatedImgSkiaTest`). *Done.*
    *Animated WebP* (added 2026-12-22): `AnimatedImage.webp(bytes)`, the container read in
    common code, each frame's VP8 or VP8L image decoded by the platform (Skia, Android).
    *Acceptance:* files from libwebp's own animation encoder (through ImageMagick: lossless
    frames cut down to what changed, lossy frames with alpha and clearing, a still file with
    alpha) match ImageMagick's decoder cell by cell; the container's rules (offsets in twos,
    blending, clearing, a cut-off file) tested with a stand-in decoder on every platform
    (`AnimatedWebpTest`, `AnimatedWebpFilesTest`, `AnimatedImgSkiaTest`). *Done.*
    *WebP without Skia* (added 2026-12-23): the native desktop has no libwebp to link, and the
    browser's `ImageDecoder` answers later, so kpui reads both codecs itself there
    (`WebpLossy.kt`, `WebpLossless.kt`), stills and frames alike. *Acceptance:* files of every
    kind come out as libwebp decodes them, pixel for pixel, on the JVM, natively and in the
    browser (`WebpTest`, `WebpSkiaTest`, `AnimatedWebpFilesTest`); a damaged file is refused
    or read, nothing else. *Done.*
    *Pictures by request* (added 2026-12-23): a GIF, WebP or PNG shown with `img(request)` stood still
    on its first frame. `play()` has it move, `ImageRequest.loadAnimation` gives the frames (from a
    file or a `content://` address by themselves), and the photo viewer, the notes and a
    message's bubble ask for it; grids do not. *Acceptance:* the still picture until the frames
    are there, one reading for two elements, nothing read for a photo beyond its first bytes,
    nothing held once nobody shows it (`AnimatedRequestTest`), and the three apps
    (`MovingPicturesTest`). *Done.*
    *Animated PNG* (added 2026-12-23): `AnimatedImage.png(bytes)`, the chunks read in common
    code, each frame's pixels decoded by the platform, which reads PNG everywhere (the browser
    8 bits a channel, not interlaced). *Acceptance:* files from Pillow's encoder (frames cut
    down to what changed, soft ones blended, cleared and taken back, a palette, a picture for
    viewers without animation) come out pixel by pixel as the format's rules have them, which
    is what Firefox shows; the same rules, a
    cut-off and a damaged file tested with a stand-in decoder on every platform
    (`AnimatedPngTest`, `AnimatedPngSkiaTest`). *Done.*
  - *Lottie* (added 2026-12-22). What a motion designer makes in After Effects and exports
    with Bodymovin, or takes from LottieFiles: `Lottie.parse(json)`, `lottie(animation)`, and
    `PaintScope.lottie(animation, frame)` to draw a frame on a canvas (driven by state, a
    scroll or a gesture). Read and drawn by kpui in common code, so it is the same on every
    platform: shape layers (paths that change shape, rectangles, ellipses, stars and polygons,
    groups, fills, strokes, trim paths together or one after the other, repeaters), solid and
    null layers, parents, precompositions moved, stretched or remapped in time; keyframes eased,
    held or moving along a curve. It asks for frames at the file's own rate.
    *Acceptance:* files that show each part of the format
    (`kpui-core/scripts/lottie_samples.py`), five frames each, against Skia's Skottie: less
    than 1 % of the pixels more than 48 of 255 apart (0.0 to 0.34 % now); reading, timing,
    easing and the player in common tests on every platform (`LottieTest`,
    `LottieSkottieTest`). A frame costs 10 to 40 µs on the desktop. *Done.*
    Since then: gradients, dashes, the ends and corners of strokes, masks, track mattes and
    images that are in the file (FEEDBACK 209), and text layers with their animators, drawn with
    the letters' shapes from the file or, where it has none, with a font of the system
    (`LottieTextTest`; on the two text files 0.14 to 0.51 % of the pixels differ from Skottie's).
    Merged paths and fills by the even-odd rule too (`PathMergeTest`; 0.2 and 0.1 % of the pixels
    differ from Skottie's). And the layers' blend modes (`Scene.pushLayer(opacity, blend)`; 0.05 %
    differ, and every GPU renderer is within 1 of 255 of the CPU reference).
    And text along a path (0.13 to 0.22 %).
    The effects that change colours, Fill, Tint and Tritone, are drawn, too (0.0 %).
    A mask's feather and expansion and the effects Gaussian Blur and Drop Shadow as well
    (`Path.blurred`, `BlendMode.Mask`; no pixel is far from Skottie's, which does not know the
    expansion). All of these effects work on images too (`LottiePictureTest`; 0.01 %).
    Mattes that are images, gradients or a font's letters cut exactly as they look, by opacity or
    by brightness (`BlendMode.Cut`, `MaskByBrightness`, `CutByBrightness`; 0.12 %).
    A Gaussian Blur that goes level or upright only is drawn too (`LottieSmearTest`; 0.0 %).
    So are the layer styles Drop Shadow, Inner Shadow, Outer Glow and Inner Glow (0.03 %), and
    Stroke and Color Overlay, which the Skottie of the tests does not know.
    *Not yet:* the other effects, bevels, satin and gradient overlays, expressions.
  - *The animation viewer* (`examples/apps/viewer`) shows such files to whoever made them: on
    the desktop as a program of its own (`installViewer`), on Android as `ViewerActivity`,
    which other apps open or share a `.glb`, `.gltf`, `.lottie`, `.json`, GIF or WebP with. A
    `.gltf` needs its buffer and pictures shared or picked together with it.

## Shared groundwork

### U1 · Asking Android: permissions, roles and confirmations

- With K10, one place in each activity asks for what an app needs and tells the model the
  answer as state: a permission granted, granted in part (Android 14's selected photos), or
  refused for good (then the app links to its page in the settings and asks nothing by
  itself).
- Roles through `RoleManager` (`ROLE_SMS`, `ROLE_DIALER`), which Android shows as its own
  dialog. An app that lost its role while running (the user chose another) notices on resume.
- Tests: a model that is refused shows its explanation and no error; one that is granted later
  loads without a restart.
- On the phone: refuse, then grant in the system's settings, and come back.
- **Done.** `AccessModel` (a `Need` of permissions, and those that allow it in part) and
  `RoleModel` in `examples/apps`, `accessGate` that explains, asks from its button and sends
  to the settings after a refusal for good, and a `PlatformAsker` that the activity
  (`AndroidAsker`), the desktop (`Window.asker()`) or a test fills. The phone app starts as
  this gate in front of contacts and calls (`PhoneActivity`, "kpui Phone"); ten cases in
  `AccessTest`, two screenshots. Checked on the Galaxy S24: a first refusal keeps the
  explanation, the second turns into "Open settings", and coming back after allowing there
  shows the app.

### U2 · Settings that survive

- The photo grid's columns, the messages' sort and swipe actions, the phone's default SIM:
  each app keeps a few settings. With K7's key-value store they stay out of every app's own
  text format; until it exists, the launcher's `LauncherStore` pattern is used and the gap is
  noted in FEEDBACK.md.
- Begun with W3: `SettingsStore` in `examples/apps` (a string by key; `PreferencesSettings` on
  Android, `MemorySettings` on the desktop and in the tests) keeps the notes' pins
  (FEEDBACK.md, apps 50). Left: the other apps' settings, the calculator's history among them.
- **Done** (2026-12-11). `SettingsStore` has `lines` and `setLines` for the lists apps keep,
  and `FileSettings`, a properties file per app in `~/.config/kpui-examples/` (or
  `$XDG_CONFIG_HOME`), for the desktop programs, written beside itself and moved into place.
  `PreferencesSettings` moved to a file of its own in the Android example and is used by every
  app below. Kept across starts: the gallery's pinched columns (G7; the photo viewer opened
  from other apps shares the gallery's file), the calculator's history and its choice of
  degrees (W2), the phone's last page (as Samsung's phone app does), and the notes' pins (W3).
  One case more each in `CalculatorTest` and `GalleryTest`, three in `SettingsTest`. The launcher
  keeps its own text in `LauncherStore`: it is someone's home screen, and moving its saved
  layout is not worth the risk. The messages' sort and swipe actions and the phone's default
  SIM do not exist yet; S6 and T6 keep them here when they come. What is left belongs to K7:
  the store in kpui itself, and saving a `state` without a getter and setter around it
  (FEEDBACK.md, apps 50 and 55).
  Both came with K7 (2026-12-14): the apps use `Kpui.settings` with the same file names, so
  nothing saved was lost, and the calculator's degrees and the phone's page are `saved`
  properties.
  Checked on the Galaxy S24 (release build): `12+2` in the calculator, back out of it and
  open it again, and the history shows `12+2 = 14`.

### U3 · Contacts as a source

- `ContactSource`: names, photos and numbers from `ContactsContract` (`READ_CONTACTS`), looked
  up by phone number (`PhoneLookup`, which matches numbers written in different forms) and
  searched by name and digits. Numbers are formatted with `PhoneNumberUtils` in the phone's
  country.
- Contact photos go through K8 like any other picture.
- Changes are followed with a `ContentObserver`, so a contact saved in another app shows at
  once.
- Tests: lookup of `+49 151 …` and `0151 …` finds the same made-up contact.
- **Done.** `ContactSource` with `Contact`, `PhoneNumbers` (comparing numbers written in
  different forms) and a search over names and digits in `examples/apps/contacts`;
  `SampleContacts` for the desktop and the tests, `AndroidContacts` on `ContactsContract`,
  `PhoneLookup`, `PhoneNumberUtils` and a `ContentObserver`. The phone app lists the contacts
  under their initials with a search field once it may read them (`ContactsModel`); six cases
  in `ContactsTest`, two screenshots. Checked on the Galaxy S24 with the maintainer's
  contacts (an Austrian phone: a search for `0650` finds `+43 650 …`). Contact photos are
  decoded with the list, not as they scroll into view: that waits for K8.

### U4 · Navigation inside an app

Every app here has more than one screen: the grid and the viewer, a conversation list and a
conversation, a contact list and a contact's page. Today each model keeps its own "which
screen" state and each view wires `onBack` by hand, and they differ in what back does.

- One pattern for all apps: a stack of screens per app (the screen and its arguments as plain
  data), push, pop and replace, and back that pops the top screen and leaves the app only at
  the first one. On Android it follows the system's back gesture, including the predictive
  back animation (`OnBackPressedCallback`, Android 14's `onBackProgressed`); on the desktop
  Escape and the mouse's back button do the same.
- Deep links land on the right screen with a stack below it: a notification opens the
  conversation with the conversation list beneath it, a photo from another app opens the viewer
  over its album (G6).
- The stack survives what the app's models survive, and an activity's recreation and the
  process ending in the background too (issue #28, 2026-12-19): each app's `stateSaver()`
  keeps its screens as text (the messages' open conversation, the gallery's album, tab and
  photo, the files' folders, the open note) and opens them again as a deep link would.
- Transitions: a pushed screen slides in, a popped one slides out, with `animate`.
- It starts as shared code in `examples/apps`, used by every app here. What proves itself
  becomes the navigation library of step 5 in [ROADMAP.md](ROADMAP.md) ("What comes next"),
  which waits for what the apps and the editor ended up needing; FEEDBACK.md notes what was
  missing in the framework.
- Tests: back from a deep link walks the stack down and then leaves; back during an open sheet
  or menu closes that first; the same in every app.
- Part 1 done (2026-12-10): `Nav` and `navHost` in `examples/apps/Navigation.kt`. A stack of
  screens as plain data (`push`, `pop`, `popTo`, `replace`, `reset` for deep links); the host
  slides a pushed screen in over the one below and a popped one out, and takes the system's
  back and the mouse's back button while there is a screen below, Escape while focus is inside
  it. What lies over a screen (a sheet, the gallery's viewer, a selection) takes back first
  through the window's own order, without the stack knowing about it. The messages app
  (`MessagesScreen`: the list, a conversation; `openConversation(id)` lands with the list
  below) and the gallery (`GalleryScreen`: the tabs, an album, the trash; a photo from
  another app lands over its folder's album) use it. Six cases in `NavTest`, deep links in
  `MessagesTest` and `GalleryTest`. Left: the predictive back animation, which needs the
  gesture's progress from the framework (FEEDBACK, apps 33), Escape as back without the
  focus workaround (apps 31), keeping the stack across an activity's recreation (the known
  gap), and the phone app, which has no screen below another until T7's contact page.
- Part 2 done (2026-12-10): with `Div.onBackProgress` (#151) the top screen follows Android 14's
  back gesture and the screen below shows beside it, a shadow on the edge between them; letting
  go pops from where the finger left the screen, taking the gesture back lets the screen glide
  into place, and a gesture from the right edge sends the screen out to the left. A back that
  the model spends on something of its own, through the `back` passed to `navHost`, lets the screen glide
  back too. Escape is back without the focus workaround. Five more cases in `NavTest`; checked
  on the Pixel 8 emulator and on the Galaxy S24 (gesture navigation switched on for the check
  and back to three buttons afterwards): about 8 ms per frame during the gesture in a debug
  build. What is left belongs elsewhere: keeping the stack across an activity's recreation is
  issue #28, and the phone app gets a stack with T7. A gesture step renders the whole app
  view (FEEDBACK, apps 35).
- Graduated (2026-12-18): `Nav` and `navHost` moved into `kpui-components` as the navigation
  library of step 5 in [ROADMAP.md](ROADMAP.md); the apps use it from there, and `NavTest` went
  with it. `NAV_SLIDE_MILLIS` is `Nav.SLIDE_MILLIS`.

## Gallery

### G1 · A media source and the photo grid

- `MediaSource` on Android reads `MediaStore.Images` and `MediaStore.Video` (`MediaStore.Files`
  with both media types): id, date taken, size, orientation, mime type, duration, bucket. It
  asks for `READ_MEDIA_IMAGES` and `READ_MEDIA_VIDEO` (Android 13+, `READ_EXTERNAL_STORAGE`
  before), and handles `READ_MEDIA_VISUAL_USER_SELECTED` (Android 14+: the user picked some
  photos only) with a banner that offers to pick more or allow all.
- It follows changes with a `ContentObserver` and `MediaStore.getGeneration`, so a new photo
  from the camera appears without a reload, and reading 30 000 rows happens once, not on every
  start: the model keeps the last list and asks for what changed since.
- The grid: newest first, four columns on a phone, more on a wide window, with day or month
  headers (a `list` of header rows and rows of cells), thumbnails square and cut to fill (K8 with
  `loadThumbnail`), a video's length in a corner.
- The desktop reads a folder (`~/Pictures`) through the same interface, which makes the app
  usable while developing; the tests use made-up media.
- Tests: the grid's rows and headers for made-up dates across a year, a new photo arriving at
  the top, a partial grant.
- On the Galaxy S24, with the maintainer's library: the first thumbnails within 300 ms of a
  cold start, a fling from the newest photo to photos a year old without a cell blank for more
  than a few frames, and frames as cheap as the launcher's drawer (release build: p50 under
  8 ms, p99 under 20 ms at 120 Hz).
- Done: `gallery/` (`MediaSource`, `MediaItem`, `GalleryModel`, `GalleryView`, `SampleMedia`)
  and `AndroidMedia` with a "kpui Photos" activity in the Android example. The desktop reads
  `~/Pictures` (`runPhotos`, `FolderMedia`). The grid is a `list` of day headers and rows of
  cells, four columns on a phone and one more each 110 points of width, thumbnails through
  K8's `img(...)`. Android reads the `Files` table once; later reads (a new photo, the app
  opened again in the same process) ask only for rows past the last generation, the ids that
  are new, and the ids to find deleted ones. `ContentImage` asks the system's thumbnail again
  when it came smaller than the cell: `loadThumbnail` fits inside the size it is given.
- Checked on the S24 against Samsung Gallery with a library of a few thousand photos and videos:
  - The same items in the same order, the same days, and the same video lengths in the
    corner. Day headers are short ("4 Dec") as Samsung's are.
  - A fling over a year of photos shows every cell filled, also mid-fling.
  - Frames: p50 14 ms, p99 17 ms, 0.2 % janky (release build). The p50 target of 8 ms is not
    met; the render thread spends it issuing the draws (FEEDBACK.md, "Everyday apps" 14).
  - The time to the first thumbnails was not measured from a cold process: killing the
    process would also restart the launcher, which is the phone's home. A warm start shows
    the grid with its thumbnails within the 1.5 s of the screenshot.
- Left for later: month headers when zoomed out (G7), the photos picked by the user being
  extended from the banner (the system's dialog does it now), and keeping the last list
  across processes.

### G2 · The viewer: swipe, zoom, details

- A tap opens the photo full screen, growing from its cell. The pager (K11) swipes to the next
  and the previous one; double tap and pinch zoom (K9), and a swipe down at zoom 1 closes it
  back into its cell.
- The picture shows its thumbnail at once, then the screen-sized decode, then tiles when
  zoomed in (K8, K9).
- Bars on a tap: back, the date, share, favourite, delete, and a details sheet (date, size,
  resolution, camera, the place if the photo has one; `ACCESS_MEDIA_LOCATION` for the
  unredacted position).
- Tests: swiping through made-up photos, the index after deleting the one shown, zoom limits.
- On the phone: zoom a 200 MP photo to its pixels without the app running out of memory.
- Started (2026-12-08, for G9): a tap on a cell opens the photo full screen on black, with
  back, the day and time, and an Edit button for pictures. A swipe across it (60 points)
  or the arrow keys go to the next or previous photo; back and Escape return to the grid. The
  picture is `MediaSource.picture`, the full decode at the screen's size on Android. Videos
  show a play mark until G3. Not yet: growing from the cell, a pager that follows the finger
  (K11), zoom (K9), the details sheet, share, favourite and delete.
- Done (2026-12-10), without K9 and K11, which the app stands in for (FEEDBACK, gallery 24):
  the viewer lies over the grid, so a photo grows from its cell when tapped and the grid keeps
  where it was scrolled to. The pages follow a sideways finger and glide to the next photo
  past 15 % of the width or on a flick, a third as far past the ends. A double tap zooms to
  2.5 × about the finger and back; a pinch zooms between 1 and 8 × about the point between
  the fingers; a zoomed photo pans and hands the rest of a sideways drag to the pages at its
  edge. A pull down shrinks the photo over the darkening grid and, past 12 % of the height or
  flicked, closes it back into its cell (a photo reached by swiping shrinks away instead); a
  pull up opens the details. A tap shows or hides the bars, once it is clear it was no double
  tap. The photo reaches under the system bars, the viewer's bars keep out of them. The
  thumbnail shows at once under the picture; zoomed, the picture is decoded again larger, at
  8 MP at the most. A picture that cannot be read says so. The details add the camera, the
  exposure and the place from the photo's EXIF (`ACCESS_MEDIA_LOCATION`, which Android grants
  without a dialog, and the original through `setRequireOriginal`).
- Checked on the S24 with three made-up test pictures (one of 48 MP with EXIF), removed
  afterwards: a half swipe shows the next photo coming with a gap between, the release
  glides there; a double tap zooms the 48 MP picture sharply and a drag pans it; the pull up
  shows camera, exposure and the place; a pull down shrinks the photo over the album and
  closes it. The pinch was checked in the tests only (adb has one finger).
- Left for later: tiles at the zoom's resolution, so that a 200 MP photo zooms to its pixels
  (K9; the decode stops at 8 MP), a fling that carries a zoomed photo on, rubber bands at its
  edges, a map for the place, and the grid under the viewer hidden from screen readers.

### G3 · Videos

- A video plays in a `PlatformView` with Android's `MediaPlayer` on a `TextureView` or
  `SurfaceView`, which adds no dependency. Controls (play, seek bar, mute, time) painted by
  kpui over the picture: that is K12. Until K12, the controls sat below the video, and the
  limit went into FEEDBACK.md; since K12 they lie over it.
- Swiping away pauses and frees the player; only the page in front has one.
- Motion photos (Samsung writes the video into the JPEG) can follow later; they are noted, not
  planned.
- Tests: the model's play and pause state; the platform view's box in the viewer.
- On the phone: a 4K video from the camera plays smoothly, seeks, and keeps playing on rotation.

- Built: `gallery/Video.kt` (`VideoModel`, and `VideoPlayer` and `VideoListener` for the
  platform) in common code; `MediaSource.player` hands out a player for the video in front,
  `SampleMedia` a made-up one that plays by a clock. The viewer fits a video between its bars
  and the controls (play, position, seek bar, length, sound) below it; a tap hides them and
  the video has the screen, a double tap skips ten seconds back or on, and at its end the
  thumbnail shows with a play mark that starts it again. The app in the background frees the
  player (`onStop`; back only stops a task's first activity on Android 12+) and comes back
  paused where it was. On Android `AndroidVideo` is a `MediaPlayer` on a `TextureView`, which
  moves with the pages as kpui places it; it asks for the audio focus and pauses when another
  app takes it. kpui Photos also opens videos from other apps (G6's viewer). Eight cases in
  `GalleryVideoTest`, one screenshot (`photos-viewer-video`). Checked on the S24 with made-up
  videos: a 4K one plays on the hardware decoder, a portrait one with rotation metadata shows
  upright, seeking, pausing, the end and rotation work. Each step of the position costs a
  frame of about 8 ms (FEEDBACK.md, gallery 38).
- Left for later: motion photos; headphones unplugged
  (`ACTION_AUDIO_BECOMING_NOISY`) do not pause it yet; HDR videos show as the platform's
  `TextureView` maps them.

### G4 · Albums

- Albums from the bucket of each file (Camera, Screenshots, WhatsApp Images, Downloads): a grid
  of covers with counts, and each album as G1's grid. Favourites as an album of their own
  (`MediaStore.Images.Media.IS_FAVORITE`, Android 11+).
- Tests: grouping made-up media into albums, the cover is the newest.
- Done (2026-12-09): `gallery/Albums.kt` (`Album`, `albumsOf`, `albumCount`), tabs Photos and
  Albums at the bottom as Samsung's Gallery has them, and an album open as a grid without day
  headers, its name and counts above. Built after Samsung's "Alben": Recent (all media) and
  Favourites first (also while there are none), then Camera and Screenshots, then every other
  folder by its newest photo; two cards a row on a phone, the newest photo as the cover. The
  viewer steps through the open album only, and back goes viewer → album → albums.
  `AndroidMedia` reads `is_favorite` on Android 11+.
- Checked on the S24 against Samsung Gallery with a real library: the same counts for all
  media, Favourites, Camera (photos and videos apart), Screenshots and Download.
- Left for later: dragging albums into an order.
- Albums of one's own (2026-12-23): "+" over the albums asks for a name and opens the new
  album, whose "Add photos" shows all photos that are not in it yet, by day, to choose from.
  The selection's bar and a photo's menu have "Add to an album" too, with the albums to choose
  from and a new one. In an own album the selection can be taken out again, and a line at the
  bottom says what happened, with Undo. Such an album is a list and no folder
  (`OwnAlbum`): no file is moved, Android asks nothing, a photo can be in several, and
  deleting the album leaves its photos. Renaming, deleting (after a question), pinning, hiding
  and a chosen cover work as for the others, and the search finds the photos by the album's
  name. Kept in the app's settings with each photo's number, time and file name, so that a
  library the system numbers anew still finds them, and one in the trash is back in its albums
  when it is restored. The price: other gallery apps do not see these albums, and clearing the
  app's data loses them. Nine cases in `GalleryOwnAlbumsTest`, screenshots `photos-own-album*`.
  Left: the look at it on the S24.
- Pinned and hidden albums (2026-12-22): a long press or a right click on a folder's album
  offers to pin it to the top, in the order they were pinned and with a pin beside the name,
  and to hide it. Hidden ones are behind a line under the albums, which opens them, so none is
  lost; only the card is put away, the photos stay among the photos by day and in the search.
  Kept in the app's settings (`AlbumOrder`), also for a folder that is empty for a while. A
  case in `GalleryTest`, screenshot `photos-albums-arranged`.
- The album's cover (2026-12-22): a photo opened from an album offers "Use as album cover" in
  its menu, and to leave it to the newest again. A cover whose photo is gone from the album is
  the newest too. A case in `GalleryTest`.
- The albums keep their place (2026-12-21): closing an album goes back to where the list was,
  as Samsung's Gallery does; the app had this since the screens below the top keep their
  state (a592d369), and `GalleryAlbumScrollTest` now holds it, after a while in the album
  and a photo opened in it. Switching from the albums to the photos and back still put both
  at their top: each tab's page is now kept in a hidden box while the other shows
  (FEEDBACK.md, apps 167).

### G5 · Share, delete, trash, favourites

- Share: `ACTION_SEND` and `ACTION_SEND_MULTIPLE` with the media's content URIs (K5's sharing
  half).
- Delete and trash with the system's confirmation: `MediaStore.createTrashRequest` (Android
  11+), `createDeleteRequest` and `createFavoriteRequest`, whose `IntentSender` K10 awaits. The
  "Media management" special access (`MANAGE_MEDIA`, Android 12+) skips the dialog when the
  user grants it; the settings link there.
- A trash album lists trashed items (`MediaStore.QUERY_ARG_MATCH_TRASHED`) with restore and
  delete for good; Android removes them itself after 30 days. Samsung's Gallery keeps a trash
  of its own that this one does not see; the app says so once.
- "Set as wallpaper" (`WallpaperManager.getCropAndSetWallpaperIntent`) and "Open with".
- Tests: the model after a delete the user confirms and one the user refuses.
- On the phone: trash a photo, find it in the trash, restore it, and see it in Samsung's
  Gallery again.
- Done (2026-12-09): the viewer's bar as Samsung's (favourite, edit, share, move to the trash),
  a menu with Details, Set as wallpaper and Open with, and a details sheet (date, name, album,
  resolution, size, length). The trash sits behind a button on the Albums page: a grid with
  the days each item has left, Restore and Delete in its viewer, and Empty. Trashing shows the
  next older photo, as Samsung's viewer does. `MediaSource` has `share`, `favorite`, `trash`,
  `restore`, `delete`, `trashed`, `setAsWallpaper` and `openWith`; `AndroidMedia` asks through
  K10's `IntentSenderRequest` and `ActivityResultRequest`, so the gallery needs no request
  codes. Sharing goes through the source (a chooser), not yet through K5.
- Checked on the S24 with a test picture pushed for it (no photo of the maintainer's was
  touched): favourite without a dialog (Android 17 asks none for it), trash with the system's
  dialog, refused and then allowed, the trash with the picture's thumbnail, restore, the share
  sheet with the picture, the wallpaper cropper, details, and delete for good. Samsung's own
  trash is not in the `MediaStore`: the phone's trash showed only the test picture.
- Left for later: "Media management" (`MANAGE_MEDIA`) to skip the dialogs, with its settings
  link; an undo after trashing; sharing and deleting several at once (G7's selection).

### G6 · The default viewer

- Intent filters for `ACTION_VIEW` on `image/*` and `video/*`, and `MediaStore.ACTION_REVIEW`
  (which cameras send for their last shot), so that files, messages and the camera open photos
  here once the user chooses it. A photo opened this way shows alone or, when it is in the
  library, among its neighbours.
- Samsung's camera may open Samsung's Gallery from its thumbnail whatever the default is; the
  item records what the S24 does rather than working around it.
- On the phone: a photo from a file manager and one from a chat open in kpui's viewer.
- Done (2026-12-09): `PhotoViewerActivity` takes `ACTION_VIEW` (`content:` and `file:`) and
  both review actions for `image/*`, with no task affinity, so that a sender's `NEW_TASK` does
  not put it into the launcher's task. `GalleryModel.openExternal` shows the picture at once
  on its own (its name and size in the bar), and among its neighbours once it is found in the
  library: a `MediaStore` URI names its id, any other URI is looked up by name and size. On its
  own it is not edited, shared or deleted; back, the system's or the bar's, returns to the app
  that opened it. Since G3 it takes `video/*` as well; it is not the phone's default for
  videos unless the user picks it.
- Checked on the S24: Android lists kpui Photos for `ACTION_VIEW` and `ACTION_REVIEW` on
  pictures; a review of the newest photo and a `file:` screenshot both open among their
  neighbours (swiping goes on through the library); back returns. Not checked: a real file
  manager's or chat's own provider (only Samsung's apps, the defaults, open there now), and
  what Samsung's camera does from its thumbnail.
- Found: a picture that cannot be read was loaded about 140 times a second while shown (a
  file in a `.nomedia` folder, refused by scoped storage). Fixed in the framework on its own
  branch (`fix/image-load-failure-loop`); once it is in, the viewer can say "This picture
  cannot be opened" with `ImageLoader.hasFailed` instead of staying black.

**From here the gallery is meant to be used daily.** G7 to G9 follow from what that use finds.

### G7 · Selection, a fast scroller and pinch for columns

- A long press selects (I4), dragging over cells extends the selection, and the bar shares,
  deletes or adds the selection to favourites.
- A scrollbar that can be dragged (I2's) with the month under the thumb while dragging.
- Pinch in the grid changes between three and seven columns, anchored on the photo under the
  fingers.
- Done (2026-12-10), in the photos and in an album: a long press selects, and the finger,
  held, goes on selecting everything between the first photo and the one under it; taps then
  add and remove, a day's check selects the day, "All" everything, and back or × ends it. The
  bar shares, favourites (or unfavourites when all were) and trashes the selection with one
  confirmation (G5's). A strip along the right edge scrubs: the finger's height is the
  position in the grid, with a thumb and the month beside it ("September 2025"); a tap there
  is a tap on the cell beneath. Two fingers spread or close by 30 % to change the grid by a
  column, between three and seven, keeping the photo under them in view. A mouse selects
  with a right click.
- Checked on the S24 (`input motionevent`): a long press and drag over two rows selects five
  photos and the day's check follows; scrubbing jumps to last summer with the month beside
  the thumb, and the release opens nothing. The pinch was checked in the tests only (adb has
  one finger).
- The grid scrolls by itself while a selecting finger rests near its upper or lower edge, the
  faster the nearer, and selects what comes under the finger; a long press that stays where it
  is scrolls nothing. The drag belongs to the grid and no longer to the photo pressed, which
  is gone from the list once it is out of sight. A case in `GalleryTest`; the feel of its
  speed on the S24 is still to be checked.
- Left for later: a thumb that shows while the list is flung (the list tells nobody that it
  scrolled), and month headers when zoomed out to seven. The columns are kept across starts
  since U2.

### G8 · Search and places

- Search by album, date ("2025", "July") and file name; places from the photos' positions
  grouped by town, with Android's `Geocoder` where the device offers it, and nothing sent
  anywhere else.
- Built: a search button over the photos and the albums opens `GalleryScreen.Search`. A query
  is words, and a photo is found when each starts a word of its album (a favourite is also in
  "Favourites", a video in "videos"), of the month and day it was taken as the phone's
  language writes them ("2026", "Nov", "4 Dec"), or of its place, or is part of its file name
  (`MediaSearch` in `gallery/Places.kt`). The results show by day like the photos, with the
  albums and places the query names as chips above them. With an empty query the search shows
  the places: `PlaceIndex` reads each photo's position from its EXIF (on Android through a
  file descriptor on the original, with `ACCESS_MEDIA_LOCATION`, four reads at a time), asks
  `MediaSource.townAt` once per cell of about 2 km, and groups the photos by town, the town
  with the most first; a place opens as an album. Without a geocoder, or without an answer,
  a place is named by its coarse coordinates and asked again on the next start. Positions and
  towns are appended to `gallery-places.txt` in the app's no-backup files, so a later start
  reads only new photos; the file is rewritten without deleted photos once a read is
  complete. Nothing is read before the search first opens. Android's geocoder is the phone's
  (Google's on the S24), which asks its server with the coordinates of one photo per cell;
  nothing else leaves the phone. Ten cases in `GallerySearchTest`, four screenshots.
- The names are the user's choice since 2026-12-24, and off until then: "Show town names" under
  "Places" in the search (`GalleryModel.townNames`, kept in the settings) says that Android looks
  them up, on most phones at Google, and what it is told. While it is off, `townAt` is never
  called, the places go by their coordinates, also those whose town is known from before, and
  nothing about them leaves the phone. Turned off in the middle, the next place is not asked for
  any more. A phone without a geocoder does not show the switch. Four more cases in
  `GallerySearchTest`, a screenshot (`photos-search-town-names`).
- Checked on the S24 (release build): about 3000 photos read for their positions in about four
  seconds; two made-up pictures with GPS in their EXIF showed at once
  as places, named by Google's geocoder in the town's own language ("Graz", "Lisboa"); the
  search by place, year ("2025"), album ("camera") and month ("dec"); and after the process
  was stopped, the places came back from the file without reading again.

### G9 · Simple edits

- Rotate and crop, saved as a new file next to the original (`MediaStore` insert with
  `IS_PENDING`); the original is changed only with `createWriteRequest`.
- Done (2026-12-08), modelled on Samsung Gallery's editor: a crop panel (turn a quarter,
  mirror, Free, Original, 1:1, 3:4, 4:3, 9:16 and 16:9, a box with thirds and four corner
  handles that keep a fixed shape, the box dragged to move it) and an adjust panel
  (brightness, contrast and saturation on one slider each). Undo and redo, where a drag of a
  slider or a corner is one step; Reset, itself undoable; Save copy. `PhotoEdit` is the edit
  as data and applies it to ARGB `Pixels` in common code (turn, mirror, crop in the turned
  picture, a colour matrix); `PhotoEditor` keeps the preview at 1440 pixels a side and saves
  from the picture decoded at up to 4096 (a 200 MP photo would not fit in memory). The
  original is never changed.
- Saving: Android inserts a JPEG into the original's `RELATIVE_PATH` with `IS_PENDING` until
  it is written, with the original's date in its EXIF (the scan on publishing ignores the
  `DATE_TAKEN` column), so the copy sits beside the original in the grid and the viewer
  shows it. The desktop writes `name-edited.jpg` beside the file with its date.
- Tests (`GalleryTest`): opening and leaving the viewer, stepping to both ends, no editor for
  videos, pixels after turning, mirroring, cropping and the sliders, the crop following a
  turn, the editor's steps with undo, redo and reset, a slider drag as one step, and saving a
  copy beside the original. Screenshots `photos-viewer`, `photos-edit-crop`,
  `photos-edit-adjust`. Tried on the S24: open, swipe, turn, 1:1, a corner drag, saturation,
  save; the copy appears in `DCIM/Camera` and opens.
- Straightening (2026-12-24): a slider between "Turn" and "Mirror" leans the picture by up to 30
  degrees to either side, in halves, and enlarges it until no empty corner is left
  (`PhotoEdit.tilt`); a tap on the number takes it back. A saved copy keeps the camera, the
  exposure and the place of its original on Android: before, an edited photo was gone from its
  place under "Search". The preview shows the newest edit while a slider moves, where every step
  used to drop the picture the last one had begun. Fixed on the way: a mirrored photo turned
  against the clock, and its crop with it. Four cases more in `GalleryTest`, the screenshot
  `photos-edit-straighten`. Left: the desktop's copies still lose their EXIF.
- Light, colour and filters (2026-12-25), what Samsung Gallery's editor has under "Tone" and
  "Filters": twelve sliders where there were three (brightness, exposure, contrast, highlights,
  shadows, saturation, warmth, tint, sharpness, definition, vignette, grain), "Auto", which sets
  them by the picture's own histogram as one step, and twelve filters, each previewed on the
  picture itself and as strong as its slider says. A dot marks the sliders that were moved; a tap
  on a slider's name takes it back. A finger that rests on the picture shows it as it was. All of
  it in common code (`PhotoLight.kt`): curves by a pixel's brightness, one colour matrix, and two
  blurs of the brightness for the edges. What depends on a size takes it from the picture's, so
  that a saved copy looks like its preview (`aLargePictureLooksLikeItsPreview`), and the copy is
  coloured in the memory it already has. On a laptop's JVM each costs between 110 and 420 ms for
  12.6 megapixels. Nine cases more in `GalleryTest`, the screenshot `photos-edit-filters`.
- Drawing, words and stickers (2026-12-25): "Draw" has a pen, a marker one sees through, a mosaic
  for faces and number plates (it takes the mean of a block of the finished picture, so nothing
  is left to read) and an eraser that takes a whole stroke; "Text" puts words, or one of twenty
  emoji, on the photo, dragged with a finger, turned and sized by their corner, in nine inks and
  on a coloured field. Marks are kept in fractions of the uncropped photo and turn, mirror and
  lean with it, so a crop can still change after drawing; each stroke, move and word is one
  "Undo". The letters come from the platform's own fonts (`MediaSource.write`), and are drawn
  into the photo only when it is saved. `PhotoMarksTest`, the screenshots `photos-edit-draw` and
  `photos-edit-text`. Left: in the browser there is no "Text" yet.
- Saving to the photo itself (2026-12-25): "Save" asks whether to change this photo or save a
  copy, on Android 11 and newer, for JPEG, PNG and WebP. Android asks the user once more
  (`createWriteRequest`), unless the photo is the app's own. The file as it was is kept, byte for
  byte and with its place, in the app's own storage (`PhotoOriginals.kt`): the editor offers
  "Revert" as long as the photo is still the one that was saved, also after several edits, and
  what belongs to no photo any more goes after a month. The new picture is written whole into the
  app's cache first and the original is kept before the photo is touched, so neither a full
  storage nor the app's end in between loses it. A picture's cache key says when its file changed
  now, so a photo that another app edited is shown anew too. `aPhotoIsSavedOverAndItsOriginalBroughtBack`,
  the screenshots `photos-edit-save` and `photos-edit-original`. Left: a HEIF photo can only be
  saved as a copy; a photo with more than 4096 pixels a side is saved smaller, as a copy is; the
  kept originals go with the app when it is uninstalled; and the desktop saves copies only.
- Single colours (2026-12-25): "Colours" among the sliders changes hue, saturation and brightness
  of the reds, the oranges, ... eight of them, by themselves; a tap on the photo chooses the
  colour that is there, and "Only this" makes the others grey. A pixel between two colours gets
  its share of both (`aSunsetGetsNoEdges`), near-greys keep out of it, a turned hue stays as
  bright as it was. It comes before the filters, so a filter without colours can be given a dark
  sky. `PhotoColours.kt`, the screenshot `photos-edit-colours`.
- Taking things out (2026-12-25): on "Remove" a finger paints over a thing or circles it, and
  the phone fills the gap from the rest of the photo, with no service and no model
  (`PhotoRemoval.kt`): the best-fitting 7 × 7 patches ("PatchMatch"), found in a small picture
  first and then in finer ones, neighbours made to come from the same place, their brightness
  fitted to what is around. Kept is from where each pixel comes and not what it is, so the
  search runs on the preview and the saved picture still gets the filling at its own sharpness
  (`aLargePhotoIsFilledAsItsPreview`). On a laptop's JVM a tenth of the picture takes about a
  second; it shows how far it is and can be cancelled. It is good at grass, sky, walls, water and
  straight edges, and knows nothing of what a photo shows: where half a face or a wheel would
  have to be made up, it cannot. `PhotoRemovalTest`, the screenshot `photos-edit-remove`.
- Videos (2026-12-25): "Edit" on a video opens the same editor. "Trim" has a strip of its
  pictures with a grip at both ends of what is kept, the speed (0.25 to 4 times, voices as high
  as they were) and the sound on or off; turn, mirror, straighten, crop, the filters and the
  sliders that a colour matrix can do (brightness, contrast, saturation, warmth, tint) are the
  photo's own panels on the picture the video stands at, with the same steps to undo. The copy is
  written with the platform's codecs, no dependency (`VideoExport.kt`): the decoder draws into a
  texture, OpenGL turns, crops and colours it into the encoder's surface; H.264 up to 4K and 60
  pictures a second, HDR becomes SDR. A copy that is only shorter, turned by quarters or silent
  is not encoded at all where it begins at a key frame, so it loses nothing. It keeps the
  original's date and place, shows how far it is, and can be cancelled. The player shows the
  edit while it plays (`TextureView`'s transform and a colour filter). `cameFrom` says for both
  where a picture's corners come from and is tested against the photo's pixels; `Tempo` stretches
  the sound. `VideoEditTest`, the screenshots `photos-edit-video` and `photos-edit-video-filter`;
  on an Android 11 emulator checked against ffmpeg's own turn, crop and speed. Not tried on a
  phone: how long 4K takes, what it costs in battery, HDR.
- Drawing and words on a video (2026-12-26): "Draw" (pen, marker, eraser) and "Text" (words on
  a field or without, stickers) are the photo's panels on the picture the video stands at; what
  is drawn stays on the video from its first picture to its last. There is no mosaic, which is
  made of the pixels under it. Under "Trim" the marks lie over the playing video, which is drawn
  in place. For the copy, `markLayer` paints them once into a clear picture of the video's
  size, with the photo's own painter, and the shader lays that over each picture after the
  colours, so that a filter leaves them theirs. `VideoEditTest` compares the layer over a
  picture with the same edit of a photo; the screenshots `photos-edit-video-draw` and
  `photos-edit-video-marks`.
- Saving in the background (2026-12-26): while a video is saved, a foreground service
  (`VideoSaveService`, "media processing", "data sync" before Android 15) and a wake lock keep the
  app at it after the user left it or the screen went off, with the progress in a notification
  that brings the editor back. The export stays in the gallery's coroutine; the service only
  stands by and ends with it, also when it is cancelled. The page then says "It goes on when you
  leave the app." and no longer keeps the screen on. Photos' own app asks for the three
  permissions of such a service and for the wake lock, none of which the user is asked about;
  without the permission for notifications the service runs all the same and only its
  notification is not shown. A host without the service in its manifest saves as before.
- Left for later: putting several videos together, music under one, and marks that come and go at
  a time of the video. For photos a filter of one's own taken from another photo, and a preview drawn by the GPU
  instead of pixels on the CPU (FEEDBACK.md, "Everyday apps" 13).

**In the browser** (2026-12-25): the page of the example apps (`/try/?app=photos`) opens a
folder of the user's own beside the made-up photos, with the folders in it as albums
(`FolderMedia` on what the files app has for that, W4). When, where and with what a photo was
taken is in its first 128 KB, which `PhotoHead` reads in common code; other files go by when they
were changed. In Chromium's browsers the editor saves its copies into the folder and the trash is
the one the files app has there; Firefox and Safari hand the files over to be looked at, and the
app offers neither. Favourites are kept by the page, since a file has no place for them. Videos
play in the viewer as on a phone (`WebVideo`): a `<video>` behind the canvas, which is see-through
there. What the browser has no decoder for says so, and "Open with" still opens it in a tab.
6,000 photos take 6 to 7 seconds at every visit, and the app counts along. `PhotoHeadTest`;
`FolderMediaTest` on the browser's own storage and `WebVideoTest`, in Chrome and Firefox.

## Messages

### S1 · Reading the phone's messages

- `MessageStore` reads `Telephony.Sms` and `Telephony.Mms` (`READ_SMS`): conversations from
  `Telephony.Threads`, each with its contact (U3), the last message and unread count;
  conversations as V2 lists that start at the end.
- Reading needs no role, so S1 runs while Samsung's app is still the default. It is the test
  that kpui shows every conversation the phone has, MMS parts included, before it is trusted
  to write them.
- RCS chats (Samsung's and Google's "chat" messages) are not in these providers and no app but
  the system's can read or send them. Switching the default turns RCS off on the S24, and the
  people writing to this phone get SMS instead. The roadmap says so plainly. S8 shows those
  chats as far as the system app's notifications allow, while that app stays the default.
- Archived (2026-12-21): "Archive" in a conversation's menu takes it out of the list into the
  "Archived" folder of the list's menu, where it opens as from the list and "Unarchive" gives
  it back; as in Google's Messages, a new message in it brings it back by itself.
  The mark is the app's own, kept in its settings with the time of the conversation's latest
  message (`MessageStore.archived`); the phone's messages are not changed. On Android the
  `messages` preferences hold it as "thread:millis". `MessagesArchiveTest`; screenshot
  `messages-archived-dark`. Not tried on the S24 yet.
- Tests: made-up conversations, sorting by the last message, a thread with SMS and MMS.
- On the phone: the conversation list matches Samsung's Messages, conversation by
  conversation.
- Done: `messages/` (`MessageStore`, `MessagesModel`, `MessagesView`, `SampleMessages`) and
  `AndroidMessages` with a "kpui Messages" activity in the Android example. Conversations come
  from `content://mms-sms/conversations` and the canonical addresses. A conversation's SMS and
  MMS (its parts from `content://mms/part`, a group's senders from its addresses) are merged by
  time, the latest 500. MMS pictures are decoded only when their row is shown, at most 720
  pixels a side, 40 kept. `Dates` moved to the apps' common code for this, and phone numbers
  of the phone's own country are now shown in national form, as the system's apps show them.
- A short conversation (2026-12-21) sits at the bottom, right above the composer or the bar
  that says why there is none, as in Google's Messages, not under the header; a long one still
  starts at its end. Up to 40 rows a conversation is a plain column at the bottom of its
  space, longer ones the list that builds only what is in view (FEEDBACK.md, apps 160).
  `MessagesShortThreadTest`; screenshot `messages-short-dark`.
- Checked on the S24 against Google Messages, which is the default SMS app there, not Samsung's:
  - The conversations, their order, names and numbers are the same.
  - A conversation whose last messages were RCS chats has a later date in the threads table
    than any message the providers hold, and no snippet. The app says "Chat message" in the
    list and explains in the conversation that only the phone's own app can show those.
  - The unread counts differ from Google's. Google Messages keeps what was read in its own
    database and does not mark every message read in the provider, so the provider's `read`
    is behind. Only the default SMS app may write it (S2).
  - The phone holds MMS with text only. The picture path is covered by the tests and the
    screenshot, not by the phone.
- Left for later, as Google's app has them: search, archived and spam folders,
  copying a code from a message, and a thread anchored to the bottom when it is short.
- Copying a code (2026-12-21): a received message with a one-time code ("Your verification
  code is 481 516", "G-482913", "Ihre mTAN … lautet 58371294") has a "Copy code" chip under
  it; a tap puts the digits on the clipboard, without the spaces or dashes that group them,
  and the chip says "Copied" for a moment. `oneTimeCode` (`messages/OneTimeCode.kt`) takes 4
  to 8 digits, in one piece or in groups of one length, nearest to a word that names a code
  (code, PIN, TAN, OTP, password, verification and their German forms), and leaves out phone
  numbers, dates, times, amounts, years the word does not name directly and numbers inside
  words or references. `MessagesCodeTest` has 23 real-looking messages with codes, in German
  and English, and 19 numbers that are none; screenshot `messages-code`. Not checked on the
  S24 yet (no code arrived there during the work).
- Links (2026-12-23): web addresses in a message are underlined and open in the browser
  (`linksIn` in `messages/Links.kt`: `https://…`, `www.…` and `dhl.de/…`, without the sentence's
  punctuation; what was reported as spam has none). Under the message a chip offers "Preview of
  sho.rt"; a tap loads the page's title, a line of text and its picture as a card, with the site
  the link leads to in the end, which a short link hides. Nothing is loaded by itself, as Google's
  app does it: a link made for one person tells its sender that the number is in use, and one that
  signs in can be used up by reading it. `links/WebLinks.kt` asks over HTTPS only, without cookies,
  reads no more than a page's head and never asks an address in the user's own network.
  `MessagesLinksTest`; screenshots `messages-links*`; read from the cloud against nodejs.org,
  gitlab.com, crates.io and pub.dev. Left: the look at it on the S24.
- Phone numbers, e-mail addresses, street addresses and dates (2026-12-23): `findsIn`
  (`messages/TextFinds.kt`) underlines them as links are, in the German and English ways to
  write them, and a tap opens the dial pad, a new e-mail, Maps or a new event in the calendar,
  never a call or a saved event. An event takes the line it stands in as its title, the whole
  message as its note and the address in it as its place; "tomorrow" and "Friday" count from
  the day the message came. It would rather miss something than underline what is none: a
  customer's or parcel's number, an IBAN, a one-time code, "Platz 3", a past date and a day
  without a time ("bis morgen") stay text. `MessagesFindsTest` holds about 140 real-looking
  texts; screenshots `messages-finds*`. Left: a town without its postal code is only taken at
  the end of a sentence; street names of other languages; dates with slashes, which are read
  differently in London and New York; the S24.

### S2 · Becoming the default SMS app

What Android requires before `ROLE_SMS` is granted (`RoleManager.isRoleAvailable` and the
role's checks):

- A `BroadcastReceiver` for `Telephony.Sms.Intents.SMS_DELIVER_ACTION`, protected by
  `android.permission.BROADCAST_SMS`. Only the default app gets this broadcast, and it must
  write the message into `Telephony.Sms.Inbox` itself: if it does not, the message is lost.
- A `BroadcastReceiver` for `WAP_PUSH_DELIVER_ACTION` with the mime type
  `application/vnd.wap.mms-message`, protected by `BROADCAST_WAP_PUSH` (incoming MMS).
- An activity for `ACTION_SENDTO` with the schemes `sms`, `smsto`, `mms` and `mmsto`.
- A service for `TelephonyManager.ACTION_RESPOND_VIA_MESSAGE` with the same schemes, protected
  by `SEND_RESPOND_VIA_MESSAGE` (the quick replies when a call is declined).
- The permissions `SEND_SMS`, `RECEIVE_SMS`, `READ_SMS`, `RECEIVE_MMS` and
  `RECEIVE_WAP_PUSH`.

Then:

- Asking for the role through U1, with a page before it that says what changes (RCS, S7's way
  back). The receivers store first and notify second, in a `goAsync` block, never through the
  UI: a message must be stored when the app's activity never starts.
- Marking as read writes `Telephony.Sms.READ`, so the badge on the launcher (H9) and Samsung's
  app agree when the user switches back.
- Tests: the receiver's storing logic against a fake store (common code where possible), an
  incoming message in a conversation that is open.
- On the phone, with a second phone or SIM that sends test messages: become the default,
  receive while the app is closed, while it is open, and while the phone is locked; switch
  back to Samsung's app and find every message there.
- Done: `MessageArrival` (store first, then notify) and
  `MessageNotifier` (one K6 conversation notification per conversation with unread messages,
  "Mark as read", a tap that opens the conversation; none for the conversation on screen,
  which is marked read instead) in `messages/Arrival.kt`; `joinParts` for long SMS and a
  reader of the network's MMS announcement (`MmsNotice`, `M-Notification.ind`, written from
  OMA-TS-MMS_ENC) in `messages/Incoming.kt`. The store writes: `storeIncoming`,
  `storeMmsNotice` (an MMS row of type notification, as AOSP's app keeps one until it is
  fetched; the bubble says "Picture message · 180 KB, not fetched yet" until S4),
  `markRead` and `conversationWith`. A page says what changes before the role is asked for,
  reached from a bar on the list and from the conversation; after the role it asks for
  notifications. On Android `SmsDeliverReceiver` and `MmsDeliverReceiver` store in a `goAsync`
  block without the UI, `RespondViaMessageService` sends the quick replies of a declined call
  through `SmsSending` (outbox first, then sent or failed by the radio's report, which S3
  builds on), and `MessagesActivity` answers `sms:`/`smsto:`/`mms:`/`mmsto:` links with that
  number's conversation. Ten cases in `MessagesDefaultAppTest`, a screenshot of the page.
- Checked on the emulator (Android 17), which takes SMS from `adb emu sms send`: the system's
  dialog offers kpui for the role; messages arrive with the list open (live), with the app in
  the background, and with its process killed (the receiver starts it, stores and notifies);
  a tap on the notification opens its conversation and marks it read, "Mark as read" works
  without the app, an `smsto:` link opens an empty conversation. Not checked: an incoming MMS
  (the emulator cannot send one; the reader is tested on a PDU built by hand) and the quick
  reply (kpui's own call screen, the emulator's phone app, has none yet).
- Checked on the S24 with the maintainer, who sent SMS from a second phone (RCS turned off
  there for it): Samsung's role dialog offered kpui; messages arrived with the list open, with
  the app closed and with the phone locked, each stored and in one conversation notification;
  a tap opened the conversation and marked its messages read in the provider. Then the role
  went back to Google Messages, which showed every message. The list kept its first row on
  screen when the conversation that came in moved above it (FEEDBACK.md 65).

### S3 · Writing: the composer, sending, delivery

- The composer grows to a few lines (I1) and types like every other app with Samsung's
  keyboard, suggestions and swipe typing (M7 part 2). Long messages are split by
  `SmsManager.divideMessage` and sent with `sendMultipartTextMessage`; the counter shows the
  parts.
- Each message is written to `Telephony.Sms.Outbox` first, then moves to sent or failed by the
  `PendingIntent`s of sending and delivery, which update the bubble (sending, sent, delivered,
  failed with "tap to retry").
- A long press on a bubble (I4) opens copy, forward, delete and details; selecting part of the
  text waits for I5.
- Drafts stay per conversation (`Telephony.Sms.Draft`).
- On the phone: send, airplane mode, a failed message, retry, delivered report.
- Done: the composer is a `textArea` of one line that grows to
  140 px, with a send button that keeps the focus (and the keyboard) in it; from 20 characters
  left, `SmsLength` (`messages/Outgoing.kt`, GSM 7-bit with its extension table, or UCS-2)
  shows what is left and in how many parts it goes. The store got `send`, `retry`, `delete`,
  `draft` and `saveDraft`; on Android `SmsSending` writes the outbox row, sends the parts of
  `divideMessage` with a sent and a delivery report each, `SmsSentReceiver` moves the row to
  sent or failed and `SmsDeliveredReceiver` writes the network's status (GSM's TP-Status,
  CDMA's error class). The bubble says "Sending…", "Delivered" or "Not sent · Tap to retry".
  A long press (or a right click) opens a sheet with copy, forward (the list asks which
  conversation, whose composer gets the text), delete (after a question; only as the default
  app) and details. The draft is kept when the user leaves the conversation or the app, not on
  each key, and the list shows it as "Draft: …". Only the default app writes; a group
  conversation waits for MMS (S4). Eleven cases in `MessagesWritingTest`, three screenshots.
- Checked on the emulator (Android 17), which delivers SMS to its own number with a delivery
  report: a message went from outbox to sent and showed "Delivered"; in airplane mode it showed
  "Not sent · Tap to retry", and a tap after the network came back sent it; 173 characters
  showed "133 / 2" and went as one message in two parts; a draft stayed in the list and in the
  composer after the app was closed; a long press deleted a message from the provider, after
  the question. The keyboard (Gboard) stayed open after sending.
- Checked on the S24 with the maintainer, kpui the default SMS app for the test and Google
  Messages again after it: three SMS to the maintainer's second phone, typed with Samsung's
  keyboard (its suggestions and composing worked, the keyboard stayed open after sending). A
  short one and one of 173 characters ("116 / 2", sent in two parts, one row) showed
  "Delivered" from the network's report within seconds; one sent in airplane mode showed "Not
  sent · Tap to retry", and a tap once the network was back sent and delivered it. All three
  arrived on the second phone, the long one as one message. The field
  showed its line at the top while it was taller than the line; it now gets its height from
  its padding (FEEDBACK.md 69).
- The composer in the manner of the chat apps people know (the maintainer's wish of
  2026-12-18, WhatsApp as the model): the text sits in a filled, round field that also holds
  the buttons for a file and for pictures, and one round button beside it sends, or records a
  voice message while there is nothing to send; with only attachments in the composer the
  microphone moves into the field. Screenshots `messages-writing`, `messages-mms`,
  `messages-recording`.

### S4 · MMS: pictures and group chats

- Pictures and videos in MMS are shown with K8 and open in the viewer (G2). Attaching picks
  from the gallery's own picker or from K5's.
- Sending MMS takes a PDU that Android has no public API to build: `SmsManager.sendMultimediaMessage`
  takes a file with an encoded `M-Send.req`, and reading an incoming one means parsing its
  notification. The plan is an encoder and parser in common code, written from the OMA MMS
  encapsulation spec (a small binary format) rather than copying AOSP's hidden classes, with
  tests against PDUs taken from the phone's own messages; a library instead is decided in the
  item, with its reason in the PR.
- Group conversations are MMS with several recipients; the conversation shows the sender of
  each message.
- On the phone: send a photo to the second phone, receive one, a group of three.
- First part in: the PDUs in common code (`messages/Mms.kt`, written from OMA-TS-MMS_ENC and
  WAP-230-WSP, no library): `M-Send.req` with a SMIL layout, `M-Retrieve.conf` with its
  multipart body, `M-Send.conf`, `M-NotifyResp.ind` and `M-Acknowledge.ind`, texts in UTF-8,
  Latin-1 and UTF-16, and `mmsConversation`, which finds the conversation of a group message
  without this phone's own number. The composer picks pictures with the system's photo picker
  (`MessagePictures`), shows them above the field and sends them with the text as one MMS; a
  group conversation is written to as MMS to everyone. An announced MMS is fetched at once
  (`downloadMultimediaMessage`), stored as a message of its own in the conversation of all its
  people, and acknowledged to the network; one that failed or waited is fetched by a tap,
  until it expires. Pictures are shrunk to the network's limit (`getCarrierConfigValues`), drawn
  upright and saved as JPEG; a GIF that fits goes as it is. A tap on a picture opens kpui
  Photos' viewer. Nine cases in `MmsTest`, eight in `MessagesMmsTest`. Checked on the emulator:
  the photo picker with two pictures, the outbox, the phone's MMS service refusing (the
  emulator has MMS off) and the retry. It took a fix in K10 (`fix/request-result-uri-grants`):
  the picker's grant went to kpui's request activity and ended with it.
  Checked on the S24 with a second phone (Austrian network): two pictures and a text went out
  as one MMS (64 KB, shrunk to the network's 640 pixels) and arrived whole; a picture sent back
  was fetched without a tap, stored in the conversation under its sender, and shown; the
  viewer, which first filled the screen with it and named it by its row number, now fits it.
  Voice messages and other sounds play in their bubble (`MessageAudio`, `VoiceModel`): a play
  button, a bar to move through it, and its time; one plays at a time, it stops when the
  conversation is left and pauses when the app goes to the background, and on Android it
  takes the audio focus for a while, as a voice message does. Seven cases in
  `MessagesVoiceTest`. Checked on the S24 with a voice message from a second phone: its
  length shows before it plays, the bar moves along, and the music that played paused for it
  and went on after it.
- Second part in: **delivery reports**. An outgoing MMS asks for one: the M-Send.req carries
  the request and the telephony row keeps it, the network's M-Delivery.ind arrives as a WAP
  push like an announcement and is parsed (`MmsPdu.DELIVERY_IND`, `MmsDeliveryReport`), the
  message turns Delivered — which survives the process in the phone's preferences — and the
  line under the bubble says "· MMS · Delivered". **The phone's own number** is learned from
  the "to" of the MMS it receives (`OwnNumber`, kept as "own_number_seen") where the SIM
  carries none, once two different senders named it, since a message the phone got as Bcc
  names someone else there; so a group message finds the conversation of all its people. **Voice messages**
  record from a mic button in the composer (`MessageRecorder`; on Android MediaRecorder, AAC
  at 24 kbit/s and 16 kHz, mono, into the cache): while it records, the bar shows a red dot
  and the running time beside how long it may run; cancel throws the take away, stop keeps it
  as an attachment, and it stops by itself where the message is full (about a minute and a
  half in 300 KB, three minutes at most); leaving the conversation throws it away, and the
  file goes once it was sent or taken out; with it, a text goes as MMS. **Videos** the photo
  picker offers beside pictures (no type set): the bubble shows a frame the
  platform pulls out of the file (MediaMetadataRetriever), with its length and a play button
  over it, and a tap opens it in the viewer; **any other file** (a PDF, a contact card) comes
  through ACTION_GET_CONTENT and goes as a part of the MMS like the rest. **Size**: a video,
  sound or file larger than what the carrier's MMS takes is refused when it is picked, with a
  word above the composer; one whose size the picker did not say is read only up to that
  limit when it is sent, and if it does not fit nothing goes and the composer gets the message
  back. Four cases more in `MmsTest`, twelve in `MessagesMmsTest`. Checked on the desktop, in
  the suite and in the messages' screenshots.
  Left: on the phone, with a second phone, to check the report under a sent MMS, a recording
  sent on, a video attached and played, and a group of three; and the gallery's own picker.

### S5 · Notifications with reply

- K6 posts one notification per conversation (`MessagingStyle`), with the contact's photo, a
  reply that sends from the notification (`RemoteInput`) and "Mark as read". A channel per
  conversation lets Android's settings mute one.
- The launcher's badges (H9) count them like any other app's.
- Done: a conversation with one person has "Reply" beside "Mark as read". The reply goes as
  SMS through the store's `send` (outbox, sent and delivery reports as in S3) without the
  app, marks the conversation read, keeps a draft the user wrote in the app, and posts the
  notification again with the reply under the messages it answered, quietly (`alertOnce`):
  Android shows a reply as busy until the app posts again, so an empty reply posts again too.
  The next message notifies as before. A group gets no reply, since that would be MMS (S4);
  a reply while the conversation is on screen goes in and takes the notification away. Each
  notification names its thread as the conversation's `key` and carries the contact's photo
  (`icon`, and `senderIcon` on the messages), which K6 got for it: Android 11 and later show
  it among the conversations, with the photo, and its settings keep a channel per
  conversation. The conversation's ⋮ menu has "Notifications", which opens that page for the
  conversation alone through `Notifications.openSettings` (made for One UI, see below). Seven
  cases in `MessagesNotificationsTest`, and the `messages-menu` screenshot.
- Checked on the emulator (Android 17), kpui the default SMS app: an SMS showed as a
  conversation with "Reply" and "Mark as read"; a reply typed into the notification went out
  (`type=2` in `Telephony.Sms`), the incoming one became read, and the notification showed
  "You" and the reply under it. A long press offered Priority, Default and Silent for that
  conversation alone, and its settings page showed it under "Messages" with its own sound and
  vibration: turning vibration off there changed only that conversation's channel. Android
  keeps the importance of the default SMS app's channels, so Silent is greyed out there and
  choosing it in the shade changes nothing; muting one conversation is its sound and
  vibration. A contact with a photo showed it beside the notification, and a tap opened the
  conversation. Two senders gave two conversations.
- Checked on the S24 (One UI, Android 17) with the maintainer, kpui the default SMS app for the
  test and Google Messages again after it: an SMS from the second phone showed with the
  contact's photo, "Reply" and "Mark as read"; a reply typed into the notification went out as
  SMS, the incoming one became read, and the notification showed "You" and the reply. A tap
  opened the conversation. Android counts it as a conversation (its shortcut is valid), but One
  UI shows none of the conversation controls: a long press offers only the app's mute and
  settings, and the settings page for the conversation shows the "Messages" channel, since no
  channel of its own exists until something creates one. So the conversation's menu got
  "Notifications", which creates that channel (`setConversationId`, as Google Messages does)
  and opens One UI's page for the conversation alone. Checked again on the S24: the page showed
  the contact's photo with Priority, Reminder and Mute; with Mute chosen, the next SMS from the
  second phone arrived on the conversation's channel at low importance, without sound or
  pop-up. The launcher's badge counted the notification, on the phone's icon in the dock, since every kpui
  app is one package (FEEDBACK.md 73).

### S6 · Two SIMs, blocking, spam, search

- On a phone with two SIMs (`SubscriptionManager`), each conversation remembers its SIM, and
  sending uses `SmsManager` for that subscription.
- Blocked numbers through `BlockedNumberContract`, which only the default SMS and phone apps
  may change; blocked messages are not notified.
- Search over all messages, with the hits as a list that jumps to the message (V2's
  `ListHandle`).
- First part in, the search: a field over the conversations searches every conversation a
  moment after the typing stops (`MessageStore.search`; on Android SMS bodies and the text
  parts of MMS with SQLite's `LIKE`, which ignores case for ASCII letters only). The hits
  replace the list while the field holds something, the latest first, each with its
  conversation and the words around the match; a tap opens the conversation, moves its list to
  the message with the `ListHandle` and marks it until the conversation is left. Five cases in
  `MessagesSearchTest`, screenshot `messages-search`.
- Second part in, blocking: the conversation's ⋮ menu has **Block number** (not in a group,
  which has no one sender), and a blocked conversation shows a banner with **Unblock** above
  the composer and "Blocked" in its row. "Blocked numbers" in the list's ⋮ menu opens the
  list (`MessagesScreen.Blocked`), each number with the name of its conversation and its own
  **Unblock**. The list is the phone's own (`BlockedNumbers`; on Android
  `BlockedNumberContract` in `AndroidBlockedNumbers`), so the system itself drops SMS, MMS and
  calls from those numbers before any app sees them, and the phone app shares it; only the
  default SMS or phone app may read or change it, so all of this shows only while kpui is the
  default. Numbers match in any of their forms, senders such as "DHL" by their letters
  (`sameSender`). Five cases in `MessagesBlockingTest`, screenshots `messages-blocked` and
  `messages-blocked-list-dark`.
- Third part in, two SIMs: with two or more active SIMs (`MessageStore.sims`; on Android
  `SubscriptionManager` in `AndroidSims`, which needs `READ_PHONE_STATE`, granted with the SMS
  role) the composer shows the SIM a conversation sends with over the send button ("SIM 2"),
  and a tap lists the SIMs with their names to choose another. A conversation sends with the
  SIM chosen for it (kept in the app's settings), else the one its latest received SMS or MMS
  came in on (`sub_id`), else the phone's default for SMS (`simFor`). SMS and MMS go through
  the `SmsManager` of that subscription, and the row keeps it, so a retry takes the same SIM.
  The line under a bubble names the SIM a message came in on or went with ("10:00 · SIM 1",
  from `sub_id`). With one SIM nothing of this shows. Four cases in `MessagesSimsTest`,
  screenshot `messages-sims`. Not checked on a phone with two SIMs yet.
- Last part in, spam: **Report spam** in the conversation's ⋮ menu moves it out of the list
  into the spam folder ("Spam" in the list's ⋮ menu, with the count), blocks its sender where
  kpui may (not a group's people, one of whom may be a friend) and takes its notification
  away; its messages then arrive without one (`MessageNotifier` asks `MessageStore.spam`). A
  conversation opened from the folder says so in a banner with **Not spam**, which puts it
  back (its sender stays blocked until unblocked). The mark is the app's own (the provider
  has no column for it; on Android a set in the app's settings). Nothing guesses spam by
  itself: Android offers no public spam filter for SMS, and a guess that hides a real message
  is worse than a spam message seen. Four cases in `MessagesSpamTest`, screenshot
  `messages-spam`.
  Left: a check on a phone with two SIMs.
- Conversations without an end (2026-12-24): a conversation showed only its 500 latest messages,
  and nothing said that there were more. The list now asks for the page before
  (`MessageStore.messagesBefore`) 40 rows before its top comes into sight, and keeps its place
  while the older messages come in above; a search hit from any time opens at its message, with
  all that came after it. A change of the messages reads again as far as the user had scrolled,
  so no gap opens when many new ones arrive. Pages meet at a moment, not at an id: several
  messages of the same millisecond (a restored backup) are all there. A chat captured from a
  notification waits for the SMS around it. Six cases in `MessagesOlderTest`, one in
  `MessagesSearchTest`. It showed a mistake of kpui's list, which lost its place when it was
  scrolled in the frame that brought the new rows.

### S7 · Backup and moving back

- Export all conversations to a file (a readable format and one the app can import), so that
  trying the app risks nothing. Switching back to Samsung's app is one button that opens the
  system's default apps page.
- First part in: "Back up and restore" in the list's ⋮ menu opens a page of its own
  (`MessagesScreen.Backup`). **Back up** writes every SMS and MMS (received, sent and failed;
  not drafts, the outbox or MMS never fetched), pictures, videos and voice messages included,
  into one file where the user says (`ACTION_CREATE_DOCUMENT`, `messages-<date>.xml`). The
  format is the XML of SMS Backup & Restore (`messages/Backup.kt`, `SmsBackupXml`, written
  without a library): an `sms` element per SMS and an `mms` element with its parts in Base64
  and its addresses, the fields under the names of Android's `Telephony` columns, so the file
  is open and other apps can read it. **Save as text** writes the same as text to read, a
  heading per conversation and a line per message, pictures named but not held. **Restore**
  reads such a file (`ACTION_OPEN_DOCUMENT`) and puts back what the phone does not have,
  SMS in batches and each MMS with its parts and addresses in the conversation of its people;
  a message the phone has (same box, time and text, or the network's id of an MMS) is left
  out, so a file can be restored twice. Only the default SMS app writes messages, so restoring
  waits until kpui is the default. Both run off the UI thread a piece at a time, read and
  written as streams, with the count on the page. **Switch to another app** opens the system's
  default apps (`Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS`), from this page and from the
  "Make kpui your messages app" page once kpui is the default. `AndroidMessages` is the
  `MessageArchive` on Android, `SampleMessages` on the desktop and in the tests. Eleven
  cases in `MessagesBackupTest`, screenshots `messages-backup` and `messages-backup-dark`.
  Left: checking it on the S24 (a backup of the maintainer's messages, restored onto a phone
  that lost some, the file opened in SMS Backup & Restore) and the desktop's file dialogs
  (FEEDBACK.md, apps 116). S8's captured chats are in the backup since S8's first part.

### S8 · RCS chats through the notifications of the system's app

RCS has no public API on Android: no app but the system's (Google Messages, which is the
default on the S24, or Samsung Messages) can read, send or store RCS chats, and a client of our
own cannot sign in to Google's Jibe servers. What every app may do, with the user's consent, is
read other apps' notifications and answer through their reply action, as watches and cars do.
S8 builds a second way of running the app on that: Google Messages stays the default SMS app,
so RCS stays on, and kpui Messages shows the SMS and MMS from the provider (S1) together with
the RCS messages it saw in notifications.

- **Two modes.** "Default app" (S2, no RCS) and "Beside Google Messages" (S8). The page of S2
  says which mode the app is in and what each one costs. In the second mode the app does not
  write the provider (it may not) and sends SMS through `SmsManager` with `SEND_SMS`, which
  Android stores in the sent box itself for an app that is not the default. Marking as read
  goes through the system app's "Mark as read" action, as the provider's `read` belongs to it.
- **Access.** A `NotificationListenerService` (`ChatNotificationListener`), which the user
  turns on in the system's "Notification access" page
  (`Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS`), reached through U1 with a page
  before it that says what the app can see then. It reads every app's notifications by
  Android's design; the code ignores all but `com.google.android.apps.messaging` and
  `com.samsung.android.messaging`, and nothing it reads leaves the phone. Android 13 and later
  block this access as a "restricted setting" for APKs installed from a file; an install
  through `adb` or a store is not affected, and the page explains the unblock for the rest.
- **Reading.** Chat notifications are `MessagingStyle`: `Notification.EXTRA_MESSAGES` holds
  the latest messages of one conversation (text, time, sender as a `Person` with a name and
  often a `tel:` uri), `EXTRA_CONVERSATION_TITLE` and `isGroupConversation` the group, and the
  shortcut id names the conversation. Each update repeats the earlier messages, so the store
  keeps a message once by conversation, sender, time and text. The conversation is matched to
  the provider's thread by the sender's number (U3's normalisation); a group or a sender
  without a number becomes a conversation of its own, marked as a chat.
- **Storing.** A store of the app's own (`ChatCapture` in `messages/`, a file in the app's
  private storage through U2's way of writing), because the provider is the system app's. A
  conversation merges the provider's SMS and MMS with the captured chats by time; the bubble
  of a captured message has a small mark that it came from Google Messages. S7's export
  includes them, as no other copy of them can be read later.
- **Replying.** The notification's action with a `RemoteInput` takes the text
  (`RemoteInput.addResultsToIntent` and the action's `PendingIntent`); Google Messages then
  sends it as RCS, or as SMS when the other side has no RCS. A reply only exists while the
  conversation has a notification. When it has none, the composer sends SMS and says so.
- **Notifications.** The app posts its own K6 notification for a captured message and leaves
  the system app's alone in the first version. Hiding Google's (`snoozeNotification`) is a
  setting once the capture has proved itself, since a missed message is worse than two.
- **What it cannot do, written into the page:** chats from before the access was granted;
  messages that never notify (the chat open in Google Messages, a muted chat, messages read
  first on Messages for web or a watch); the user's own messages sent from Google Messages;
  pictures, unless the notification carries a `content:` uri that Android lets the listener
  read (to be checked); starting a new RCS chat; typing indicators and read receipts.
- **Tests:** the capture logic in common code against made-up notices (`ChatNotice`: a
  conversation key, a title, the messages, whether a reply is possible): the repeated
  messages of an update, a group, a sender without a number, matching to a thread, merging
  with SMS by time. The Android half only turns a `StatusBarNotification` into a `ChatNotice`
  and a reply into an intent.
- **On the phone (S24, Google Messages default):** before building, read the structure of a
  real RCS chat notification with `adb shell dumpsys notification --noredact` (the template,
  the `Person` uris, the actions and their `RemoteInput`s, the shortcut id), as none was open
  when this item was written. Then, with a second phone that has RCS on: receive a chat with
  kpui closed, reply from kpui and see it arrive as RCS, a group, a picture, a message read
  first in Google Messages, and a restart of the phone (the listener comes back without the
  app being opened).
- First part in, built without a phone at hand: everything above except hiding the system
  app's notifications. `ChatNotice` is what a notification says; `ChatCapture`
  (`messages/ChatCapture.kt`) keeps the chats in a file of the app's own that only grows
  (`chats.log` in the private storage on Android: a line per conversation, message, read mark
  and deletion), a message once by conversation, sender, time and text. `ChatMessages` wraps
  the phone's `MessageStore`: a chat joins the thread of its sender's number, or of the one
  contact with its title as name; a group or an unknown sender is a conversation of its own
  with an id below zero and a "Chat" label in the list. The system app notifies of SMS too:
  a captured message that an SMS of the thread repeats (same words and direction within
  three minutes) is dropped when it arrives, and the SMS it repeated is remembered, so that
  a chat with the same words stays. A bubble from a notification has "· Chat" beside its
  time, and its details say where it was seen. An answer goes through the notification's
  reply action while there is one ("Chat message" in the composer) and as SMS otherwise,
  which the composer says first; a group or a sender without a number can then not be
  answered, and the bar says why. Beside the system app kpui sends SMS with `SEND_SMS`
  (asked for at the first one) and no attachments. Opening a conversation presses the
  notification's "Mark as read"; a notification that the system app takes away itself marks
  the captured messages read. `ChatArrival` posts kpui's own notification for a captured
  message through `MessageNotifier`, whose reply goes back through the system app's.
  "Chat messages (RCS)" in the list's ⋮ menu opens a page (`MessagesScreen.Chats`) that
  says which of the two ways the app runs in, what kpui sees with the access, how to lift
  Android's restricted setting, and what the capture cannot do; `MessagesModel.mode` is
  `Reading`, `Default` or `Beside`. S7's backup carries the captured chats as `sms`
  elements with `kpui_chat` attributes, and a restore puts them back into the capture, not
  among the SMS. On Android, `ChatNotificationListener` reads `MessagingStyle`
  (`EXTRA_MESSAGES`, the `Person`'s `tel:` uri or the contact's first number, the shortcut
  id as the key; a plain notification of the category "message" as one message), looks only
  at `com.google.android.apps.messaging` and `com.samsung.android.messaging`, reads what is
  in the shade when it connects, and presses the actions through `RemoteInput`.
  Seventeen cases in `MessagesChatsTest`, screenshots `messages-chats`,
  `messages-chat-answer-dark`, `messages-chat-group` and `messages-chat-access`.
  Left, all on the S24 with Google Messages as the default and a second phone with RCS: the
  structure of a real chat notification against what the listener expects (`adb shell
  dumpsys notification --noredact`: where the number is, which action marks as read, what
  a picture looks like), a chat received with kpui closed, an answer that arrives as RCS, a
  group, a message read first in Google Messages, a restart of the phone; then the setting
  that hides the system app's notifications, and answering a group from kpui's own
  notification.

## Phone

### T1 · The dial pad and placing a call

- A dial pad (rows of `flex1()` cells until L1), tones while typing (`ToneGenerator`), haptics
  (K4), and as the number grows, matching contacts (T9 on the letters under the digits, and
  plain digit matching) from U3.
- Without the role, a call goes through `ACTION_CALL` (`CALL_PHONE`) or `ACTION_DIAL`; with it,
  through `TelecomManager.placeCall`. Emergency numbers are always placed, never filtered.
- Tests: T9 matching of made-up contacts, number formatting while typing.
- Done: `phone/Dial.kt` (`PhoneLine`, `DialModel`, `T9`, `dialSuggestions`), the keypad as
  the app's first tab, `AndroidLine` in the Android example. The number is formatted by the
  system's as-you-type formatter (`PhoneNumberFormattingTextWatcher`). Without `CALL_PHONE`
  and for emergency numbers the system's dialer opens with the number. The haptics use
  `Window.performHaptic(Haptic.KeyPress)` since K4 (2026-12-21). Checked on the S24: formatting in Austria (`0650 42`),
  holding `0` and the backspace, the suggestions, the permission dialog, and opening Samsung's
  dialer after a refusal. No real call was placed in that check; kpui has been the S24's phone app
  since, and real calls run through it ([APPS-CHECKPOINT.md](APPS-CHECKPOINT.md), "Phone").

Samsung's phone app on the S24 is the reference for what the tracks still lack. What T1 saw
there and leaves to later items:

- Suggestions are one compact row each: the name on the left and the number on the right,
  with the typed digits in the accent colour. A count ("12 matches") opens all of them.
- When nothing is typed, the bar at the bottom shows Keypad, Recents and Contacts as a
  floating pill (T2 adds Recents). While a number is typed, the top shows "add to contacts",
  "send message" and search.
- `1` shows the voicemail icon, and holding it calls the mailbox (T6). A video call button
  sits left of the call button. Kpui's app has no video calling.

### T2 · Call log and favourites

- `CallLog.Calls` (`READ_CALL_LOG`) as a V2 list grouped by day, with the contact, missed calls
  in red, and a tap that calls back. Favourites from the starred contacts.
- Needs no role, so T1 and T2 can be used while Samsung's phone app is the default.
- Done: `phone/Calls.kt` (`CallSource`, `CallsModel`, `groupCalls`, `Dates`) and the Recents
  tab, `AndroidCalls` and `AndroidDates` in the Android example. Built after Samsung's app:
  a header for each day, the calls as cards, calls in a row from one number, of one kind and
  on one day as one row with a count, missed and declined calls in red, and the favourites as
  tiles above the contacts. A tap opens a row and shows each call with its length and a
  button that calls back. The call itself is only placed by that button, never by the tap.
  Checked on the S24: the log groups exactly as Samsung's does.
- Added after that (not yet checked on a phone): a "Missed" switch beside a search field
  above the log. The switch leaves the calls that did not arrive (missed, declined, blocked);
  the search takes words of a name in any order or digits of a number, and `0650` finds a
  number saved as `+43 650 ...`. Calls that a filter leaves next to each other become one
  row. An open row has a Message button beside Call and Contact, and a favourite's name
  takes two lines. `CallsTest`; screenshots `phone-recents-missed` and
  `phone-recents-search-dark`.
- Left for later, as Samsung has them: deleting calls (it needs `WRITE_CALL_LOG`, and cannot
  be undone), and a search that also finds callers by the contact's other fields.

### T3 · Becoming the default phone app: the call screen

What Android requires before `ROLE_DIALER` is granted:

- An activity for `Intent.ACTION_DIAL`, both without data and with the `tel` scheme.
- An `InCallService` with the permission `BIND_INCALL_SERVICE`, the meta-data
  `TelecomManager.METADATA_IN_CALL_SERVICE_UI` set to true, and the intent filter
  `android.telecom.InCallService`. Telecom binds it for every call and hands it `Call` objects
  with their state, details and callbacks.

A `ConnectionService` is not needed for calls over the SIM: Telecom's own telephony connection
service carries those. It is needed only for calls the app makes itself over the network (a
self-managed `ConnectionService` for VoIP, such as the messenger's calls one day), which this
roadmap does not plan.

Then:

- The call screen: the contact or number, the state (dialling, ringing, connected with a timer,
  on hold, ended), mute, speaker, keypad, add a call, hold, and hang up. It is a kpui activity
  started by the `InCallService`; the call's state is an entity the service writes and the view
  reads.
- An ongoing call has a notification with `Notification.CallStyle` (K6) and runs the service as
  a foreground service of type `phoneCall`, so the call stays controllable when the app is in
  the background.
- When the app is the default and its service fails, Telecom falls back to the phone's
  preloaded dialer; the roadmap checks this on the S24 before relying on it.
- On the phone, with a second phone: an outgoing call, an incoming one with the app in front,
  mute, speaker, hang up from either side; then a crash of the call screen (a debug action) and
  what the S24 shows.

- Built, and the phone app is the default on the maintainer's S24
  ([APPS-CHECKPOINT.md](APPS-CHECKPOINT.md)); the checks above are still to be ticked off one by
  one: `phone/Call.kt` (`CallModel`, `CallControl`,
  `CallPhase`) and `CallView` in common code with five cases in `CallTest` and two screenshots;
  on Android `KpuiInCallService`, `CallActivity` (over the lock screen, dark at the ear),
  `CallNotifier` (`CallStyle` with a full-screen intent for ringing calls, so T4's lock screen
  part is in) and the `CallKeeper` foreground service of type `phoneCall`. `PhoneActivity`
  takes `ACTION_DIAL` and `tel:` links. The notifications went through K6 once it landed (`CallNotifier`);
  a phone with two SIMs and no default calls with the first one until T6. Samsung's InCallUI
  stays enabled as Telecom's fallback.

### T4 · Incoming calls on a locked phone

- A full-screen intent (`USE_FULL_SCREEN_INTENT`, which Android 14+ grants to calling apps)
  opens the incoming call screen over the lock screen (K13), with answer and decline, and
  decline with a quick message (S2's respond-via-message service). With the screen on and
  unlocked, a heads-up notification instead.
- Ringtone and vibration follow the system's settings and the contact's own ringtone.
- The proximity sensor turns the screen off at the ear and on again (K13).
- On the phone: a call while locked, in the pocket, with the screen off, with another app in
  front.

### T5 · During a call: audio routes, keypad, hold, conference

- Audio routes: earpiece, speaker, wired, Bluetooth, through `InCallService.getCurrentCallEndpoint`
  and `requestCallEndpointChange` (Android 14+; `setAudioRoute` before).
- The keypad sends DTMF (`Call.playDtmfTone`, `stopDtmfTone`) for menus of hotlines.
- A second call: hold and swap, merge into a conference where the network allows it
  (`Call.conference`, `Call.Details.CAPABILITY_MERGE_CONFERENCE`).

- Built ([#200](https://github.com/EST2374/kpui/issues/200)), in common code `phone/Call.kt`
  and `CallView`, on Android `CallAudio.kt` and `CallService.kt`:
  - **Where the call is heard.** `CallModel.showAudio` takes the places as `AudioRoute`s. With
    the phone's own two (or a cable's headphones and the loudspeaker) the speaker button
    switches between them as before; with a Bluetooth device it carries that device's name and
    opens a sheet, "Hear the call on", with every place and a tick at the one in use. Android 14
    and later tell them as `CallEndpoint`s (`requestCallEndpointChange`); before that they are
    read from the `CallAudioState` (`setAudioRoute`, `requestBluetoothAudio`), where a Bluetooth
    device has its name only if the app may see nearby devices and is "Bluetooth" otherwise.
    A place the phone refuses is put right by its next report. The screen goes dark at the ear
    only while the call is on the earpiece, no longer with headphones.
  - **A second call.** The screen shows one call and lists the phone's other one in a row under
    the name (`CallModel.others`, `CallParty`): a ringing second call says "Answering puts Anna
    on hold" when the phone can hold the first; then "Hold" is "Swap", the held call's row takes
    it up as well, and its red button ends that call alone. A call being placed is shown before
    the one it put on hold, which `PhoneCalls.shown` got wrong while there was only one row of
    buttons. "Add call" opens the phone app while the phone takes one more call
    (`InCallService.canAddCall`); the phone app then has "Back to the call with …" above every
    page (`PhoneView`'s `call`).
  - **A conference.** "Merge" stands where "Add call" was while the two calls can be joined
    (`getConferenceableCalls`, else `CAPABILITY_MERGE_CONFERENCE`). The joined call is one call,
    "Conference call", with a row per person and a red button where the network lets one go
    alone (`CAPABILITY_DISCONNECT_FROM_CONFERENCE`); the calls inside it (`Call.getParent`) are
    not shown beside it.
  - **Tones.** A key's tone lasts 180 ms or until the next key; before, it stopped in the moment
    it started, too short for many a hotline's menu.
  - The buttons are two rows now (mute, keypad, speaker; add call or merge, hold or swap), and
    the page takes narrower edges and a smaller picture where its height would not hold them.
    Nine cases more in `CallTest`, screenshots `phone-call-two`, `phone-call-two-sideways`,
    `phone-call-routes`, `phone-call-second-ringing`, `phone-call-conference`.
  - Left: on the S24 with a second phone and Bluetooth headphones (the list, a call taken from
    the headphones to the phone and back, a second call answered, swapped, merged, a hotline's
    menu); talking alone with one of a conference (`splitFromConference`); a third call.

### T6 · Voicemail, blocking and two SIMs

- The phone account to call with (`TelecomManager.getCallCapablePhoneAccounts`), chosen per
  call or per contact. Voicemail by calling the network's number
  (`TelephonyManager.getVoiceMailNumber`); visual voicemail is not planned.
- Blocking shares S6's `BlockedNumberContract`; a `CallScreeningService` can reject calls from
  unknown numbers if the user wants it.
- Built (2026-12-28), not yet tried on a phone:
  - **The mailbox.** The `1` of the dial pad carries its sign, and holding it as the first key
    calls it (`DialModel.callVoicemail`; on Android a call to `voicemail:`, so the app need
    not know the number, with the SIM's account). A SIM without a mailbox number says so.
  - **Two SIMs.** With two or more accounts to call with (`PhoneLine.sims`; on Android
    `TelecomManager.getCallCapablePhoneAccounts`, by subscription id) the pad shows the SIM
    the call goes with beside the call button, and a tap takes the next. A number called after
    such a choice keeps its SIM (`DialModel.simFor`, in the app's settings, the number in any
    of its forms): the calls from the log and from a contact's page go with it too. Else the
    phone's default calls, else the first. Per contact means per number here: a contact's
    private and work number can keep different SIMs.
  - **Blocking.** An open row of the calls has **Block** (asked first) and **Unblock**; the
    crossed circle over the calls opens "Blocked numbers": the phone's own list
    (`BlockedNumbers`, shared with the messages), a field to block a number nobody called
    from, and each number with its contact's name and **Unblock**. Only the default phone app
    may change the list; any other is told so.
  - **Turned away without ringing.** Two switches on that page, both off: callers who hide
    their number, and numbers that are no contact's (`CallScreening`). On Android
    `CallScreener`, a `CallScreeningService` that Telecom asks while kpui is the default phone
    app; a call turned away stays in the list of calls, and without the contacts nobody counts
    as a stranger.
  - Eight cases in `PhoneLinesTest`, pictures `build/phone/dial-two-sims.png` and
    `blocked-numbers.png`.
  - Left: all of it on a phone (a real second SIM, the operator's mailbox, a hidden caller),
    a SIM chosen for a contact on its page, and the SIM a call came in on in the list of calls.

### T7 · Contacts as an app

- Lists, search, a contact's page with numbers, messages (S) and calls (T), and editing through
  `ContactsContract` (`WRITE_CONTACTS`), or through the system's editor at first.
- First part in: a tap on a contact opens its page (photo, name, Call and Message, each number
  with its own buttons, the calls with it), a "+" adds a contact and the pencil edits one in
  the system's editor (`ACTION_INSERT`, `ACTION_EDIT`, no `WRITE_CONTACTS`), and an open row of
  the recent calls leads to the caller's page or saves the number. Calls match a contact
  without knowing the phone's country (`PhoneNumbers.sameAnywhere`: `0650 …` is `+43 650 …`).
  Message opens the default SMS app until S3. Checked on the S24 (release build): the page,
  the system's back, a call log row in `0664 …` leading to its contact saved as `+43 664 …`
  with all its calls, and the pencil opening Samsung's editor and coming back. Left: kpui's
  own editor, and the messages with the contact on the page.
- Second part in (2026-12-20): kpui's own editor, over every page of the phone app. It
  creates, edits and deletes a contact: the name, the favourite, numbers and e-mail addresses
  with their labels (chips), rows that another app's account keeps shown but not changed, and
  a link on to the system's editor for the photo, an address and the rest. It asks for
  `WRITE_CONTACTS` only when the user saves or deletes, says why when it is refused (with the
  settings for a refusal for good), asks before it leaves with changes, and deleting asks
  first as every app does since #338. On Android it reads and writes `ContactsContract`'s data
  rows in one batch, new contacts go to the account the system's settings name, and deleting
  takes every raw contact that may be written. Tests in `ContactsTest`; pictures
  `phone-contact-edit`, `phone-contact-new-dark` and `phone-contact-delete`. Left: a check on
  the S24, and the messages with the contact on the page (S3 can write them now).
- **The same contacts on the phone and the computer** (`ContactsSync`, issue #505), with the
  account and in the way of W12's calendar: the collections `address_books` and `contacts` of
  kpui-backend and a folder of vCards (`StoredContacts`, one folder an address book, the layout
  khard and vdirsyncer use). The desktop has its first contacts that way (`--app=contacts`,
  "kpui Contacts" in the application menu): the phone app's contacts page without calls, where a
  person may have an e-mail address only. A card keeps what another program wrote into it, and
  two devices that each add a number keep both (`VCard`).
  - On a phone contacts are everybody's, so the server's go into Android's own store, where calls,
    messages and every contacts app find them: "On this phone" on the account screen makes an
    account for them (`AndroidPhoneBook`, `ContactsAccountService`), once the user says so and
    allows it. `PhoneBridge` compares the two sides: what any app changed there goes into the vCard
    part by part and up, what came down is written there. Android calls `ContactsSyncService`
    after a change and once in an hour while the app is closed.
  - New contacts go to the server from then on. "Copy to the server" takes the phone's others
    along; the originals stay in their account, Android shows both as one, and the phone app
    changes both (what it adds goes to the server's).
  - Left out: groups, several address books on the phone (they show as one), and ringtones.
  - The phone app and the launcher's search show contacts without a number too, for example one
    that came from the computer with an e-mail address only; its page has the address to copy
    and no call button. The app's own editor saves such a contact.
  - Android 17 changed two things for it. An app reaches a server in the user's own network only
    with the permission "Nearby devices" (`ACCESS_LOCAL_NETWORK`; without it a call ends in a
    timeout): the account screen of all apps asks for it when the server is there, and says so
    when it is missing (`HomeNetwork`). And `ContactsContract.Data` no longer tells the account of
    a row, which "Copy to the server" asked it for; it is read from `RawContacts` now.
  - The editor has the birthday too, typed as day, month and year or without the year
    (`Birthdays`), and the contact's page shows it. It is the vCard's `BDAY` and Android's
    birthday event, so the calendar and other programs find it.
  - Other programs (DAVx⁵, Thunderbird, a phone without kpui) reach the same contacts and
    calendars over CardDAV and CalDAV. The account screen of every app that syncs makes the
    password each of them needs, shows it once with the server and the name to copy, and lists
    and deletes them (`AppPasswordsView`, the server's API tokens).
  - [ ] On the S24, whose store is Samsung's own. Tried on 2026-12-24 over USB: a new contact, a
    change and a deletion reached the server in two to three seconds, one of the server's the
    phone, and three minutes with the screen off cost 130 ms of processor time. Left: with the
    process gone, the hourly sync, and a birthday that Samsung's own app wrote.

## More apps

Added on 2026-12-10 at the maintainer's wish: the rest of what a phone uses every day, after
the phone app. Each is an activity in the same APK with its model and views in
`examples/apps/<app>/`, a platform interface filled with made-up data on the desktop and in the
tests, and U4's navigation. They are the apps that ROADMAP.md's X2 lists, built here first.
Items marked "maybe" are wanted but are the first to drop if they cost more than they teach.

### W1 · Clock: alarms, timer, stopwatch, world clock

- Alarms with repeat days, a label and a sound, set with `AlarmManager.setAlarmClock` so they
  ring in Doze and show in the status bar (`SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM`), and
  set again after a reboot (`BOOT_COMPLETED`). The ringing screen is a window over the lock
  screen (K13) with a full-screen notification (K6); snooze and dismiss.
- Timer and stopwatch keep running when the app is gone (a foreground service with a
  notification); world clock with cities from the time zone database.
- Answers `AlarmClock.ACTION_SET_ALARM`, `ACTION_SHOW_ALARMS` and `ACTION_SET_TIMER`, so the
  launcher's tap on the time and other apps reach it.
- Tests on a virtual clock: an alarm on weekdays rings Monday, not Saturday; daylight saving
  time does not move it.
- **Done.** `clock/` in `examples/apps`: `Alarm` (repeat days, label, sound, vibration, a
  snooze) finds its next time with the zone's calendar, so a day of 23 or 25 hours keeps 7:00
  at 7:00 and a time that the change to summer time skips rings at the jump; `ClockModel`
  holds the alarms, the timer, the stopwatch with laps and the world clock's cities, rings,
  snoozes, dismisses and counts an unanswered alarm as missed, and talks to the platform
  through `ClockPlatform` (two wakes, ring, silence, the sound's name and picker).
  `ClockView` has the four pages with a tab bar, an editor with a dial of 24 hours, a
  keypad for the timer and the ringing screen. On Android `ClockActivity` answers
  `ACTION_SET_ALARM` (with `EXTRA_SKIP_UI`), `ACTION_SET_TIMER`, `ACTION_SHOW_ALARMS` and
  `ACTION_SHOW_TIMERS`; the next alarm is an `AlarmManager.setAlarmClock`, the timer an
  exact alarm, both set again after a reboot, an update and a change of time or zone
  (`ClockReceiver`); `ClockRinger`, a foreground service, plays the sound on the alarm
  stream and vibrates, and `RingingActivity` shows over the lock screen from a full-screen
  notification. Unlike the plan, timer and stopwatch need no service while they run: both
  are moments kept in the settings, and their notifications count themselves with the new
  `NotificationStyle.Chronometer` (K6); only ringing has a service. Sixteen cases in
  `ClockModelTest` and `ClockViewTest`, eight screenshots. Checked on the S24 with the phone
  locked: an alarm turned the screen on over the lock screen and rang at its minute, snooze
  rang again ten minutes later, dismiss turned a one-time alarm off, and a 20-second timer
  from `ACTION_SET_TIMER` rang after 20 seconds. The last one first rang after 5: the
  model's clock had not ticked since the screen went off, so everything that writes a time
  now takes it first.
- **Every alarm that is due rings** (2026-12-31). Of two at the same minute, the clock's own or
  the calendar's, the first rings and the other is snoozed for ten minutes with its
  notification; an alarm takes over from a timer that rings. After a start of the phone an alarm
  of the last five minutes rings at once, and an older one is a "Missed alarm", which turns one
  for once off instead of leaving it for the next day. Tests in `ClockModelTest`, the start's
  broadcast in `ClockAlarmsTest`; not checked on a phone. Still open: before the first unlock
  after a restart the clock does not run at all (direct boot).

### W2 · Calculator

- Basic arithmetic with brackets and percent, a history, and a scientific layout in landscape.
  It shares the expression parser with the launcher's search (H10's `Calculator`), which moves
  to shared code. Decimal numbers are exact (no `0.1 + 0.2 = 0.30000000000000004`).
- Answers `Intent.CATEGORY_APP_CALCULATOR`.
- **Done.** `calculator/` in `examples/apps`: `Arithmetic` on `BigDecimal` (exact decimals,
  precedence, brackets closed at the end, `%` of what comes before after `+` and `−`, `^`, `!`,
  `π`, `e`, `sin cos tan ln log √` in radians or degrees, a value before a bracket multiplies),
  which the launcher's search now uses too; `CalculatorModel` keeps the expression well formed
  key by key, previews its value, and keeps a history of the last hundred calculations (kept
  across starts since U2, with the choice of degrees); `CalculatorView` with the four columns upright and three more of
  scientific keys on its side, the history in place of the keys, numbers written as the
  phone's language writes them (a decimal comma in Austria), a caret placed by tapping into
  the expression (keys insert and delete there), and digits from a keyboard.
  `CalculatorActivity` answers `CATEGORY_APP_CALCULATOR`; `runCalculator` on the desktop.
  Thirteen cases in `CalculatorTest`, three screenshots. Checked on the S24 beside Samsung's
  calculator, which shows its scientific keys only through a button, also on its side.
  Later, on its side, the scientific grid grew to four columns: the hyperbolic functions,
  `∛` (exact for exact cubes, like `√`) and `|x|`, and `10ˣ` and `eˣ` beside `π` and the
  choice of degrees, which `Arithmetic` reads too. A unit converter opens from the tools in
  place of the expression: eight categories (length, mass, temperature, area, volume, speed,
  time, data) as chips, the value typed with the same digit keys, the two units on pills with
  a menu each, and a swap that keeps the pair of numbers on the screen; temperatures go
  through their offsets, so −5 °C are 23 °F. Nineteen cases in `CalculatorTest`, four
  screenshots. Not yet checked on a phone.
- More scientific keys (the maintainer's idea): a button among the tools shows them upright
  too (kept), as Samsung's calculator does, but one group at a time so that the screen stays
  calm (the maintainer found all of them at once too crowded): chips for *Trig* (degrees,
  "2nd", "hyp", sin, cos, tan), *Powers*, *Log* and *More*, and one row of the chosen group's
  keys above the digits. On its side the whole grid shows, six to a row. "2nd" turns the angle
  keys into their inverses (`sin⁻¹` …, in the chosen unit) and `x²` into `x³`, "hyp" makes
  them hyperbolic, both the inverse hyperbolic; new are `log₂`, `nCr` and `nPr` (exact, whole
  numbers up to 10000), `mod` (the remainder, with the sign of what is divided, binding as
  `×`) and "Rand".
- A programmer's mode (`ProgrammerModel`), from its own button among the tools, in the
  expression's place as the converter is: whole numbers of 64 bits typed in hexadecimal,
  decimal, octal or binary (a tap on a base's row), shown in all four at once, with
  `+ − × ÷ mod`, `<< >>`, `AND OR XOR` (C's binding) and NOT on the number typed last; digits
  beyond the base are dimmed. Three cases in `CalculatorTest`, three screenshots.

### W3 · Notes

- A list of notes, search, and a note as multi-line text (I1) with lists and checkboxes; pinned
  notes and a trash. Stored as plain files (Markdown) in the app's storage, exportable as such,
  so nothing is locked in.
- Shares text to and from other apps (`ACTION_SEND`, K5).
- First part in: `notes/` in `examples/apps`. Each note is a Markdown file (`# Title`, then the
  text; checklist items as `- [ ]` and `- [x]`) in the app's storage (`files/notes`, the trash
  in `.trash`), written a moment after the typing stops, when the note is closed and when the
  app goes to the background; reading a note and writing it back changes nothing, and `.txt`
  files put there by hand are notes too. The list has a search, the pinned notes on top
  (kept with U2's `SettingsStore`), cards with the first lines and ticked items, and two
  columns on a wide window. The editor has the title, the text and each checklist item in a
  field of its own: Enter in an item starts the next, Enter in an empty one ends the list,
  "Checklist" adds an item where the focus is, ticks keep the keyboard up, and the menu unticks
  or removes ticked items. Moving to the trash can be undone for five seconds; the trash
  restores, deletes and empties (with a question) and forgets notes after thirty days. A note
  is shared as text, and text shared from another app (`ACTION_SEND`, `text/plain`) becomes a
  note; `NotesActivity` is the only one of its task, so a share lands in the same list.
  `runNotes` on the desktop (`--folder=` for real files); eleven cases in `NotesTest`, three
  screenshots. Checked on the S24 (release build): writing with Samsung's keyboard, a
  checklist by Enter, ticking with the keyboard up, a share from outside, the trash with undo
  and emptying. Samsung Notes was not opened for comparison, since it shows the owner's own
  notes. Left: export to a folder the user picks (the Storage Access Framework), a list that
  continues on Enter inside a text, which needs the caret (FEEDBACK.md, apps 51), and sorting
  by title.
- Second part in (the maintainer's ideas of 2026-12-15): a **reading view** that shows a note's
  Markdown formatted (`notes/markdown/`): headings, paragraphs with their line
  breaks kept, nested bulleted and numbered lists, checklist items ticked by a tap, quotes,
  fenced code, rules, GitHub tables (sideways scrolling, aligned columns), pictures
  (`![...](path)` beside the notes, or a `content://` address) and inline bold, italic, code,
  strikethrough and links (opened with `ACTION_VIEW`). The book and pencil buttons switch, and
  the app remembers the choice. "Insert" in the editor's bar adds a heading, lists, a table,
  code, a quote, a link or a rule after the text that has the focus. A **presentation mode**
  (`Presentation.kt`) shows the note as slides: the title has the first, every heading of the
  first two levels and every `---` starts the next, a chapter's heading stays with its first
  section; always dark, larger type, tap or swipe to turn, arrows, space and page keys on a
  keyboard, Escape or back to end; on Android the bars hide and the screen stays on. The
  cards show text without its marks. Six cases more in `NotesTest`, four screenshots. Checked
  on the S24 (release build) with a real study note: formatting, tables, the slides, swipe and
  back. Left: inline marks are drawn word by word (FEEDBACK.md, apps 84); inserting at the
  caret (apps 51). Done since (2026-12-21): the title field showed the end of a long title
  instead of its start; it now breaks into lines as the text does, and Enter in it goes on to
  the text below (`NotesTitleTest`, screenshot `notes-long-title`, FEEDBACK.md, apps 165).
- Third part in (the maintainer's ideas of 2026-12-15, Notion's blocks as the model): the
  editor's **tables are grids**. `NoteText.blocks` cuts a table into a block of its own, so a
  table from the file shows as a grid of small fields (the header row over the rows, each cell
  a field with its own id), writing into a cell rewrites the pipes around it, and keys under
  the grid add and remove a row or a column, while one column stays. "Insert" splices a table
  snippet in as the note's next open would read it, so the grid is there at once, and a block
  that is one unit (a checklist item, a table) takes any snippet as a block after it instead
  of having its text broken; a table broken by hand goes back to a field of text, as it is
  written. **Callouts** (`> [!NOTE]` and its cousins, GitHub's alerts, with an optional title
  after the marker) show as cards in the kind's colour with an icon, in the reading view and
  the presentation, their content read as Markdown of its own (a checklist inside one shows,
  but a tap does not tick it yet, as in a quote); "Insert" adds one, and a card in the list shows a callout by its text,
  not its marker. Three cases more in `NotesTest`, one screenshot more.
- Fourth part in (Notion's blocks as the model): **toggle lists** — in the reading view and the
  presentation, a bulleted or numbered item with deeper items under it has a chevron before its
  marker, and a tap folds those items away or shows them again, however deep they nest. The
  state is kept while the note is on the screen and not written into the file, for which no
  Markdown for toggles exists that other readers agree on; in the file the list stays nested as
  it was written. "Insert" adds the pattern as a snippet. **`==highlight==`** shows as a wash
  behind the words in the reading view, the presentation and the list's cards (whose preview
  drops the marks as it drops the others), kept in the file as it is written; `a == b` and an
  escaped `\=` stay text. A case more in `NotesTest`, its inline and reading cases grown, one
  screenshot more. Left: Notion's columns and databases.
- **Colours.** A note can be tinted: six colours and none, chosen from the editor's menu, kept
  in the settings like the pins (never in the Markdown file), kept in the trash and gone when
  the note is deleted for good or expires there; the card in the list and the open page, to
  read and to write, take the colour in the light and the dark theme. Two cases in
  `NotesTest`, two screenshots. Not yet checked on a phone.
- **Lists go on with Enter.** In a run of text, Enter on a list entry starts the next one: a
  bullet repeats, a number counts on, a tick starts unticked, the indent stays; Enter on an
  entry that holds nothing yet leaves the list by taking its marker away, and Enter at a
  line's start, or inside the marker, breaks the line plainly. The text area hands Enter to
  the app for it (`TextInput.onEnter`, apps 51). Three cases in `NotesTest`, six in
  `TextAreaTest`. Not yet checked with a soft keyboard on a phone.
- **An insert button with two menus instead of "Insert"** (the maintainer's ideas): a round
  button over the page's bottom right, where the thumb is, unfolds into *Markdown* (headings,
  lists, a quote, code, a link, a divider: text as Markdown writes it) and *Components* (a
  checklist item, a table, a toggle list, note, tip and warning callouts: blocks the note
  draws), each opening its menu; the bar keeps "Checklist" and the time of the last edit. A
  case in `NotesTest`, two screenshots.
- **Export.** The list's ⋮ menu writes every note into a folder the user picks, as its own
  file under its own name — the Storage Access Framework's document tree on Android, a Swing
  chooser on the desktop; the trash is not part of it. Exporting again writes over the files
  an earlier export left, in place: the folder's documents are listed once (its children, not
  the folder itself) and nothing is ever deleted (`DocumentTreeFolder`). The folder's grant is
  taken to last, only the last folder's is kept, and the next picker opens there
  (`ExportFolderMemory`). The files are written off the UI thread; a failing picker or write
  ends the export with a message saying how far it got, and a second tap while one runs does
  nothing. Six cases in `NotesTest`, a screenshot of the menu. Not yet checked on a phone.
  Then: a note's own ⋮ menu exports that note alone, to write and to read, with the message
  over the note. The files are named after the notes (`ExportNames`), not after the app's
  file names (`1765022400000.md`): the title, else the first line, as a `.md` file (a `.txt`
  note too), without the characters a file system or provider refuses, Windows' device names
  or a trailing dot, cut to 120 bytes at a word, and unique without regard to case
  (`Soup (2).md`), in the order the notes were made, so that a note keeps its name from one
  export to the next and a single note's file is the one the full export writes. A
  document tree finds an earlier file without regard to case, as the phone's storage does.
  Two cases more in `NotesTest`, two pictures in `examples/apps/build/notes/`. Left: a
  renamed note leaves its old file in the folder, since the export deletes nothing.

### W4 · Files

- Browse the phone's storage (folders, sort, search), open a file with the app that handles it
  (`ACTION_VIEW` with a `content://` URI), copy, move, rename, delete to a trash, and share.
- Access: the Storage Access Framework for single trees first; full access
  (`MANAGE_EXTERNAL_STORAGE`) only if the user turns it on, explained by U1.
- Recent files, downloads, and categories (pictures, videos, documents, APKs) from `MediaStore`.
- First part in: `files/` in `examples/apps`, `FilesActivity` in `examples/android`. With access
  to all files (Android 11's settings page, asked from a page that says why; the old storage
  permissions before), the app reads the shared storage as files (`DiskFiles`). The start has
  recent files, categories (images, videos, audio, documents, APK files, archives; counted
  from a walk through the storage, hidden folders and `Android/` left out), the downloads
  and the storage with its room. Folders have a path bar whose parts jump up, a search
  within the folder, sorting by name, date, size or type (kept), and hidden files on request.
  A long press starts a selection: share, copy, move (into the folder opened next, with a
  paste bar), rename, delete. Deleted files go to a trash (`.kpui-trash` at the root, with
  where they came from) with an undo, restore and emptying, and are gone after thirty days.
  Files open and are shared through `FilesProvider` (`content://`, read-only, granted per
  file). `runFiles` on the desktop (`--folder=`); seven cases in `FilesTest` on real files
  in a temporary folder, four screenshots. Checked on the S24 (release build) with its own
  test folder: the access page and Android's settings, the categories of the real storage,
  a long press, delete, restore, opening a text file in another app. Samsung's My Files was
  not opened, since it shows the owner's files. Left: categories from `MediaStore` instead
  of a walk, SD cards and USB drives, and the Storage Access Framework for single folders.
  **Zip files** (2026-12-19): "Compress" in the selection's ⋮ menu packs the selected files
  and folders of one folder into a zip beside them (named after the one item, or after the
  folder), "Extract" on a zip unpacks it into a new folder of its name beside it, both off the
  UI thread with `java.util.zip`. An entry whose name climbs out of that folder ("zip slip")
  refuses the whole zip, a file that is no zip says so, and either leaves nothing half
  written behind. Other archives (RAR, 7z, tar) still open in another app. A case in
  `FilesTest`, on real files.
  **Details and a grid** (2026-12-19): "Details" in the selection's ⋮ menu (one item) shows
  the name, the kind with its type ("Document (PDF)"), the size to the byte, where it is and
  when it changed; a folder counts its files and their size all the way down
  (`FileSource.measure`, off the UI thread, stopped when the details close). "Show as grid"
  in the ⋮ menu turns every list into rows of three pictures with the name under each, kept
  between runs; taps, long presses and the selection work as on the rows, and the list still
  lays out only the rows on the screen. Two cases in `FilesTest`, screenshots `files-grid`
  and `files-details-dark`. Not yet checked on a phone.
  An own order over the folders (a library by origin and kind, collections, an inbox for new
  files, a clutter finder), since apps store their files wherever they like: a concept in
  [FILES-CONCEPT.md](FILES-CONCEPT.md), not started.
- Previews (from the maintainer's ideas, as in Samsung's My Files): pictures and videos show
  themselves in their rows (a video with a play mark) and as wide cards among the recent
  files. `DiskFiles` takes the host's decoder (`pictures`): on Android the system's thumbnails
  (`ThumbnailUtils`, Android 10 and later; the picture decoded small before), on the desktop
  `FileImage`. The kind's icon stays under a preview until it has loaded.
  **In the browser** (2026-12-25): the page of the example apps (`/try/?app=files`) opens a
  folder of the user's own beside the made-up storage. Chromium's browsers let a page change
  what is in it (the File System API), so everything works there as on a phone, the trash and
  zip files too; Firefox and Safari hand over the files to be looked at, and the app offers
  nothing that would change them (`FileSource.readOnly`). A browser tells neither the room on
  the disk nor when a folder was changed, and a copy has the time it was made. A file opens in
  a tab, web pages and SVGs as their text, since the tab belongs to the site. The right mouse
  button picks a file, as a long press does. `FolderSourceTest` on the browser's own storage,
  in Chrome and Firefox.

### W5 · Weather

- Current weather, hours and days for the current place and saved places, from an open source
  without an account (Open-Meteo, or the national weather services it draws on; the PR names
  the source). Place by coarse location (`ACCESS_COARSE_LOCATION`) or by search.
- A launcher widget (H8) replaces Samsung's, whose editor fails to save (LAUNCHER-ROADMAP.md).
- Data is cached, so the app opens at once offline and says how old the data is.
- First part in: `weather/` in `examples/apps`, `WeatherActivity` in `examples/android`.
  The source is [Open-Meteo](https://open-meteo.com) (forecasts of the national weather
  services, no account or key, CC BY 4.0, credited under the forecast); places are found by
  name through its geocoding. The phone's place comes from Android's `LocationManager` with
  the coarse location, asked for only when "Use my location" is tapped, and is named by
  `Geocoder`, so no Google services are needed. A place shows the weather now, the high and
  low and how it feels, 24 hours, ten days with a bar on the span of all ten, and humidity,
  wind, precipitation, UV and the sun's times; a swipe over the temperature goes to the next
  place. Every forecast is kept as Open-Meteo sent it, so the app opens at once offline, says
  how old the forecast is, and fetches it again after half an hour. `runWeather` on the
  desktop (`--sample` for made-up weather), six cases in `WeatherTest`, four screenshots.
  **Units** (2026-12-19): under the places, the temperature in °C or °F, the wind in km/h,
  m/s, mph or knots, rain and snow in mm or inches, kept in the settings and used by the
  widgets too (`WeatherUnits`); the forecasts stay kept in metric, so a change shows at once,
  also offline. A case in `WeatherTest`, screenshots `weather-fahrenheit` and `weather-units`.
  **Rain soon** (2026-12-22): while rain or snow falls in the next two hours, a card under the
  hours says when it starts or stops ("Rain stops around 14:45, more from 15:15") over a bar for
  each quarter of an hour; a dry forecast has no card. Open-Meteo's quarters come from the
  models that have them in Central Europe and North America and are drawn between the hours
  elsewhere, so a quarter is as fine as it gets, and nothing is asked for more often than
  before (`Forecast.rainSoon`, `rainLine`). Two cases in `WeatherTest`, screenshot
  `weather-rain`. Left: one look at the real service's quarters.
  **Rain radar** (2026-12-25): for places in and around Austria a row under the hours opens a
  map of where it rains in the next three hours, a quarter of an hour at a time, with a slider,
  a button that lets them run once, and what it means for the place ("Rain here from 14:00").
  The rain is [GeoSphere Austria](https://data.hub.geosphere.at/dataset/nowcast-v1-15min-1km)'s
  nowcast, cells of a kilometre, no account or key, CC BY 4.0 (`GeoSphereRadar`); RainViewer,
  which covers the world, has given no forecast since 2026 and is for personal and educational
  use. GeoSphere's points lie askew on the map, so `RadarMap` brings them onto a grid of its own
  and draws outlines of six strengths (marching squares), which stay sharp at every zoom. The
  map is the maps app's (`VectorTiles`, the same tiles on the disk). The radar is fetched when
  the page opens and again after ten minutes, not with the forecasts, and asks for a box
  rounded to a twentieth of a degree, not for where the phone is. `RadarTest`, screenshots `weather-radar` and
  `weather-radar-dark`. Real answers for five towns (2026-12-26, each in under two seconds, and
  the service lets a web page ask) are read and drawn as the made-up ones are; drizzle looked
  like a lake on the light map, so the rain has a thin edge.
  **Austria's radar, small and patient** (2026-12-27): on a phone with mobile data Graz's radar
  took 19 seconds and Vienna's did not come in 30. The answer was GeoJSON, two and a half
  megabytes that the service does not pack; it is asked for a NetCDF file now, the same numbers
  in some 80 kilobytes. Such a file is an HDF5 file, of which `NetCdf` reads what the NetCDF
  library of today writes (object headers of version 2, links and attributes in fractal heaps,
  chunks packed with deflate and shuffled), in Kotlin, so in the browser too, where Java's
  `Inflater` has a stand-in; a file it cannot read makes the app fetch the GeoJSON instead.
  The long waits were the service's own: of 72 requests from a data centre on 2026-12-27 every
  second one hung for seven to twelve seconds, and two of three of those were dropped then,
  while a request sent in the meantime was answered in a second. So a request without an
  answer after two seconds gets company, up to five of them, and the first answer counts
  (`RadarService.firstAnswer`). Twelve Austrian towns, each asked twice both ways: the one
  request for GeoJSON took 3.5 seconds in the middle and 21.6 at worst, ten of 24 more than
  five; the new way 0.5 seconds in the middle and 9.1 at worst, two of 24 more than five.
  `RadarTest` reads the same rain from both formats, as the service sent them. Left: a look
  on the phone.
  **Germany's radar** (2026-12-26): for places in Germany and a strip around it the rain is the
  Deutscher Wetterdienst's radar composite "RV", two hours ahead in steps of five minutes
  (`DwdRadar`), through [Bright Sky](https://brightsky.dev), which serves the DWD's open data
  as JSON without an account and for every use; the DWD's own files hold all of Germany packed
  with bzip2, far too much for a look at one town. An answer for 60 km around a place is 0.7
  megabytes of numbers, some ten kilobytes as it comes packed, in a fifth of a second. Its
  cells lie in the DWD's projection (polar stereographic), from which each is brought onto the
  map; a cell with rain and none around it is left out, as radars see wind turbines too. Both
  services reach past their borders, so a place is asked of the one whose country it is in
  (`RadarService.of`, by a rough outline of Austria): Munich of the DWD, Salzburg of
  GeoSphere, Zürich of the DWD and Ljubljana of GeoSphere, which alone reach them. Real
  answers for six German towns are read and drawn. Left: a look on a phone in the rain, and
  the rest of Europe.
  **Warnings** (2026-12-20): Open-Meteo has none, so they come from
  [GeoSphere Austria](https://www.geosphere.at)'s open warning API (`GeoSphereWarnings`): no
  account or key, CC BY 4.0 (credited under them), the municipality's warnings for a place by
  its position, in English as the app's other texts. It covers Austria only, so places outside
  it are not asked about; MeteoAlarm would cover Europe, but by warning regions that need their
  outlines to find a place in. Wind, rain, snow, black ice, thunderstorms, heat and cold in
  yellow, orange and red: a card under the weather now with each warning's level colour (the
  sun's amber, the theme's danger, and between them), when it holds on the place's clock
  ("Until 7:00 tomorrow") and its text, a tap showing what to expect and what to do; the most
  severe also as a line under the temperature. Fetched after the forecast and kept with it,
  so they show offline until they are over. Two cases in `WeatherTest`, pictures in
  `examples/apps/build/weather/`. Not yet checked on a phone.
  **Notifications** (2027-01-01, the maintainer's wish: "pop-ups now and then, with the weather
  now"): three kinds, each a switch under the places and each a channel of its own in Android's
  settings, all off as the app comes, since Android asks for the permission and a look in the
  background costs something. *The day's weather* once a day from an hour the user picks
  ("Vienna: 4°, partly cloudy", "Today 1° to 9°. Rain likely around 15:00."), not later than four
  hours after it, when it would be no news. *Rain soon* before rain or snow begins in the next
  two hours by the quarters of the forecast ("Rain from around 15:45"), once per rain, not for a
  few drops, not for rain that falls already, and only between 7 and 22 o'clock. *Warnings* when
  a weather service's warning is new or has risen a level (Austria, as the warnings themselves);
  an orange or red one at once, a yellow one by day. They are about the place the app shows, as
  the widgets are, and a notification that is over leaves the screen by itself. What is due and
  what was told is common code (`WeatherNotices`, no clock and no system of its own), so it is
  tested on the JVM. On Android `WeatherLooks` plans the looks with `JobScheduler`, which costs
  the battery least: no exact alarm, no service that stays, a look only with a network and put
  together with other apps' work. Rain and warnings look once an hour and not on a low battery,
  the day's weather alone once a day; a look that could tell nothing (rain alone, at night) asks
  no server, only the place shown is fetched, and a forecast younger than half an hour is not
  fetched again, whether the widgets or a look got it. The desktop, the native program and the
  browser have nothing that looks while they are closed and offer no such switches.
  `WeatherNoticesTest` (thirteen cases), `WeatherLooksTest` on the simulated Android (eight),
  screenshots `weather-notifications`, `-dark` and `-time`. On a Galaxy S24 (2027-01-02, an app
  of the weather alone) the switches, Android's question and its refusal, the dial and the day's
  weather worked as meant, the notification a fifth of a second after "Done"; a look that needs
  no request took 33 to 45 milliseconds. That app fell over at the first switch: Android throws
  at a job that waits for a network from an app without `ACCESS_NETWORK_STATE`, which the
  development APK has for the settings' sake. A look now asks only for what the manifest allows,
  and an app of the weather alone needs that permission and `RECEIVE_BOOT_COMPLETED`. Also from
  that test: a tap on a notification shows the weather, not the page the app was left on; the
  hour's row stays in place, pale, while the day's weather is off; and the hourly look comes in
  the last third of its hour, so two are about an hour apart. Left for a phone: that Android
  starts the hourly look by itself, also in Doze and with its battery saver, what a look with a
  request costs, and what a day of them does.
  The home page now sits on an animated scene in the manner of Samsung's weather (the
  maintainer's wish): the place's sky at its hour (sun or moon on their arc, stars, soft
  clouds, hills and mist, rain, snow, fog, lightning), and a person whose day follows the
  place's clock: asleep, waking up, breakfast, the train to work, the desk, the train home, a
  run in the park, a book in the armchair, and to bed again (`DayScene`, `Activity`). The page
  below takes the sky's deep tone, with cards of frosted glass; six screenshots
  `weather-scene-*` through the day.
  From the maintainer's notes (2026-12-21): the 3D ground less blocky, smooth and clean as
  Samsung's, and drops on the glass when it rains. The models are rounded now (walls, roof
  slabs, furniture, the carriage and the town as `Mesh.roundedBox`, limbs as capsules, trees as
  clusters of round crowns, round things with enough segments to shade smooth), in clearer
  pastel colours under a brighter ambient light. In the rain, drops land on the glass in front
  of the scene, sit, and the larger ones run down faster and faster, wandering a little and
  leaving a wet trail (`dropsOnGlass`).
  Home-screen widgets in three kinds (the maintainer's wish of 2026-12-18): the weather and
  the next four days (4×2, as Samsung's on the phone's second page), a small one with the
  temperature and the place (2×1), and the weather beside the time and the date (4×2). Each
  lies on the place's sky at its hour; kpui draws it into a bitmap (`renderWidget`), the
  clock's time and date are the system's `TextClock`s over it, and a tap opens the app. They
  are drawn again when the app goes to the background and every half hour, when they also
  fetch a forecast older than that (`WeatherWidget` in common code, `WeatherWidgets.kt` in
  examples/android; screenshots `weather-widgets-*`). They work in kpui's launcher (H8) and in
  any other. Each can be transparent instead, as Samsung's can, with light or dark type: a
  settings page with a preview on a light and a dark wallpaper, which the home screen opens
  from its edit mode (`WeatherWidgetSettings`, `weather-widget-settings`). The small one is
  2×2, and stands left, in the middle or right on kpui's launcher as on others. A 2×1 one
  ("Weather, one row", the maintainer's wish of 2026-12-18) shows the sky, the temperature,
  the place and the day's range in one row. Then, from a design brief the same day: the place's weather now in large thin type with a
soft shadow behind it, the weekday and the time under it; the next hours on a card of glass
lying over the scene's lower part, with a line of what is coming above it, per hour the time,
a white icon and the temperature, a soft curve with a dot through the temperatures and the
chance of rain with a drop; a calm lake between the hills; rain that falls at many depths,
blurred by its motion and slanted by gusts of wind, while the larger drops on the glass take
in the ones they run into; and in the places' settings a choice of what the scene shows
(Auto, clear, cloudy, rain, heavy rain) to see the effects whatever the sky does. Later the models got
their details and colours: boards on the floor, panelling, a bookcase of coloured spines, a
picture, a clock, curtains and a cross in the window, a rug and a large plant in every room; a
garden with bushes in flower, flowers along the front and stepping stones; a scarf, a belt and
trainers on the person; drawers and things on the desk, a nightstand, a cushioned armchair; the
train with doors and a pantograph, the town with cornices, doors and glass, trees before it;
benches, firs and flower beds in the park, all at about the triangles the plainer scene had.

  **From Blender, and with several people** (2026-12-23). The maintainer compared the scene as
  meshes in Kotlin, as models from Blender and as flat Lottie drawings, and chose Blender. So
  every hour is modelled there now (K17): the bedroom, the kitchen and the living room in one
  house, an office of its own with the town in its windows, a train one looks into while the
  town goes by, and the park. The models are made by scripts (`examples/apps/models/weather`),
  with the shade in their corners baked into the colours and movements made for bones: breathing
  under the quilt, stretching, sipping coffee, typing, looking up from a phone, a cat's tail.
  There are four people, the maintainer's wish too: Mila, Noah, Amara and Emil (`ScenePerson`),
  each with a face, hair and build of their own and clothes for every hour. Each place has its
  own, or one picked under Scene in the places' settings is in all of them; two of the others
  ride along on the train. The 3D of a frame takes about 1 ms on the JVM where the rooms are and
  1.6 ms with the train, where all that passes moves (2.5 before the core left out what lies
  beside the canvas): people have 2,000 triangles and the rooms 11,000 instead of 4,400 to 5,400
  altogether. The files add 1.4 MB to a package. Not yet measured on a phone.
  When it snows, snow lies on everything outside: the lawn and the hills, the bushes, the trees,
  the town, the train and the roofs. Most of it is the same models with other colours
  (`Model3D.recolored`), white where they face up; only the heaps on the two roofs are modelled.
  "Snow" is one of the scene's weathers in the settings, to look at it in summer.

### W6 · Camera

- Photo and video with CameraX (preview, tap to focus, zoom, flash, front and back camera,
  the lenses CameraX exposes), saved into `MediaStore` so that kpui Photos (G6) shows them at
  once. The preview is a platform view; the controls painted over it need K12.
- Answers `MediaStore.ACTION_IMAGE_CAPTURE` and `ACTION_VIDEO_CAPTURE` for other apps.
- It does not try to match Samsung's camera: the S24's processing and some lenses are behind
  Samsung's private APIs. Samsung's camera stays the default for photos that matter; kpui's
  camera is for quick pictures and as a test of a live preview with controls.
- First part in (2026-12-15), photos only: Camera2 rather than CameraX, since one preview and
  one still size are little code and the examples have no library of that kind yet. The
  preview is a `TextureView` drawn in place (K12), with the grid, the focus ring, the
  self-timer's count and the zoom steps (0.6 to 10 on the S24, from the camera's zoom range)
  over it. Flash off/auto/on with a precapture for the exposure, a self-timer of 3 or 10 s,
  front and back, pinch and steps to zoom, a tap to focus and meter. Photos go to
  `DCIM/Camera` through the media store; the round picture beside the shutter opens the last
  one in kpui's viewer (G6). `IMAGE_CAPTURE` shows the photo to keep or take again and hands
  it into the caller's `EXTRA_OUTPUT`, or as a small picture; `STILL_IMAGE_CAMERA` opens it
  too. The flash, the timer, the grid and the side are kept.
- Checked on the S24: the preview front and back, a photo into `DCIM/Camera` that the viewer
  shows upright, the request with retake and keep, the zoom steps. Found: the S24 ignores
  `JPEG_ORIENTATION`, so the camera writes the turn into the photo's EXIF itself. Not yet:
  videos and `VIDEO_CAPTURE`, the flash on a real scene, how it feels in daily use.
- QR codes and the volume keys (the maintainer's wish, 2026-12-18). While the preview runs,
  small frames (at most 1280 wide, three a second, on a thread of their own) go through
  ZXing's QR reader (`zxing-core`, plain Java, no Google services: the camera's first
  library, as no Android API reads QR codes without Play services). A code in the picture
  shows a chip over the preview with what it holds (`ScannedCode`: a link, a phone number,
  an e-mail address, a place, a Wi-Fi network, text) and one button: open it in the app that
  fits, copy the text, or copy a network's password (joining one needs the system's own
  question, so "Open" there is the Wi-Fi settings). The chip goes once the code was out of the
  picture for a moment; one put away stays away while the code stays in sight. A button in
  the top bar turns scanning off, kept. Where a camera takes no third stream the session is
  made again without it. The volume keys (and a camera key) take a photo, as on every phone.
  Tests in `CameraTest`, screenshots `camera-qr` and `camera-qr-wifi`. Checked on the S24:
  the preview opens with the scanner's stream beside it. Real codes have been read with it in daily
  use since ([APPS-CHECKPOINT.md](APPS-CHECKPOINT.md), "Camera").
- The shutter's sound is the owner's choice (the maintainer's wish, 2026-12-18): a speaker in
  the top bar turns it off, kept like the other settings. `MediaActionSound` always plays as
  enforced audible, through silent mode too, so the camera asks the ringer itself: a silenced
  phone takes its photos silently. Where the law wants every photo heard
  (`MediaActionSound.mustPlayShutterSound()`, Japan and Korea) the sound stays on and the
  speaker says so. Two cases in `CameraTest`.
- Videos and more of what phones' cameras have (the maintainer's wish "Kamera: weitere
  moderne Features", 2026-12-18). PHOTO and VIDEO under the preview, or a swipe across it;
  a swipe up or down turns to the other camera, as on Samsung's. Videos are recorded with
  `MediaRecorder` from a persistent input surface that the session has from the start (16:9,
  at most 1920 × 1080, H.264 at 17 Mbit/s, AAC sound), so that the recording starts without
  making the session again; the microphone is asked for the first time videos are chosen, and
  without it they are silent. The red shutter starts and ends a video (the volume keys and the
  self-timer too), the time runs over the preview, the flash button is a light while filming,
  and a video goes to `DCIM/Camera` with the start's and end's sounds; the app going away
  keeps it. A tap's focus ring has a slider beside it for the exposure (dragged up brighter,
  within the camera's `CONTROL_AE_COMPENSATION_RANGE`); once the ring has gone, a badge shows
  the exposure and gives the camera's own back. With the grid on, a level shows how far the
  phone is turned from upright or landscape (`OrientationEventListener`), yellow within a
  degree. The round picture beside the shutter is the gallery's newest photo or video from the
  start (the camera shares kpui Photos' package, so it sees what the gallery may read) and
  opens it in kpui Photos' viewer; with none, it opens kpui Photos (the maintainer's wish).
  `VIDEO_CAMERA` opens in video; `VIDEO_CAPTURE` records one video into the cache, shows its
  length to keep or retake, and hands it into the caller's `EXTRA_OUTPUT`, or into
  `DCIM/Camera` with its address in the answer. Tests in `CameraTest`, screenshots
  `camera-video` and `camera-exposure`. Not yet: 4K and 60 frames, stabilisation; the level's
  direction and the video's turn are guesses until checked on the S24.
- While filming (2026-12-25): the button on the right holds the video and goes on with it in the
  same file (`MediaRecorder.pause`), and the time over the preview stands still meanwhile; the
  one on the left takes a photo and the video goes on, without the shutter's sound, which the
  video would hold. The photo has the video's shape and is as large as the camera's largest
  video, which Android promises as a third stream beside preview and recording; a camera that
  takes no third stream films as before and shows no button for it. The screen stays on while a
  video runs or the self-timer counts: it went dark after the phone's screen timeout, which sent
  the app away and ended the video. `VIDEO_CAPTURE` keeps to what the asking app says:
  `EXTRA_DURATION_LIMIT` (the end stands beside the time, held time does not count),
  `EXTRA_SIZE_LIMIT`, and `EXTRA_VIDEO_QUALITY` 0 or a small size as 640 pixels wide at
  1 Mbit/s. Tests in `CameraTest`, screenshot `camera-video-paused`. Left: how photo and video
  look on the S24, and whether the video misses a frame at a photo.
- The picture fills the screen (the maintainer's wish, 2026-12-30: "Die Kamera app soll keine
  schwarzen boxen haben, sie soll ganz durchlaufen"). It runs on behind the status bar and the
  navigation bar and the controls float over it, each on a dark ground that is seen through a
  little, cut in the shape picked for all apps; the shutter and the round buttons beside it stay
  round. A light shade lies behind the phone's bars only. The preview keeps its own shape (4:3, or
  16:9 for videos) and covers the window from its middle, so on a tall phone its sides lie past the
  screen's edges: `Framing` does the sums, also for a tap, which still focuses where it was meant.
  The photo is saved whole, a little wider than what one saw. A window so far from the picture's
  shape that less than half of it would be seen shows it whole. In a low window the controls stand
  at the picture's ends; on a phone the activity stays upright. Tests in `CameraTest`, screenshot
  `camera-sideways`.

### W7 · PDF reader (maybe)

- Opens PDFs from W4 and from other apps (`ACTION_VIEW`, `application/pdf`): pages rendered
  with Android's `PdfRenderer` at the zoom's resolution (K9, tiles as for large photos), pages
  in a list or a pager (K11), a page jump, and text search where `PdfRenderer` (Android 15)
  gives the text. On the desktop and in the tests a fake renderer.
- **Built; opened on the S24, where a document's links to its own pages did nothing (fixed below,
  and that fix checked on an emulator only).** `pdf/` in `examples/apps`: `PdfDocument` is what the
  platform fills (the pages' sizes, a picture of a page as an `ImageRequest`, `search`),
  `PdfSource` opens one with or without a password, and `SamplePdf` is the made-up handbook
  of the desktop and the tests, whose pages `examples/desktop` draws with Skia letter by
  letter, so that the search's marks lie on the words. The reader is a pager (K11) of pages
  that zoom and pan (K9); a page is asked for at the size it is shown at and, from a zoom of
  1.2 on, again at two to four times that, the sharper picture lying over the first once it
  has come. A tap on the page number asks for a page, the grid of all pages jumps to one, and
  the reader comes back to the page a document was left at (kept per document for the last
  forty). The search waits a moment after the last key, goes to the first place at or after
  the page in view, steps through the places and marks them on the pages. On Android
  `PdfActivity` ("kpui PDF") with `PdfRenderer`: it opens from W4 and other apps
  (`ACTION_VIEW`), picks a document itself (`ACTION_OPEN_DOCUMENT`), and searches the text
  and opens documents with a password from Android 15 on; below that the search says what it
  needs and a locked document says that it is locked. `runPdf` on the desktop; fourteen
  cases in `PdfTest`, five screenshots. Left: the check on the S24 (above all whether the
  places `PdfRenderer` finds are in the page's points from its top left, as the marks
  assume) and reading by scrolling down a list of pages (FEEDBACK.md, apps 125); tiles at the
  zoom's resolution, in place of one picture capped at ten million pixels, are below.
- **Links** (2026-12-20, built, not yet checked on a phone). `PdfDocument.links` gives a page's
  links in its points: to a page of the document, or to an address. Android reads them from
  `PdfRenderer` from version 15 on (`getLinkContents`, `getGotoLinks`); below, a page has none
  and taps stay the page's. The links of the page shown and of those beside it are read as
  pages turn. A tap on a link to a page goes there; a link out of the document asks "Open
  this link?" with the address first, and only web and mail addresses are offered (a link to
  a file or an `intent:` is not followed). The sample handbook's first page lists its
  chapters as links and the project's site; `PdfTest` taps them, screenshot `pdf-link`.
  Left: links for screen readers and a hand cursor over them (FEEDBACK 152).
- **Links to pages read from the file** (2026-12-21, checked on an emulator with Android 17,
  not yet on the S24). On the S24 a document's links to its own pages did nothing, web links
  worked. `PdfRenderer.getGotoLinks` gives a link to a page only when it is a GoTo action to
  an `/XYZ` view: of the twelve ways a PDF writes one
  (`examples/android/scripts/pdf_links.py` writes them all) it gave three, and none of
  LibreOffice's, which puts `/Dest [page /XYZ ...]` straight on the link; pdfLaTeX's hyperref
  (a GoTo action to a named `/XYZ` destination) was among the three. `PdfLinkReader` (common
  code) therefore reads a page's link annotations from the file itself: classic and compressed
  cross-references (object streams, PNG predictors), incremental updates, explicit and named
  destinations (`/Names` tree and the catalog's `/Dests`) on the link or in a GoTo action, the
  crop box and `/Rotate`. It reads the file through a second descriptor at the places it
  needs, decompressing with the platform's zlib. The pages' links come from it; the
  addresses from `PdfRenderer` from Android 15 on, below from it too, so links now work
  below Android 15 as well. An encrypted or damaged file, or one whose page count differs
  from the renderer's, falls back to `getGotoLinks`. Five cases in `PdfLinkReaderTest`, among
  them a tap through the model; on the emulator every one of the twelve forms and a
  LibreOffice document led to their pages. Left: the check on the S24 with the document of
  the report, and links below Android 15 (no emulator of that here).
- **Tiles at the zoom's resolution** (2026-12-21, built, not yet checked on a phone). A zoom
  that settles lays a grid of tiles over the page's own picture, each about 256 logical
  pixels at its zoom step, so a page is sharp up to the reader's zoom of six.
  `PdfDocument.tile` gives a part of a page in fractions of it, drawn at the size it is shown
  at (`PdfRenderer` with a matrix on Android, Skia on the desktop). Only the tiles in the
  window are drawn and so loaded, and none while a zoom still glides towards its step: a
  phone's page at a zoom of 3 is 35 tiles, of which fewer than half load. `PdfTest` double taps
  a page and counts them, screenshot `pdf-zoom`. Left: the check on the S24, above all how fast
  tiles come while panning at six times (FEEDBACK 157). Since 2026-12-26 a zoom of two fingers
  is tiled as well: it ends on a page painted large, and the tiles were cut for that size
  instead of the page's own, so they lay nowhere and the page stayed blurred until a double tap.
- **Back closes the search** (2026-12-23). The reader is the first screen of its `navHost`,
  which asks for back only while another lies below: with the search open, back closed the
  document. The search's bar takes back itself now, and `PdfTest` presses the window's back.
- **Real documents in the browser** (2026-12-26). A browser gives a page no way to draw a PDF,
  so the page of `examples/isle-web` brings PDF.js, Mozilla's library that is Firefox's own
  reader (Apache License 2.0; `gradle/pdfjs.gradle.kts` fetches its release from the npm
  registry by checksum, and it lies in `pdfjs/` beside the page, 4.7 MB, of which a visitor
  loads 1.9 MB when the first document is opened and nothing before). `WebPdf.kt` is the
  reader's `PdfDocument` on it and `kpui-pdf.mjs` its few lines of JavaScript: pages and tiles
  drawn at the size they show at, the search (capitals and line ends do not count, a word in
  several pieces is found, a box on each line), links to pages and addresses, passwords. The
  reader's page (`?app=pdf`) still starts with the made-up handbook; "Open a PDF" asks for a
  file, and one dropped onto the reader opens (`PdfModel.openFile`). In the files app a PDF of
  the user's folder opens in the reader, which lies over the files until one goes back, in
  place of a tab of the browser. The service worker keeps the library, so documents open
  without a network. `WebPdfTest` reads a document `make_documents.py` writes (sizes, pixels,
  search boxes on ink, links, password, damaged files, a drop, the files app) in Chromium and
  Firefox. Left: without a network, text that needs one of Adobe's character maps (East Asian
  text of older documents) is missing, since the 169 maps are not kept; forms, outlines and
  copying text; and a page cannot be zoomed with a mouse, since `zoomPan` knows two fingers
  and a double tap only.

### W8 · Maps (maybe)

- A map on OpenStreetMap: vector or raster tiles from an open tile server (the PR names it
  and keeps to its usage policy), pan and pinch (K9, I4), the current place, search
  (Nominatim), and opening `geo:` links from other apps. Offline areas and routing come later,
  if at all.
- **Built; checked on the S24 on 22 and 23 December 2026, against the real servers (the entries
  below say what was looked at).** `maps/` in
  `examples/apps`. The map is raster tiles from `tile.openstreetmap.org`, placed by a camera
  (a point and a real-numbered zoom) that a drag moves, two fingers, the wheel, a double tap
  and two buttons zoom, and a flick lets glide on; the tiles come from the level nearest to
  the zoom, and after zooming in the level left stays underneath until the closer tiles
  have come. A search field with a panel of results, a card for the place shown, a pin on a
  long press, the phone's place with how sure the phone is of it, a scale, and `geo:` links
  in (points, labels, words to search for) and out ("Open in another app").
  What the servers' operators ask is kept in code and in tests. For the tiles
  ([tile usage policy](https://operations.osmfoundation.org/policies/tiles/)): the app's own
  `User-Agent` and no `Referer` (`UrlHttp`), a disk cache that goes by the server's
  `Cache-Control` and `Expires`, asks again with `If-None-Match` and keeps a tile seven days
  when the server says nothing (`WebTiles`, `TileStore`), only the tiles in view, two
  requests at a time, a minute's silence after a refusal, no offline download, and
  "© OpenStreetMap contributors" in view at all times, the card and the panel moving out of
  its way. For the search
  ([Nominatim usage policy](https://operations.osmfoundation.org/policies/nominatim/)): it
  runs only when the user sends it off, never per key, at most once a second, the same
  words are answered from memory, and the last places chosen are kept. Both servers are
  settings of the app, so either can be changed or switched off without a new build. The
  policy counts the one request a second for the app as a whole: fine for an example, while
  an app with many users needs a geocoder of its own, which the setting is for.
  On Android `MapsActivity` ("kpui Maps") with `LocationManager` (no Google services) and
  `ACCESS_FINE_LOCATION` as the one new permission, asked for on the first tap of the
  button; the rough place does as well. On the desktop `runMaps`, with `--sample` an island
  drawn there that asks nobody, which the tests and the screenshots use too (`SampleMapServer`
  answers as a tile server and as Nominatim would). Twenty-five cases in `MapsTest`, seven
  screenshots. Left: the check on the S24 and one look at the real servers (which the cloud
  cannot reach; done on 22 December, see below), sharper tiles (vector tiles were the
  answer, see below), turning the map, and what the item itself leaves for later.
- **A dark map, and tiles at the screen's density where a server has them.** In the dark
  theme the tiles go dark without a server of dark tiles: `DarkMap` inverts each colour and
  turns its hue back, so water stays blue, parks green, land a dark grey and names light, and
  the platform draws each tile once through that colour matrix as it is decoded
  (`MapsPlatform.darkTiles`: Skia's colour filter on the desktop, `ColorMatrixColorFilter`
  on Android). A dark tile is a picture of its own beside the light one, so switching the
  theme asks the server for nothing. A platform without a filter gets its light tiles dimmed
  under a dark layer; the ground and the credit's plate follow the dark map. A tile template
  with `{r}` names a server that has tiles of twice the pixels (`@2x`): on a screen of one
  and a half pixels a point and more those are fetched instead, still one picture a tile.
  OpenStreetMap's own server has one size, and fetching the next level's four tiles in its
  place would ask it four times as much as the map shows, which its policy asks apps not to
  do; there the tiles stay as they are, drawn larger. Four cases in `MapsTest`.
- **Directions from A to B, by public transport first** (Refs #208). A "Directions" button on
  a place's card and beside the search opens a card with the two ends (a place searched for,
  the phone's place, or a point pressed on the map), a swap button, the way (transit, walk,
  bike, car) and the time (leave now, depart at, arrive by, today or tomorrow, on the time
  picker); below it the routes found (when, how long, how often one changes, the lines as
  badges in their own colours, the minutes on foot, a delay in red) and one route in detail
  (each leg with its stops, platforms, times with the timetable's struck through when live
  data says otherwise, the stops in between to open). The map draws the route, a line per leg
  in the line's colour, walks as dots, and fits itself into what the card and the sheet leave
  free; in a window wider than 720 pixels the same is a column on the left. When no answer
  comes, the last routes stay with a line that says why and from when; no routes and refusals
  are said plainly. "Earlier" and "Later" around the list ask for the page of connections
  before or after with the answer's `pageCursor`, one request a tap. The routes come from [Transitous](https://transitous.org), the
  community's MOTIS server over Europe's timetables (`Routes.kt`), whose
  [usage policy](https://transitous.org/api/) is kept in code: free and open-source apps that
  sell nothing (kpui is under the Apache licence), the app's User-Agent with a contact,
  routes asked for only when the user changed the question (never per key, never ahead), the
  same question answered from memory for a minute and a second between requests, a link to
  [its sources](https://transitous.org/sources/) under every list and to its donations page
  in the settings, where the server can also be changed or switched off. Walking, cycling and
  driving go to the same server (`directModes`, up to an hour), which the policy allows. The
  model is common code (`Directions.kt`); the island of the sample has a tram and a bus that
  `SampleMapServer` answers for as MOTIS would. Sixteen cases in `RoutesTest`, three of them
  reading answers recorded once from the real server (Graz to Vienna, Stephansplatz to
  Schönbrunn, and Munich with live delays), seven screenshots (`maps-route*`). Left: the
  check on the S24 against the real server; tickets and fares (MOTIS has `withFares`, few
  feeds carry them); live data is only where the operators publish it (Munich's S-Bahn had
  it, Vienna's Wiener Linien and Graz had none on 21 December); car routes are OpenStreetMap's
  streets without traffic; and an app with many
  users would have to talk to Transitous first, as its policy asks above 720 routes a day.
- **Start a journey** (EST on the S24: "mach noch einen Start journey funktion"). "Start" on
  a route's details: the map follows the phone close in (zoom 17), a wedge on its dot shows
  where it is going; a card at the top says what to do now (walk to the stop, the line's badge
  and where it goes, when it leaves with its delay and from which platform, where to get off,
  the stops left by the phone's place or the timetable, the next line's departure during a
  walk); a bar at the bottom the arrival, the time left, "Next" and "End". The journey moves on
  when the phone is within a platform's length of a leg's end (a change of platform at the same
  stop is passed straight away), or by "Next"; "End" and the back key return to the details.
  The screen stays on meanwhile (`MapsPlatform.keepScreenOn`, the window's flag on Android).
  While a line ahead has live data the route is asked for again once a minute with the same
  question, through Transitous's memory and its second between requests; a route without live
  data is never asked again. Common code in `Journey.kt` and `JourneyView.kt`; four cases in
  `MapsJourneyTest` with a fake location feed, and `maps-journey*` screenshots at the S24's
  size. Same change: the map measures itself without the system's bars (the zoom buttons lay
  under the directions' card on the S24), and on a short screen the zoom gives way before the
  crosshair does.
- **A journey outlasts the app.** Android ends an app nobody looks at when it needs the
  memory, and on a journey that is the moment the ticket app or a message was opened: back in
  Maps, the journey was gone. The route travelled, its question and the directions' two ends
  are now written to the settings when the journey starts and whenever its live data changes
  it, how far the traveller is (leg, stops passed) at every step; a new `MapsModel` takes the
  journey up again without asking anybody: the screen stays on, the map shows the leg until
  the phone says where it is and follows it then, the route's live data is asked for at the
  first tick, and "End" returns to the route's details as before. "End", the back key, an
  arrival and a route whose arrival is an hour past let the journey go. The route is kept the
  way MOTIS sends one (`Transitous.write`), so one reader does for both; `SavedJourney.kt`,
  three cases in `MapsJourneyTest`. Not checked on a phone: that Android really brings the
  activity back this way after it ended the process.
- **A map of its own: lighter and calmer, drawn from vector tiles** (EST after a night with
  it: "die Karte heller und ruhiger"). The map is no longer OpenStreetMap's pictures, which
  are made to show everything at once, but vector tiles in the OpenMapTiles schema from
  [OpenFreeMap](https://openfreemap.org) (no key, no account, no limits; its
  [terms](https://openfreemap.org/tos/) ask for an app's own `User-Agent`, no downloads of
  whole areas, and the credit in view, all kept), drawn by the app in a look of its own:
  pale land, white streets with a thin edge, soft water and green, houses only close in, no
  shops, no house numbers, no farmland, footpaths from level 17, and names only for places,
  water, stations, parks and streets, in the user's language where the map has it. The dark
  theme has its own palette instead of inverted pictures. `VectorTile.kt` reads the format by
  hand (Mapbox Vector Tile is Protocol Buffers with five messages; no library came in for
  it), `MapStyle.kt` is the look (what is drawn from which level, in which order, how wide,
  in which of `MapPalette`'s colours), `VectorTiles.kt` fetches: the TileJSON once (it names
  the tiles' address, which moves to a new folder every week, their deepest level and the
  credit), then one vector tile for the four tiles of the map it holds and for every deeper
  level below it, through `WebTiles` with its cache, gzip asked for (a town's tile is 400 kB
  instead of 700), and a kept tile not asked for again for two weeks. Each tile of the map is
  drawn once into a picture by the platform (`MapsPlatform.drawTiles`: Skia on the desktop,
  `android.graphics` on Android, some sixty lines each that only draw what `TilePicture`
  lists) at the screen's density, up to two pixels a point (twice a server's pictures; three
  would be 35 MB of tiles on a phone's screen), and frames show it as they showed a server's
  picture. Streets' names are part of that picture, straight along a
  stretch that lies wholly in the tile; places' names stand over the tiles, so no edge cuts
  them, they keep their size while two fingers zoom, the more important one stays where two
  would touch, and no street is named under them. The map now goes to level 20, the
  server's last tiles (level 14) drawn larger. A platform that cannot draw keeps
  OpenStreetMap's pictures; so does anyone who sets such a server in the settings, which
  take a TileJSON's address or a tile address ending in `.pbf` or `.mvt` for a drawn map.
  Settings from before move to the drawn map once. The sample's island is sent as vector
  tiles too (`SampleVectorTiles`), so the screenshots show the real style. Thirteen cases in
  `VectorMapTest`. Run once from the cloud against the real servers on 22 December: Vienna's
  tiles from OpenFreeMap (four tiles of 360 to 490 kB for a phone's screen at level 15), a
  search at Nominatim and a route from Stephansplatz to Schönbrunn at Transitous all
  answered. Left: the check on the S24 (how long a tile takes to draw there, and the
  battery while the map is dragged; whether three pixels a point are worth their memory); a street that runs along a tile's edge is not named
  there; names along curved streets are left out instead of bent; no icons for stations.
- **On a journey the way the phone goes is up.** `MapCamera` has a `bearing`, the compass
  direction at the top of the box. The ground (tiles, the route, the phone's dot with its
  wedge) is still drawn with north up, in one layer that kpui turns as a whole
  (`rotate(-bearing)`, the core's turned elements); the names over the map and the pin stand
  upright at their turned places, and the names find their room by where they stand on the
  screen, anew every 15 degrees. A turned map draws more of itself than the box is wide and
  high, for the box's corners (`coveredWidth`, `coveredHeight`: half as many tiles again on a
  phone at 45 degrees). Fingers keep to the box: a drag, a pinch's middle and a long press are
  turned into the map's axes by the camera, so the map goes where the finger goes. While a
  journey follows the phone, each new direction it reports (none while it stands) turns the
  map in a third of a second, the shorter way round, around the phone's dot, which stays
  where it is; changes under 4 degrees are a phone's trembling and turn nothing. A compass
  appears over the zoom buttons as soon as north is not up, its red half pointing north; a
  tap turns the map north and keeps it there for the rest of the journey, the crosshair gives
  it back to the way the phone goes. A route shown whole, a place and the journey's end are
  north up. The streets' names, which are part of a tile's picture, would turn with it and
  stand on their heads: a turned map's tiles are drawn without them (pictures of their own,
  the ones of before lying under them for the moment that takes), and the map writes the
  names over the tiles itself, each along its street as it now lies and the way round that
  reads from the left (`PaintScope.rotate`; `TilePicture.streetNames`, kept for 512 tiles).
  With north up nothing changes: the names stay in the pictures and cost nothing in a frame.
  Cases in `MapsJourneyTest` (`onAJourneyTheWayThePhoneGoesIsUp`,
  `aTurnedCameraKeepsTheBoxAndTheMapTogether`) and `VectorMapTest`; the `maps-journey*`
  screenshots show a map that looks west and one that looks south-south-west. Left: a
  street's name can meet a
  place's on a turned map, since their room was shared out with north up; on the GPU
  renderers a turned layer is a picture of the window's size and a pass of its own, so the
  corners of a turned map stay empty there and its streets' names are costly (Android and
  the desktop's Skia turn the canvas); and the look at it on the S24, above all how steady a
  phone's direction is while walking and what a frame with the names costs.
- **The compass turns the map, also for someone who stands** (from the S24's check of 22
  December: the map turned only once one walked). Which way the phone points now comes from its
  attitude (`MapsPlatform.compass`; Android's rotation vector, corrected to true north), for a
  phone that lies flat, is held up or anything between (`Compass.heading`: where the top of the
  screen and the phone's back point along the ground, added up). `HeadingFilter` makes a
  direction of the readings: a hand's sway says nothing, a turn is said in steps of 6 degrees
  and once more where it ends, so a phone at rest costs no frame. From 4 m/s on the way it goes
  counts instead of the way it points, since in a tram a phone points anywhere and has steel
  around it; the compass is switched off meanwhile, and comes back when no fix has been that
  fast for 20 seconds. It is also off while the phone's place does not show and while the app is
  not on screen. The wedge on the phone's dot is a view of its own, so that turning the phone
  over a map with north up draws the wedge and not the map. New without a journey: the crosshair
  pressed once more while the map is on the phone's place turns the map with the phone, pressed
  a third time it turns it north; a finger that moves the map away ends it. Three cases in
  `MapsJourneyTest`, a `maps-heading` screenshot. Left: the look at it on the S24 (how calm the
  map is in a walking hand, and near a tram's steel).
- **Maps asks its servers for less** (the S24's check of 22 December gave 4.9 of the app's
  8.6 mAh in two and a half minutes to the mobile radio). A journey's live data is asked for
  as often as it matters: once a minute while a departure or the stop to get off at is within
  five minutes, up to five minutes apart otherwise, and not at all while the app is not on
  screen, where it went on once a minute (`Journey.refreshEvery`, `pause`, `resume`). Twenty
  minutes that end twenty minutes before a departure cost 4 requests instead of 20. The map's
  tiles are asked for once a level has been on screen for 150 ms, and a request that is on its
  way when its tile leaves the screen is finished and kept. That saves little: pinching out
  and in again over Vienna took 19 requests and 3.3 MB instead of 22 and 3.5, zooming by the
  buttons the same as before, and four flings, whose requests are no longer thrown away, 18
  instead of 15. Cases in `MapsJourneyTest`, `MapsTest` and `VectorMapTest`. Left: the radio's
  share measured again on the S24.
- **The map along a route, saved for offline.** A button beside "Start" in a route's details
  fetches the map's vector tiles along the way into the disk's cache (`OfflineMap`,
  `RouteTiles`): from the level that shows all of the route down to the deepest one, first the
  levels above, then the walks and the stops' surroundings, then the rides in between, at most
  1000 tiles and 50 MB. The details say how far it is, can stop it, and go on after a lost
  connection from where it broke off. Five kilometres through Vienna are 32 tiles and 5 MB,
  Vienna to Salzburg about 720 tiles. Saved tiles count as the newest in the cache, so that
  others make room first, and whether they are all still there is looked up each time the route
  is shown. Only for tiles that are drawn here: OpenFreeMap allows a download its user starts
  (3000 tiles, 50 MB), OpenStreetMap's server of pictures forbids it, and has no button. Four
  cases in `VectorMapTest`, a `maps-route-saved` screenshot. Left: on Android the cache is the
  app's cache folder, which the system may empty when the phone runs out of room; saving an
  area without a route.
- **Two fingers turn the map**: a pinch says how far the fingers turned as well
  (`PinchEvent.turn`), and the map turns with them about the point between them. Fingers that
  zoom never keep quite level, so it waits until they turned by 12 degrees in all and goes on
  from there without a jump; a map let go within 8 degrees of north goes there by itself. The
  compass's button turns it back as after a journey, and a journey's map turned by hand no
  longer follows the phone until the crosshair is pressed. A mouse turns it with Ctrl held
  while it drags to the side, around the map's middle. Two cases in `MapsTest`, one in
  `TouchTest`. Left: the feel of it on the S24.
- **What leaves a stop, tapped on the map.** A tap on a station or a stop (its dot or its
  name) opens its card with the next departures: the line's badge, where it goes, the platform,
  the minutes until it leaves (the time itself from an hour on), a delay in red with the
  timetable's time struck through, a cancelled line struck through. A station or stop found by
  the search has the same card. The departures come from Transitous too (MOTIS's `stoptimes`,
  `Departures.kt`), asked by the place, since the map's tiles know no ids of the timetables:
  every stop within 150 m, so that a square's trams and its underground are on one list, with
  the stop's own name where it differs. One request when the card opens, one for "Refresh" and
  one for "Later"; in between the minutes count down by the phone's clock and what has left
  drops off the list. Not while the directions or a journey are open, and not on a server's
  pictures, whose names nobody knows. Nine cases in `DeparturesTest`, one of them reading an
  answer recorded once from the real server (Wien Hauptbahnhof, 23 December),
  `maps-departures*` screenshots. Left: the look at it on the S24; a large station whose
  platforms lie further than 150 m from its name on the map shows only a part of its lines.
- **A tap on a departure shows its line's way.** The stop's card then lists the run's stops
  from this one on, each with its time (a delay in red beside the timetable's), the ones
  before behind a line of their own, and the map shows the way in the line's colour, all of
  what lies ahead in sight and what lies behind in grey. A tap on one of its stops opens that
  stop's departures; back leads to the list and to where the map was. One request a tap
  (MOTIS's `trip`), and one for "Refresh", which brings the live times (`LineWay.kt`). A line
  that comes by twice is cut where the timetable's time says. Four cases in `DeparturesTest`,
  `maps-line-way*` screenshots; the stop was found in the run for fifteen lines of the real
  server (Vienna, Berlin, London, 24 December). Left: the look at it on the S24.
- **Maps can be used without seeing it.** For a screen reader the map was one picture. Now the
  stops on it are buttons, the nearest to its middle first, which open their card; the card,
  the way of a line, how many places or routes were found and what went wrong say so when they
  come. A route in the list is read with its lines, its changes and how late it is, a stop's
  row as one sentence ("08:52, 3 min late, Element Avenue 1, platform 1") instead of four, a
  line as "Tram 1" instead of "1", and an opened notice to its end, which was not read at all.
  The words are in `Spoken.kt`. Three cases in `DeparturesTest`, more in `RoutesTest`. Left:
  going through it with TalkBack on a phone; the search bar is read after the map's buttons
  and a card, since that is the order they lie over one another.
- **A route saved for offline is there without a connection.** The button beside "Start" kept
  the map along a route, but not the route: after a restart its lines, times and platforms were
  gone, unless it was being travelled. Now it keeps both, or the route alone where the map's
  server does not allow a download. The saved routes are offered under an empty field and where
  a search got no answer, with a cross that can be undone. One that is opened shows the times it
  was saved with and says so, and the server is asked once how it runs now: with an answer the
  times are live ones and are kept, without one there is "Try again". A connection that has run
  leads to new ones, a walk starts when it is opened. The ten newest are kept, in the app's
  settings (`SavedRoutes`), their ways to two metres. Four cases in `RoutesTest`, screenshots
  `maps-saved-routes` and `maps-saved-offline-dark`. Left: saving an
  area without a route.
- **A route calls its trains what the platform's signs say.** The ICE 276 from Frankfurt to
  Berlin was a "12" in a route and every night train an "NJ": the timetable's name for the
  route, not the train. Routes take MOTIS's name for display now, as the departures did, and a
  British operator's internal code ("GN004500") is no name at all. A case in `RoutesTest`.
- **A route's stops show what leaves them.** A tap on a stop in a route's details, one between
  two others included, opens its departures from the time the route is there: what else goes
  from a change, or after a line that was missed. The arrow and back return to the route as it
  was, without asking for it again. Not during a journey, whose map follows the phone. A case
  in `RoutesTest`, screenshot `maps-route-stop`.
- **A train is listed once.** One that crosses a border is in the timetables of each country it
  runs through, and Transitous reads them all: Vienna's main station listed the REX 2540 to
  Bratislava as the Slovak "RRR 2540" as well, Salzburg the EN 414 three times. Rows with the
  same planned minute and the same number of the railway are one now (`SameTrain.kt`); the one
  that knows whether the train is late stays, with the name people look for. Found on an
  Android 11 emulator with the real server. A case in `DeparturesTest`.
- **A saved route knows its map again.** Opened later, a route saved with its map offered to
  save it once more: its kept way has fewer points, so that a tile or two at the edge were
  counted as missing. The tiles are reckoned from the thinned way both times. A case in
  `VectorMapTest`.
- **A place that is the other end already changes sides.** "Your location" could be the start
  and the destination at once, for a walk of one minute to where one stands. Whoever chooses it
  as the destination gets the way back now. A case in `RoutesTest`.
- **A route does not wait for a place that is refused.** Whoever closed the question about the
  location read "Waiting for the phone to say where it is" for ever. The list of routes says now
  that the app may not see it, with a button that asks again (and leads to the settings once it
  is refused for good); another time or way to travel does not. A phone that says nothing for a
  quarter of a minute, its location switched off for example, is told so. Found in v14's test
  on the S24. A case in `RoutesTest`.
- **Home, work and other places can be saved.** Only the last eight places were kept, so the way
  home had to be typed again once other searches had pushed it out. The star on a place's card
  saves it as home, as work or by a name of its own, a point pressed on the map too. The saved
  places come first wherever one is chosen, in the search and for both ends of a route, and are
  found by the name they were given and by their own; the way home is "Directions" and one tap.
  A new home leaves the old one among the others. On the map each has its sign, from a town's
  size on, and a tap on it opens its card. They are in the app's settings
  (`SavedPlaces`) and are sent to nobody until a route is asked for. Four cases in `MapsTest`,
  one in `RoutesTest`, screenshots `maps-saved-places`, `maps-saved-on-map`,
  `maps-save-place-dark` and `maps-route-saved-places`. Left: the look at it on the S24.
- **A map opened again keeps its names.** The tiles' pictures outlive the map's screen in the
  app's cache of images; the names, which lie over them, belonged to the screen. Closed and
  opened again in the same process, as the launcher's is, the map stood there without a name
  and without a stop to tap on, until it was moved to tiles not seen yet. The names and the
  server's credit are now kept beside the pictures (`TileNames`). A case in `DeparturesTest`.
- **Back closes what lies over the map.** The system's back left the app with a route open: a
  `navHost` asks its `back` only while a screen lies below the one shown, and the map is the
  first (FEEDBACK 235). The map has its own `onBack` now, while a journey, the directions, the
  search or a place's card is open. And a point held on the map while a word is being typed
  ends the typing first, so that the suggestions no longer come back over the route. Found in
  the test of sprint 5 on the S24; two cases in `RoutesTest` press the window's back and hold a
  finger, where the tests before called the model.
- **A journey says where one is, and back leads to the routes** (from EST's notes, 23 December).
  The bar along the bottom of a journey is a sheet now: under the arrival it marks the
  traveller's place on the route ("At Town Hall", "Between Town Hall and Harbour", "180 m from
  Town Hall"; by the timetable while the phone says nothing) and lists the steps still ahead with
  platforms, delays and the stops of the line one is on. What lies behind is folded away. A drag
  or a tap on the map lowers it to its header. Back during a journey goes to the list of routes
  instead of the route's details, asked for anew when it is older than five minutes, and the
  journey left stays on top of the list with "Go on". Four cases in `MapsJourneyTest`,
  `maps-journey*` screenshots. Left: the look at it on the S24.
- **The phone's dot glides** (from EST's notes, 23 December). The phone says where it is every
  two seconds; the dot goes from one place to the next in that time at an even pace, and the map
  that follows it goes along, instead of hopping. It takes no step smaller than half a pixel, so
  that a walker costs three or four frames a second and not thirty; whoever asked for less motion
  sees none, and a place outside the map or after a while away is jumped to. The journey reckons
  with the phone's last word, not with the dot. What moves (the camera, the dot, the way the phone
  points) is kept apart from `MapsModel` now: before, every step of a drag and every word of the
  compass rendered the search and the buttons over the map as well (FEEDBACK 236). Two cases in
  `MapsTest`. Left: the look at it, and its battery use on a tram, on the S24.
- **Disruptions, and another way** (from EST's notes, 23 December). What the operators say about a
  line (`alerts` in MOTIS's answers) stands with its ride in the list, the route's details and the
  journey: works, strikes, a line that does not run in full view, what is only about the stops (a
  lift out of order) behind one line. A journey says when a line ahead is cancelled, when a change
  cannot be made any more or a later run took its place, and when a line has left before one was
  at its stop; "Find another way" asks for routes from where the phone is, or aboard from the next
  stop at the time it gets there. When the connection is missing from the server's answer, its
  lines are asked for one by one (`trip`), at most as often as before. How much there is depends
  on the operators: seen on 23 December, notices in Paris, Helsinki and the Netherlands, live
  times and cancellations in Graz, none of either for Vienna's underground. Six cases in
  `MapsJourneyTest`, a recorded answer from Paris in `RoutesTest`, `maps-notices*` and
  `maps-trouble*` screenshots. Left: a real cancellation seen on the way.
- **A journey goes on without the app** (from EST's notes, 23 December). With another app on
  screen, or the screen off, a notification says what to do now ("Tram 1 towards Harbour, leaves
  08:52 +3 from Town Hall", "Get off at Harbour, 2 stops left"), opens Maps with a tap and ends
  the journey with "End"; its few letters ("08:52", "2 stops") stand beside the clock, in kpui's
  own status bar (LAUNCHER-ROADMAP.md, H17) and, where Android 16 grants it, in the phone's.
  What goes wrong while nobody looks is a notification of its own that may be heard. On Android
  a foreground service holds it (`JourneyKeeper`), and the model outlives its activity
  (`MapsHolder`). For the battery, the phone is asked for its place every five seconds on foot and
  near a stop that matters, every thirty on a long ride and there without GPS; the map, the
  compass and the gliding dot rest, and at the destination all of it does. There is no wake lock:
  a phone that finds no place at all may sleep until the next one, and its words wait with it.
  Without the leave to show notifications a journey rests while the app is away, as before. Four
  cases in `MapsJourneyTest`, one in `StatusBarTest`; tried on an Android 16 emulator with a
  made-up ride: screen off, the app swiped away, a missed tram, "End", and the arrival, after
  which nothing asks for the place any more. On the S24 (23 December) a
  journey ran on behind another app and with the screen off, for 0.1 s of CPU in two minutes at
  rest. Its status bar shows the notification's icon and not the letters, until "Live
  notifications for all apps" is on in the developer options: Samsung else promotes only the
  notifications of the apps on a list of its own. With the switch on, "21:19" stands beside the
  clock there. An undocumented extra is said to get round the list; it is not used, since any
  update may end it. A journey nobody ended is let go once its arrival is as long past as the
  route takes (15 to 60 minutes) and the phone has come no closer since; else it would ask for
  the place until the battery is empty. Left: a real ride on the S24, with its battery use; the
  letters in kpui's own bar there.
- **Time to get off.** Once the stop before the exit is behind and the exit near (700 metres, or two
  minutes by the timetable), the journey's card says "Get off at the next stop" and the phone
  buzzes twice; with another app on screen or the screen off it is a notification of its own,
  felt and not heard unless the user gives its channel a sound. The phone's place decides where
  it is fresh, so that a late tram whose operator says nothing is not left too early; underground,
  where no place comes and the phone may sleep, an alarm at the timetable's time wakes it
  (`MapsPlatform.wakeAt`). Three cases in `MapsJourneyTest`. Left: whether 700 metres and two
  minutes are right on a tram, an underground and a train, on the S24.
- **Notices at a stop.** The card of a stop says what the operators say about its lines at the time
  they leave, behind one line above the departures ("2 notices about 7, 1"), for a big station has
  a dozen: works and strikes first, then what is only about the stop, each once with the badges
  of the lines it is about. They come with the departures; nothing more is asked. Two cases in
  `DeparturesTest`, one of them with Helsinki's answer as recorded, `maps-stop-notices*` screenshots.
- **Marks for stations and stops.** Where the map had a dot there is a badge with the front of what
  stops there: a train, an underground train on a round one, a tram with its bow, a bus, each in
  the colour its lines have in the routes (`StopMark.kt`, quads only, so that dozens of them cost
  little while the map moves). A mark has its own room, no name runs into it, and it stands
  upright on a turned map. Among the last places a tapped one says "Underground station" or "Tram
  stop", and the lines' badges in routes, journeys and departures have an icon per kind too, where
  all were a train. Looked at with the real tiles of Vienna, Berlin and London; cases in
  `VectorMapTest` and `DeparturesTest`, `maps-stations*` screenshots. A stop whose
  name finds no room shows its mark alone, once every name has its place, and says its name when
  tapped. Ferries' piers have a mark too, a ship; looked at in Venice, Istanbul, Hamburg, Sydney
  and on Vienna's canal. Trains and an underground under one name (Berlin's Alexanderplatz)
  share it, each with its mark, where there is room for the second one; close in, each stands
  where it is.
- **Places while they are typed** (EST: "it should filter and search at once"). The search and
  both ends of a route show places from the third letter on, without Enter (`PlaceFinder`). Last
  places that fit show with the key, and what was found is sifted with each further one;
  `PlaceSuggestions` is asked once the typing pauses for 300 ms. Nominatim's policy forbids
  search as you type, and Photon's public server is meant for "very occasional searches", so the
  suggestions come from the MOTIS server that finds the routes, whose `geocode` is made for it:
  one request a second at most, 32 answers kept, a minute's silence after a refusal, the place on
  the map sent to a kilometre. It knows stops, towns, addresses and named places. Enter still asks
  Nominatim, which finds more. A switch in the settings turns the suggestions off; they are off by
  themselves with a search server of one's own. Against the real server (24 December) the places
  stood there 0.4 to 0.8 s after the last key, one request for a word typed without a pause.
  Left: a phone's keyboard, and the battery.
- **What a hit is, and how far.** Under one name the search finds a station, a square and a car
  park. A stop now has the map's mark for what stops there, a train's before the underground's, a
  tram's and a bus's, with the others small beside where it is (`PlaceRow.kt`, the same rows under
  the map's field and a route's). Once the phone's place is known, each row ends in how far the
  place is as the crow flies, but not from within a town that was found. A screen reader hears all
  of it; before, it heard the name alone. Nominatim does not say whether a "station" is one of
  trains or of the underground: such a row has a plain sign. Left: the look at it on the S24.

### W9 · Settings (maybe)

- Not a replacement for Android's settings, which an app cannot be: a page with the settings
  people change most (Wi-Fi, Bluetooth, brightness, sound, dark mode, apps' defaults), each
  shown with its state where Android lets an app read it and opening the system's page
  (`Settings.ACTION_*`, `Settings.Panel`) to change it. Also the place for the kpui apps' own
  settings (U2) and roles (U1), in one list.
- **Built; on the S24 its pages were read on 23 December and its switches worked on 24 December
  2026 ([SETTINGS-ROADMAP.md](SETTINGS-ROADMAP.md)).** `settings/` in `examples/apps`: `PhoneSettings` is
  what the platform fills (`state()`, read again each time the app comes to the front, and
  `open(setting)`), `PhoneState` what an app may read, every value optional, so a phone that
  lacks or refuses one shows the row without a state and never a guess. Twenty-one settings
  under four headings (connections, sound and display, phone, apps), a search over their
  names and what else people call them ("wlan", "gps"), and a note with a way to all
  settings when the phone has no such page. The roles (home screen, messages, phone) show
  who holds them through `RoleModel`: a tap asks in the system's dialog, or shows the default
  apps once kpui holds the role. The apps' own switches (the calculator's degrees and
  scientific keys, the camera's grid, sound and QR codes, the files' hidden files, the notes'
  reading) are written into the stores the apps read; the test starts each app's model on the
  store to see that the keys still agree. On Android `SettingsActivity` ("kpui Settings")
  with `AndroidPhoneSettings`: public API only, `ACCESS_WIFI_STATE` and
  `ACCESS_NETWORK_STATE` as the two new permissions (neither asks), a `Settings.Panel` over
  the app where Android 10 has one (Wi-Fi, internet, NFC, volume) and the page otherwise.
  `runSettings` on the desktop with a made-up phone; eleven cases in `PhoneSettingsTest`, four
  screenshots. Left: the check on the S24 (which pages One UI answers, above all Do not
  disturb and Dark mode, whose actions have no public name), brightness and volume as
  numbers one can trust (Android gives the brightness in a unit of its own).
- **Switches take effect at once.** An open app takes over a switch changed here without a
  restart: the apps' switches are `saved` properties, which follow their store since
  `SettingsStore.observe` (FEEDBACK.md, apps 122), and the camera's QR scanning observes its key
  to start or stop the hardware. The other way too: the camera's own buttons show here while
  both are open. `openAppsTakeASwitchOverAtOnce` in `PhoneSettingsTest`.
- **Changing settings in kpui instead of Samsung's app** (the maintainer's wish of
  2026-12-20): [SETTINGS-ROADMAP.md](SETTINGS-ROADMAP.md) sorts each page that jumps today by
  what kpui needs to change it itself (public API, an access granted once, an unlock from a
  computer, system apps only) and plans the steps SE0 to SE6.
- **Pages of kpui's own** (2026-12-21, SE1 to SE4 of that roadmap): volume, sound, Bluetooth,
  location, Do not disturb, brightness, battery, storage, language, date and time and about
  phone open a page in kpui that changes what Android lets an app change, after the grant it
  needs ("Modify system settings", Do not disturb access, or `WRITE_SECURE_SETTINGS` from a
  computer); the rest keep opening the system's page, which an arrow on the row announces.
- **Lists of kpui's own** (2026-12-21, the rest of SE2): the Wi-Fi networks around, the paired
  Bluetooth devices and a search for new ones, the kpui apps' kinds of notification, the
  permissions kpui holds (asked for or given back there) and all apps with a page each
  (open, uninstall, Android's page). The system's dark mode stays a jump: Android applies it
  only for a shell (SE5).
- **Usage access** (2026-12-21, SE3): once granted on Android's page, all apps can be ordered by
  size or screen time, each app's page shows its app, data and cache and its screen time, and
  the storage page its biggest apps.
- **Sounds, storage and font size** (2026-12-22, SE2/SE3): the ringtone, notification and alarm
  sounds chosen from the phone's lists with a preview, the storage's parts by kind, and the
  font size, all in kpui.
- **Data, battery, network and caches** (2026-12-22, SE2/SE3): each app's mobile data and Wi-Fi
  in the last 30 days, the apps that used the most mobile data, the apps longest on the screen
  on the battery page, the details of the Wi-Fi network the phone is on, and Android's dialog
  that empties the apps' caches in shared storage.
- **Do not disturb schedules** (2026-12-23, SE3): kpui's own quiet times with days, start and end
  on a dial and what they let through, kept as Android's automatic rules and switched by kpui
  at their times.
- **What stays Android's** (2026-12-23, SE6): rows for SIM cards, accessibility, the software
  update, the lock screen and biometrics, privacy and accounts, each opening its own page in
  Android's settings, and Do not disturb access on kpui's own page.
- **Shizuku** (2026-12-23, SE5): where it is installed, Wi-Fi, mobile data, airplane mode, NFC and
  dark mode are switched in kpui, Bluetooth also turns off there, and location, power saving
  and the automatic time are unlocked without a computer.

### W10 · Keyboard

Added on 2026-12-12 at the maintainer's wish: the soft keyboard itself drawn with kpui, so that
the last piece of the phone that every app shows is kpui as well. ROADMAP.md's X2 lists it
among what replaces Samsung's apps; this builds it.

- An input method (`KeyboardService` in `examples/android`, model and views in
  `examples/apps/keyboard/`, so the layout, the dictionary and the suggestions run and are tested
  on the desktop too): German QWERTZ with ä, ö, ü and a number row, English QWERTY, a layer of
  symbols and one of numbers, shift and caps lock, accents and `ß`, `€` on a long press (I4), a
  backspace that repeats and deletes whole words when held, and a slide on the space bar that
  moves the caret.
- It follows what the field asks for (`EditorInfo`): numbers, a phone number, an e-mail address
  or a URL get their own layout, the action key says Send, Search, Next or Done
  (`imeOptions`), capitals at a sentence's start come from `getCursorCapsMode`, and a password
  field gets no suggestions and learns nothing, nor does a field that says
  `IME_FLAG_NO_PERSONALIZED_LEARNING`.
- Typing goes through the `InputConnection` as Samsung's keyboard does it to kpui's fields
  today (M7 part 2, seen from the other side): the word being typed is composed
  (`setComposingText`), a space or a suggestion commits it, and a correction recomposes the
  word before the caret (`setComposingRegion`). So suggestions and autocorrection work in every
  app, kpui's and others'.
- Suggestions and autocorrection from word lists per language under an open licence (the PR
  names them, for example the dictionaries of AOSP's LatinIME or Hunspell's), corrections by
  the keys' neighbourhood on the layout, and words the user types often learned on the phone
  only. In kpui's editor (EM1), which says `TextKind.Code`, it shows a row of Tab, Esc, Ctrl,
  arrows and brackets and corrects nothing.
- Privacy as a rule, not a setting: the keyboard asks for no network permission at all (its
  manifest has no `INTERNET`), so nothing typed can leave the phone, and it writes nothing
  typed to the log.
- The look is kpui's (light and dark from the system, the drop corners), with a key preview
  above the finger, haptics on each key (K4), a height that can be changed, and the layout
  switched by a key or a swipe on the space bar.
- Later, maybe: swipe typing (a path over the keys becomes a word; the hardest part, after
  everything above is used daily), emoji with search, a clipboard row, and voice input handed
  to Android's `SpeechRecognizer`.
- Checked on the S24: typing in kpui's Messages, Notes and editor and in other apps, a password
  field, a URL bar, numbers, and the lock screen's PIN field (which uses the chosen keyboard).
  The maintainer turns the keyboard on in Android's settings and switches to it; Samsung's
  keyboard stays installed and on, so that a broken build never leaves the phone without one.
  Touch-to-commit and the keyboard's memory are measured beside Samsung's.
- **Started** (2026-12-21, on K15). `examples/apps/keyboard/`: `KeyboardModel` (what each key
  does as a finger goes down, moves and lifts, by pointer, so two thumbs overlap), `Layouts.kt`
  (German QWERTZ with ä, ö, ü and a number row, English QWERTY, two layers of symbols, a number
  pad and a phone pad; the comma becomes `@` in an e-mail field and `/` in a URL),
  `KeyboardView` (the keys with drop corners, light and dark from the system, a preview above
  each held letter, a long press's alternates in a row above the key with the hinted one
  chosen first) and `TextTarget`, which Android's `InputConnection` and the tests' `FakeField`
  implement. Letters are written as the finger comes down and composed into the word being
  typed; a space or a sign keeps it. Shift once, locked by a double tap; a capital at a
  sentence's start from the field (`getCursorCapsMode`); the backspace repeats after 400 ms
  and deletes whole words after fifteen; a slide along the space bar moves the caret and types
  no space; the globe key switches the language, which is kept. `KeyboardService` in
  `examples/android` describes the field from its `EditorInfo` (numbers, phone, e-mail, URL,
  password, the action key, capitals, `IME_FLAG_NO_PERSONALIZED_LEARNING`), ticks with
  `KEYBOARD_TAP` and logs, when asked, how long a key took to the field, never the key.
  `KeyboardTest` (13 tests, the model and the keys in a window, with two thumbs and a long
  press). Checked on the emulator in kpui's Settings and Android's own: typing, the umlauts,
  symbols, the action key, the previews; 0 to 2 ms from a key's press to the field. Not yet:
  suggestions and autocorrection (the word lists, the strip above the keys), the editor's row
  for code, the height setting's screen, emoji, and the S24 (after the sprint's merge).
- **Suggestions and corrections** (2026-12-21, on the first version). `Suggestions.kt`:
  `WordList` (the 50,000 most frequent words of AOSP LatinIME's German and English lists,
  Apache 2.0, made into `examples/android/src/main/assets/keyboard/` by
  `scripts/keyboard_words.py` without the words LatinIME marks offensive; completions by
  prefix, corrections by first letter and length), `KeyNeighbours` (a weighted edit distance:
  a neighbouring key 0.45, an umlaut without its dots 0.2, two letters swapped 0.6, a letter
  more or less 0.8) and `LearnedWords` (words the list lacks, offered once typed twice, kept
  in the keyboard's settings on the phone, never from a password field or one that sets
  `IME_FLAG_NO_PERSONALIZED_LEARNING`). A strip above the keys offers three words, the best
  in the middle; a space puts a correction in place of a mistyped word, and a backspace right
  after takes it back and learns the typed word. Only in text fields that allow suggestions:
  not in addresses, passwords, names or filters. The list loads away from the UI thread the
  first time a field is typed in (480 ms on the emulator), and the keyboard's process then
  holds 49 MB instead of 44. `KeyboardTest` has eight tests more, one of them on the real
  German list (`mussen` → `müssen`, `nivht` → `nicht`). Checked on the emulator in kpui's
  and Android's settings: `hsus` becomes `Haus`, as with Gboard. Not yet: the next word
  after a space, a screen to forget learned words, the editor's words.
- **From the first test on the S24** (2026-12-21): the space bar's slide was too eager; it
  now starts after 28 px along the bar (not 16), moves the caret every 14 px, and not when the
  thumb goes up more than along. A word of three letters is corrected for one slip only (on
  the emulator `hsu` became `neu`). Done not closing the keyboard was kpui's field, fixed
  apart in `fix/android-done-hides-keyboard`.
- **The space bar's languages and what was checked** (2026-12-21, sprint 3). A slide along
  the bar moves the caret, so no swipe on it can switch the language too: held still for
  350 ms the bar offers the languages in a row above it, the one in use chosen, and the finger
  slides to another and lifts (as Gboard's long press on the bar). The globe key still
  switches with a tap. A slide now also ends the word's suggestions, and where a finger lifts
  counts as its last move. The action key sends `performEditorAction` with the field's own
  action, so Done closes the keyboard in other apps' fields as their `TextView` does it, and in
  kpui's since `fix/android-done-hides-keyboard`. The word lists add 560 KB to the APK (1.3 MB
  unpacked); the README and `assets/keyboard/NOTICE.txt` name LatinIME and its licence.
  `KeyboardTest` has 24 tests. **Open** (met since, see below): the rule "no `INTERNET` in its manifest" is not met:
  the keyboard is a service of the one test APK, which asks for `INTERNET` for the apps that
  go online (the weather among them), and a permission belongs to the whole package, not to
  the `:keyboard` process. The keyboard's process opens no connection itself; the rule holds once
  it is a package of its own (with R4 of UPDATES-ROADMAP.md, or before it as a small APK of its
  own if the maintainer wants that sooner).
- **Next words, the editor's row and the settings** (2026-12-21, sprint 3). After a space the
  strip offers the words the user typed after the word before (`NextWords`, up to 1,000 pairs
  in the keyboard's settings, learned only where words are learned; LatinIME's word lists have
  no pairs, so none come with the keyboard). A short word is corrected only close by (three
  letters for one cheap slip, four for one slip, longer words as before), the first
  candidate within that reach wins rather than the most frequent, and an abbreviation in
  capitals is never a correction; `EverydayWords` adds what the top 50,000 lack (`WiFi`,
  `WhatsApp`, `Emoji`, `WLAN`, `Akku`, `login` ...), so `wifu` becomes `WiFi`, not `with`. In
  kpui's editor (`TextKind.Code`, which the service reads as multi-line web text without
  auto-correct) the strip makes room for Esc, Tab, Ctrl, the four arrows (repeating when held)
  and `(){}[]`, sent as key events (Ctrl with a letter as `META_CTRL_ON`), and nothing is
  corrected. The globe held, the input method's settings link and kpui Settings > Keyboard
  open `KeyboardSettingsView`: the keys' height (40 to 64) with a preview of the keys, and the
  learned words, each forgotten with one tap or all at once after a confirmation. The settings
  activity runs in `:keyboard` beside the service and shares its model, so neither overwrites
  the other's words; there kpui's preferences need `Kpui.settingsHost` set by hand
  (FEEDBACK 171). `KeyboardTest` has 29 tests. Checked on the emulator: `see you` offered
  after `see`, the settings from the globe, a lower keyboard after the slider, forgetting one
  word and all, kept after the app was stopped, and the code row in the editor (arrows,
  brackets, Tab). The editor shows its own row of the same keys above any keyboard; with
  kpui's both are there, which the editor could skip once it knows the keyboard has one.
- **An app of its own, without any permission** (2026-12-21, sprint 3; the maintainer chose it
  so that nothing typed can ever reach the network). The model, keys, word lists and settings
  moved from `examples/apps/keyboard/` into the module `examples/keyboard` (package
  `dev.kpui.examples.keyboard`, only kpui-components below it; the few pieces of the apps' look
  it uses are copied in `Look.kt`), and the service, its settings activity, the word lists and
  their `NOTICE.txt` into the app `examples/keyboard-android`, id `dev.kpui.keyboard` after R1 of
  UPDATES-ROADMAP.md, with the same development key and versionCode rule as the gallery APK
  (`gradle/android-dev-app.gradle.kts`, shared by both). Its manifest asks for nothing, and
  `checkDebugPermissions` / `checkReleasePermissions` read the merged manifest that goes into
  the APK and fail the build on any `uses-permission`, so a library cannot bring INTERNET in
  unnoticed (`verify` runs both; `aapt2 dump permissions` on the built APKs lists none). The
  gallery APK no longer has a keyboard; kpui Settings > Keyboard opens the keyboard app's
  settings, or Android's list of keyboards where it is not installed. The service and its
  settings now share the package's main process, so kpui's preferences work without the
  workaround of FEEDBACK 171. The release APK is 2.2 MB (debug 3.0 MB); the gallery APK lost
  0.36 MB. Following R4, the released keyboard starts empty: the learned words and the height
  kept in the development APK do not move over (a day of testing on the S24), and the keyboard
  has to be turned on again in Android's settings once. Checked on the emulator: install, turn
  on, `hsus` becoming `Haus`, the globe held opening the settings, and kpui Settings' row
  opening them across the packages.
- **What typing a message needs** (2026-12-22, sprint 4, on `fix/keyboard-fast-typing`). A
  second space within 1.1 s of a word's makes a point of the two, and a backspace right after
  gives the two spaces back; the space the keyboard writes after a picked suggestion goes behind
  a `.,!?:;` typed next (`Haus. `, not `Haus .`), a space bar after that adds no second one, and
  a space after a picked word makes the point. In the symbols a space or the action key after a
  sign brings the letters back, and the symbols' key held while another thumb types a sign is a
  shift for it. An apostrophe typed in a word stays in it, one left out is put in (`dont` →
  `don't`, `im` → `I'm` rather than `in`, `gehts` → `geht's`; a known word only where the other
  is far more usual, `cant` but not `its` or `ill`), and a quote's end is never corrected away.
  A word typed small that the list has only with a capital gets it (`haus` → `Haus`, `berlin`,
  the English `i`; not an abbreviation of two letters, and not `essen` or `frage`, which are
  verbs too); a backspace takes that back as any correction and the word is kept small from
  then on. LatinIME's German list reads like an encyclopedia and lacked `hallo`, `danke`,
  `Abend`, `Mama` and most verbs as `ich` and `du` say them, so a message's words were
  corrected into others: `EverydayWords` has some 330 of them now, written for the keyboard.
  The backspace deletes a character as a reader counts it (`Graphemes`), so an emoji of
  several code points goes whole. The settings have a part "Typing": corrections by
  themselves (off, they are only offered), the point after two spaces, the row of digits
  (without it the first row's keys have their digit on a long press, hinted in the corner),
  and the keys' tick. `KeyboardTest` has eight tests more, one on the real German list with a
  message; `KeyboardPicturesTest` draws the keys and the settings into `build/keyboard/`. Not
  checked on a phone or an emulator: built where there is neither.
- **Emoji** (2026-12-22, sprint 4, on the above; the first of "Later, maybe"). A key beside
  the globe, in fields of text only, shows the emoji in the letters' place and exactly as tall:
  tabs for those used last and Unicode's nine groups, the part shown as a grid of eight in a
  row that scrolls (`uniformList`, so of the 390 people only the rows in view are built; a tap
  writes, a drag scrolls), and below it one row of keys: back to the letters, the search, the
  space, the backspace and the action key. The search brings the letters up; they write into
  a row above the keys, not into the field, and the row shows what was found beside it, by a
  word's start in the names and search words of Unicode CLDR in English and German at once
  (`herz`, `pizza`, `daumen hoch`), a name that starts so first; a tap writes one and the
  search stays, the action key, the arrow or a backspace with nothing left end it. A long
  press on a hand or a person offers the five skin tones above it, and the one chosen is kept
  for that emoji. The 40 used last and the tones are kept in the keyboard's settings, not
  from a field that asks for privacy, and "Forget all" forgets them too. `emoji.txt` (1,923
  emoji, 74 KB in the APK, which is 2.3 MB now) is made by `scripts/keyboard_emoji.py` from
  emojibase-data (MIT; Unicode's order, groups and names), named in `NOTICE.txt`; the service
  loads it away from the UI thread when the emoji are first opened and keeps only what the
  phone's font can draw (`Paint.hasGlyph`), so a newer emoji is no empty box. `EmojiTest`
  (eight tests: the list and its search, the field, the search's letters, the window, the
  tones, the scrolling, the real list with every emoji in every tone being one character to
  the backspace) and seven pictures more. Not checked on a phone or an emulator. Left of
  "Later, maybe": a clipboard row, voice input, swipe typing; and for the emoji the pairs of
  people that take two tones.
- **The space bar moves the caret both ways** (2026-12-22, sprint 4, on the above; asked for
  by the maintainer). Held for 350 ms, or slid along as before, the space bar is a touchpad
  for the caret: 14 px of the finger's way are a character, 26 px a line up or down, from
  where the finger is when it begins, and the finger may leave the bar and the keyboard's
  window. A sweep that leans less than about 35 degrees counts for its direction only, so a
  thumb's arc along the bar changes no line. A finger that rests within 10 px of the window's
  left, right or lower edge keeps the caret going (a character every 60 ms, a line every
  180 ms): the bar is at the lower edge, and there is little room below it. The other keys
  fade to 30 % and the bar shows four arrows meanwhile; a key under another finger ends it and
  types at the caret, so a thumb that slides while typing fast costs no letter. The word being
  typed is kept as it begins, and the suggestions and the capital are worked out once, as the
  finger lifts, not for every step the field reports. Lines are arrow keys up and down
  (`TextTarget.moveCaretLines`), which the service sends only where there is text before or
  after the caret: at a field's start or end the app would move its focus with them, and the
  same check now keeps a slide to the left from leaving the field. Every step ticks lightly
  (`TEXT_HANDLE_MOVE`), under the switch for the keys' ticks. The languages the held bar
  offered before are the globe's alone now (a tap switches). `KeyboardTest`: five tests for
  it (both directions, the lean, the edges, another key, the window); pictures `caret-light`
  and `caret-dark`. Not checked on a phone: how arrow keys up and down behave in other apps'
  fields (a web page, Compose), and whether the lower edge is reached with gesture navigation.
- **How typing feels** (2026-12-22, sprint 4, on the above; asked for by the maintainer). What
  stood between a finger and its key, measured on the desktop with the real German list (136
  keys of a message typed six times through a window, the last four counted), before and after:
  - *The app was asked on the keys' path.* A space asked the field four times (the text before
    the caret three times, the capital once), a sign as often, a backspace twice: 553 questions
    for 816 keys, each answered when the other app's UI thread gets to it, which is behind the
    frame it draws for the letter just written. The keyboard now keeps what is before the
    caret itself (`RememberedField`: it follows its own edits and asks again only after the
    caret was moved by the app or an arrow key, or after two seconds without a key), works out
    where a capital belongs from that by the rules of `TextUtils.getCapsMode` (which is what
    fields answer `getCursorCapsMode` with), and the service knows from the field's reports
    whether there is a selection for a backspace: **one** question for the 816 keys.
  - *The list was searched under the finger.* The words for a long word took up to 10 ms
    within the key's handler (p50 0.35 ms, p90 1.7 ms, p99 5.5 ms). They are worked out 30 ms
    after the last key now, when its frame is out, keys that follow closely together; a
    space that needs the correction before that works it out itself. The handler: p50 0.08 ms,
    p90 0.14 ms, p99 0.3 to 0.5 ms. `KeyboardModel.suggestions` is always current,
    `suggestionsShown` is what the strip shows.
  - *Every key rendered every key.* A finger down or up rendered the whole keyboard, because a
    view depends on the entities it read, not on single properties, and `held` was the
    model's. What changes with a key is kept in entities of its own now, and what shows of a
    press (the cap darker, the preview, the alternates) and the strip of words are views of
    their own above the keys: a letter renders one or two small views and none of the fifty
    keys. The window's share of a frame: 0.28 ms to 0.14 ms at p50, 0.57 to 0.36 at p90.
  - *A quick tap showed nothing.* Down and up within a frame or two left no picture. A key
    shows as pressed for 70 ms after its finger lifted, every key darkens under the finger
    (the action key did not), and the preview says the letter as it was typed (it showed the
    small letter for a capital, the shift being used up by then).
  `KeyboardTest` has five tests more (the words after the key's frame, one question for a run
  of keys, the capital's rules, the kept text against the field through 8,000 random edits,
  what a press renders); pictures `pressed-light` and `pressed-dark`. The numbers are a
  desktop JVM's, with a field that answers at once: a phone is slower throughout and its apps
  answer later, so the gain there should be larger, and is **not measured** (`adb shell
  setprop log.tag.KpuiKeyboard DEBUG` logs key to field). Not done: haptics of its own
  strength (the system's `KEYBOARD_TAP` is used), a key's sound, and weighing a correction by
  where in its cell the finger landed.
- **Typing fast** (2026-12-22, sprint 4; letters went missing on the S24 at speed). Three
  things that lose or misplace letters at speed, found in the model and the keys on the desktop;
  whether they are all of it, the phone has to show. The gaps between the caps were 22% of
  the keys' area, and a thumb that landed in one typed nothing: a key is now a cell that reaches
  to its neighbours' cells, with the cap drawn inside it where it stood. A space bar writes its
  space as the thumb lifts (it may be slid along or held), so with two thumbs overlapping the
  next letter came first ("ab " for "a b"): another finger coming down now makes a held space
  bar or action key do at once what it does on lifting. And a field's report of its caret after
  the space arrived when the next word's first letter was already composed, looked like a caret
  moved away, and ended the word after one letter, so that the rest was corrected as a word of
  its own: `OwnEdits` keeps where each of the keyboard's edits leaves the caret and knows their
  reports, however late (apps that answer with their next frame, as kpui's do, were hit most).
  `KeyboardTest` and `OwnEditsTest` (11 new tests; a field that reports late). Not yet checked
  on a phone or an emulator, and the time from a key to the field was not measured again.
- **Typing fast, on an emulator** (2026-12-22, sprint 4; the measurement to the entry above).
  `examples/keyboard-check` is a small app with a plain Android field, a field of kpui's and an
  instrumentation that injects touches as a touch screen's, each finger with its own pointer
  id, and `examples/keyboard-android/scripts/typing_check.py` types 377 characters of common
  German words with it at six speeds (from 150 ms a key with the fingers apart to 30 ms with
  two overlapping), in the keys' middle and scattered over each key's cell as a thumb scatters
  (9 dp), and compares the field. On main, release build: 11 of 377 touches (2.9 %) landed in a
  gap and their letters were lost at every speed; with two fingers overlapping every space
  stood behind the letter after it (63 to 67 of 68); in a field that corrects, typing at 60 ms
  a key without any overlap changed 11 letters (`telEgon`, `sTaft`, `fintern`), the halves of
  words the late reports had cut being corrected apart, and the halves were learned as words
  (`dasi`, `astaturw` in the settings' list: forget them once after this). With the fix above:
  nothing lost, swapped or changed in any of the 24 runs, nor in a message field (capitals,
  corrections asked for), a password field or kpui's own field, so the service's use of
  `OwnEdits` works where it runs. Three things neither the model's tests nor the first runs
  had caught were added: a key still held does nothing to what is typed after it (a thumb
  resting on a letter brought its alternates up and lifting wrote `aä` for `ab`; shift twice
  within 300 ms locked the capitals with a letter between); a word begun right after Enter is
  not ended by Enter's late report (2 of 377 characters wrong at 60 and at 30 ms a key with
  Enter after every third word, none since), and a field more than 16 edits or two seconds
  behind is still followed; and a key asks the field for its text once, not three times
  (`RememberedField`; the keyboard's own log has a space in the field 7 ms sooner). From the touch to
  the field a letter took 10 ms in the median and 17 ms at the 95th percentile at 150 ms a key
  (11 and 19 on main), a space 12 and 16 (15 and 23 on main); a key draws two frames, and the
  keyboard's process used 15 s of processor time for 377 keys in 63 s on the emulator, most of
  it drawing without a real GPU. What the emulator cannot say: the battery (its estimate,
  0.0005 mAh for those 377 keys, comes from a made-up power profile), and the S24's touch
  screen and thumbs. Seen on the way, not changed here: in landscape the keyboard with its
  rows of digits and of code keys is as tall as the screen; the languages of a held space bar
  are picked by where the finger is sideways even when it has left the keyboard upwards; a
  kpui field that has the focus before its window never hears the keyboard (FEEDBACK 220).
- **Corrections by where the finger landed** (2026-12-22, sprint 5, on "How typing feels"). A
  letter hit at the edge of its key was more likely meant as the one beside it than a letter
  hit in its middle, and the keyboard now weighs a correction by that: each letter of the word
  being typed keeps its place in the key's cell (`Landing`), and a neighbour's letter costs from
  0.28 on the edge between the two to 0.55 from the middle of the key (0.7 at most), by how much
  likelier a thumb that scatters by 10 px lands there; before it was 0.45 wherever the finger
  was. Two mistakes in how the keys were compared went with it. `KeyNeighbours` had the
  letters staggered as on a typewriter (`y` beside `a` and `s`), while the keyboard shows the
  last row behind its wide shift key (`y` under `s` and `d`, `v` under `h`): the places come from
  the layout itself now. And a letter too many cost the same whatever it was, so a name was
  shortened into a word (`Torben` to `Toren`, `Beisl` to `Beil`): a letter that no key beside it
  explains is offered to be left out, and no longer left out by a space. Simulated with the real
  German list, a phone 390 px wide and thumbs that scatter around the key they aim at: of 3,000
  words 32 come out wrong instead of 57 where the thumbs scatter by 9 px (every third word has
  a slip then), 214 instead of 289 at 11 px, and 5 as before at 7 px; of 33 names and words the
  list lacks, typed 1,500 times at 7 px, 189 that were typed right are changed instead of 435.
  Left: a name one neighbour away from a listed one (`Selin` to `Selim`) is still changed until
  it is kept once. `LandingTest`. Not checked on a phone: how far real thumbs scatter there.
- **Keys that are held** (2026-12-22, sprint 5, on the above). A shift held under one thumb
  makes capitals of everything the other thumb types until it lifts (`USB`; it was `Usb`), and
  the keys show capitals as long. One that is only slow to lift behind its capital does not: a
  second letter within 200 ms of the shift coming down is small. A long press on `s` chooses `ß`
  first and hints it on the key, as this file and the code said; it was `š`. The code row's
  arrows are sent as a soft keyboard's (`FLAG_KEEP_TOUCH_MODE`), as the space bar's were: from a
  hardware keyboard an arrow ends the app's touch mode, and may move its focus instead of the
  caret. And the text the keyboard keeps before the caret is asked for again once an app reports
  Enter late, since it may have answered before it broke the line. Three tests more.
  Typed through on an emulator (Android 17), which found two mistakes more, older than this
  sprint. The space bar's arrows went out before the app had got to the last one: a quick drag
  past the first or last line, or any drag in a busy app, sent one too many, and the app moved
  its focus to the next field. The next arrows now wait for the field's report (`CaretKeys`).
  And Enter is a key, which an app gets to later than to text written after it: in a field of
  several lines without automatic capitals the next line's first letter stood before the line
  break (at nearly each of 22 line breaks typed fast), and in a busy app with capitals the line
  began small. The keyboard now waits for one answer of the app after Enter, and knows by itself
  that a line begins. `CaretKeysTest`, `OwnEditsTest`. Not checked on a phone.
- **Held sideways** (2026-12-22, sprint 5, on the above). The keyboard was as tall as a phone's
  screen in landscape, and Android showed a field of its own instead of the app
  (`onEvaluateFullscreenMode`, off now). It takes at most 0.6 of the screen's height, the
  system's bar included, upright too, where only a short phone with the tallest keys notices.
  On a low screen (under 480 px, wider than tall) the digits are a long press on the first row,
  as with the setting, the signs' first two rows stand in one of twenty, the strip is 32 px
  instead of 40 and the emoji are sixteen in a row; every layer is as tall as the letters. On a
  screen of 780 × 360 px the keys take 216 px instead of 332 and are 40 px apart in height. The
  keys keep clear of a camera or a system bar at a side. The service says how large the
  screen is (`KeyboardModel.screen`). `SidewaysTest`, pictures `sideways-*`. Not checked on a
  phone: how the turn itself looks, and what the insets are there.
- **How strongly a key ticks** (2026-12-22, sprint 5, on the above). The settings' switch for the
  tick is a choice of Off, Light, Normal and Strong, felt as it is chosen. They are the phone's
  own feedback for a light click, a key and a long press (`CONTEXT_CLICK`, `KEYBOARD_TAP`,
  `LONG_PRESS`), which its maker tuned to its motor. A strength in numbers would need
  `VibrationEffect` and with it the VIBRATE permission, and this app asks for none at all. All
  of them follow the phone's setting for touch feedback. Who had switched the tick off keeps it
  off. Not checked on a phone: how far apart the three feel on the S24.
- **Words that were typed right stay** (2026-12-22, sprint 5, on the above). A space changed one in
  36 words of everyday German that were typed without a slip, since the keyboard did not know
  them: "Minute" to "Minuten", "Handtuch" to "Handbuch", "lustiger" to "lustige". Three causes.
  *The list was cut* at LatinIME's 50,000 most frequent words, which are an encyclopedia's; all
  206,000 are in now (164,000 in English), and `EverydayWords` has more of what even those lack
  ("überhaupt"). *An ending was taken for a slip*: a word that differs from a listed one in its
  ending alone ("tierischem") or that is made of two listed ones ("Schneeregen") is changed only
  where the finger was all but on the other key. *And dots typed were taken away* ("erkältet"
  to "erkaltet"). The other way round, a word the list hardly ever sees gives way to a far more
  usual one beside it ("ind" to "und"), and a noun or name LatinIME also found small gets its
  capital ("american"). Simulated with 30 messages written for it after the rules were set (362
  words, the 390 px phone of "Corrections by where the finger landed"): typed without a slip 3
  come out changed instead of 10; typed three times over with thumbs that scatter by 9 px, 62 of
  1,086 words come out wrong instead of 111. Of 3,000 words drawn from a dictionary of all
  German forms, 141 are changed instead of 312. With so many words known, some more slips are
  words themselves ("sank" for "dank") and stay: among the 20,000 most usual words alone 19 of
  1,000 are wrong instead of 9. `WordList` keeps the words as one run of letters in
  alphabetical order, about 6 MB for the German ones, and searches them as a tree: the
  corrections of a word take 0.3 ms on the desktop (p99 0.5) instead of 1.8 (6.1) with a list
  four times as long. The keyboard's APK is 3.6 MB instead of 2.3. `WordListTest`. Not checked on a phone:
  how long the list takes to load there.
- **A space bar that was missed** (2026-12-22, sprint 5, on the above). A thumb that misses the
  bar hits nothing ("dasist") or the letter above it ("dasbist"). The space now comes back as
  the next one is typed. Where a letter was hit, the finger's place in its key says how near the
  bar it was (`KeyNeighbours.spaceFor`). Where nothing was, German is careful: it writes two
  words as one all the time ("aufgeben", "Haustür"), so a space does it only next to a word
  others are hardly ever made with (`LoneWords`: "ich", "du", "ist", "nicht"), and other pairs
  are offered above the keys. A backspace right after gives the letters back as they were typed.
  Two words that are likelier than any one also stop a correction ("derhund" became "Seehund").
  Simulated with 302 pairs of neighbouring words from the messages of the entry above: typed
  without their space 75 are put right, 3 come out as another word and 222 stay as typed; with a
  letter above the bar in its place 85 of 114 are put right and none comes out wrong. Of the
  221,000 forms in a dictionary of German that the list lacks, 33 are torn apart when typed
  without a slip ("Karneval ist"). `MissedSpaceTest`. Not checked on a phone: how often real
  thumbs miss the bar, and where they land then.
- **The system's icons under the keys** (2026-12-22, sprint 5, on the above). With gesture
  navigation Android draws two buttons below the keyboard (hide it, the next one), which were
  white on its light ground. The service tells the system whether it is light or dark there.
  Not checked on a phone.
- **A word the caret comes back to** (2026-12-23, sprint 6, on the above). "Tisch", a space, a
  backspace and "lerei" were two words to the keyboard, and the second was corrected by itself
  ("leere") and could be learned. Now the letters before the caret are taken up again as the
  word being typed (Android's `setComposingRegion`), after a backspace as well as after a tap
  behind a word, and the strip offers others for it, also for one the list knows ("dank" for
  "sank"). A space leaves a word that was only visited as it is, and one picked there gets no
  second space. The field is asked where its caret is and what stands there before anything is
  marked, and not within a key: with the suggestions, 30 ms later. Where a field does not say,
  or the caret is in the middle of a word, the letters typed there are written and neither
  corrected nor learned. `WordAgainTest`, `OwnEditsTest`. Tried on an Android 12 emulator in a
  plain text field and in kpui's; not on the S24, nor in a web page's or Compose's field.
- **The word list is read faster** (2026-12-23, sprint 6, on the above). Until it is read the
  keyboard neither suggests nor corrects, and the long list made strings of every word and its
  number on the way. `WordList.parse` reads it by the character now: the German list takes
  28 ms instead of 190 the first time on the desktop, with the same words. Not measured on the
  S24.
- **No key for the language** (2026-12-23, sprint 6, from the maintainer's notes). The globe
  stood beside the space bar, and a thumb that hit it by accident went on in English. The
  language is chosen in the keyboard's settings now, and is the phone's own until then; the
  space bar is wider by the key that went. The settings, which a long press on the globe opened,
  have a key on the second page of signs, and open from kpui Settings and the launcher as before.
- **Usual words that were missing** (2026-12-23, sprint 6, on the above). LatinIME marks words
  that offend in one of their meanings, among them "kommen", "gekommen", "extrem" and "böse", and
  the lists were made without any of them: "kommen" typed right came out as "Kommun", "reif" as
  "rief". The usual ones are in now as other words are, and the rest (47 German, 1,367 English) with
  the frequency 0: known, so that they are left as they are typed, and never offered.
- **Learning from one's own slips** (2026-12-23, sprint 6, on the above; from the maintainer's
  notes, to try out). Two things are learned, on the phone only and never in a field that asks
  for privacy. A word taken back and typed again, or replaced by one of the strip, is kept with
  what it was meant as (`OwnSlips`): after the first time the right word is offered, after the
  second a space puts it in, unless what was typed is a usual word itself ("sank"). A backspace
  right after forgets it again, and another ending, a longer word or another word altogether is a
  change of mind and no slip. And `ThumbPlaces` keeps where the thumbs land beside the middle of
  the keys, by which the corrections judge a slip. Simulated with thumbs that land 6 px right and
  8 low of the keys and scatter by 8, 28 of 2,000 words come out wrong instead of 59, from some
  25 words on; with thumbs that scatter by 10, 180 instead of 289; with thumbs that hit the
  middle, as many as before. The keyboard's settings show the slips, each to forget, and where the
  thumbs land, with a switch for all of it. `OwnSlipsTest`. Not tried by a person yet.
- **The look of the other apps** (2026-12-23, sprint 6, on the above). The keys take the shape and
  the colour picked in kpui Settings under "Shape and colour", also while the keyboard is open.
  The keyboard is an app of its own and asks for them (`AppsLook`): `LookProvider` in the example
  app, or in the released launcher once it has one, hands out those two values, to read only, and
  the keyboard needs no permission for it (its manifest names both apps under `queries`). The last
  answer is kept, so that the keys look right before the next one comes; without either app they
  stay as designed. In the keyboard's settings "As in kpui's apps" can be turned off, and the keys
  then get a shape and a colour of their own.
  `KeyboardLookTest`, pictures of four looks in light and dark.
- **Short words put right** (2026-12-23, sprint 6, on the above). Simulated typing showed what was
  left wrong: nearly all of it two and three letters long. Slips LatinIME lists as such ("amd",
  "im" for "I'm") had become known words with the list of the usual words that were missing; they
  are out again, and "dumm" and "config" are offered. A slip of one of the commonest words is put
  right wherever on the key the finger was ("thr" for "the"). And a usual word itself gives way to
  one of the commonest where the finger was all but on that one's key ("det" for "der"), unless
  it is common too. The German list, made from an encyclopedia, has "mir" and "dich" as rarer than
  they are in a message, so those 60 words are raised (`EverydayWords`). What only may be a slip is
  offered beside the word: "schön" for "schon". Of 12,000 words typed with thumbs that scatter by
  10 px, 453 come out wrong instead of 837 in German and 136 instead of 271 in English, each drawn
  as often as the list says it is used; a word typed right was never changed there. Tests in
  `WordListTest`. Not tried by a person yet.
- **The word before** (2026-12-23, sprint 6, on the above). Among the words offered for the first
  letters, those the user wrote before after the same word come first: "hoffe" after "ich h". Up
  to 5,000 such pairs are kept instead of 1,000. In 4,000 words of this repository's documents,
  after 20,000 to learn from, a word is there after 14,240 taps in all with 3,000 pairs and after
  13,770 with 7,000, instead of 14,750. Judging corrections by the word before was tried and left
  out: of 98 words that came out wrong it put one to four right. What is learned is written down
  when a field is left, not with every word, as each time the whole list goes to the disk. And a
  full list of the user's own words (500) goes on learning; it threw out the newest word first.
  `LearnedWordsTest`.
- **Words in one stroke** (2026-12-23, sprint 6, on the above). A finger that goes on over the
  letters without lifting writes a word ("Swipe words" in the settings, on). The letter it came down
  on is written at once, as any; once the finger is out of that key and more than half a key away
  it draws, with a trail behind it (its own view, `SwipeTrail`), and as it lifts the word takes
  the letter's place. It stays the word being typed: two others the stroke may have meant stand
  beside it, a backspace takes it back whole, and the same stroke drawn again then means another.
  Spaces come by themselves between words, drawn or typed. Right after another letter a finger must
  go further, so that a thumb slipping while it types fast draws nothing.
  - `SwipeCosts` (`Swipes.kt`) compares the stroke with the lines between a word's letters: how far
    beside them it is, how much it goes another way, and how near it passes the letters where one
    line ends. Speed counts for nothing and a corner cut short costs little. `WordList.swiped` goes
    through the list as through a tree, the usual words first, so that the rest is left out at its
    first letters: some 4 ms on the desktop for 200,000 words. How often a word is used, the
    user's own words and the word before count too.
  - Measured with simulated hands only (movements that overlap and so cut corners, aims a
    third of a key beside the letters): 93 of 100 words come out right at once and 99 are among the
    three offered in German, 93 and 99 in English; 89 and 97 or 87 and 96 with a hastier hand. Every
    step of LatinIME's frequencies is about 8 % (the list follows Zipf's law then); the
    simulation of "Short words put right" took 15 %, so its numbers are those of everyday words.
  - On an emulator (Android 12) 11 words drawn over the keys' middles in the example chat came out
    right, with their spaces, a point and a word taken back between them.
  - Left: a try by a person on a phone.
    Tests in `SwipeTest`, pictures `swipe-*.png`.
- **The action key's sign** (2026-12-24, sprint 7; seen in v13's test on the S24). The ⏎ of the font was
  thin and small on the green key. It is drawn now, with a stroke half as thick again as the other
  keys' signs, and so are "send", "search", "go", "next", "back" and "done", which were English words
  on a German phone. Screen readers still say the word. Pictures `action-*.png`.
- **The word shown on the way** (2026-12-24, sprint 7, on "Words in one stroke"). While a finger draws,
  the strip shows the words it would write if it lifted now, looked for every 70 ms and away from the
  UI thread, so the trail does not wait for them; a finger that rests costs nothing. One of them can
  be tapped with the other thumb before the stroke ends. Tests in `SwipeTest`. Left: what it costs
  on a phone (time for each look, battery).
- **Rarer words in one stroke** (2026-12-24, sprint 7). A clean stroke over "könnten" wrote
  "können", one over "Gast" wrote "hast" and one over "Dinge" "deine", the words used more often.
  How well a word fits now counts by the ratio of the costs and no more by their difference
  (`SwipeCosts.doubt`): a word that fits all but exactly shows a careful hand, and then one that is
  a little off was not meant, however usual it is; from a hasty hand the same little says nothing.
  Simulated again, right at once before and after, of 800 words each: any word of the list over the
  keys' middles 87 and 96 of 100 in German, 85 and 94 in English; careful hands 97 and 98, 95 and
  98; usual ones 95 and 96, 93 and 95; hasty ones 88 and 89, 89 and 88.
- **A backspace that did nothing** (2026-12-24, sprint 7; seen once on the emulator). Where Android
  starts the input anew in the middle of a word, the keyboard forgot the word and the field still held it as
  being typed. A backspace deletes what is before such a word, so the first one was lost. The keyboard
  ends the field's word now whenever it starts. `WordAgainTest`.
- **Words you use often** (2026-12-24, sprint 7). The keyboard learned only words its list lacks; how
  often its user writes the others left no trace. Now they are counted (`OwnFrequencies`: 2,000
  words at most, on the phone only, not in private fields, forgotten with the rest in the settings),
  and a word written more often than others write it is that much more usual when words are completed,
  corrected and found for a stroke (`WordList.raised`, made anew every ten words in about 2 ms on the
  desktop). No word becomes rarer. Simulated users whose habits differ from the list, after 8,000 words: the
  word meant is among three offered after two letters in 73 of 100 cases instead of 68 in German, 62 instead of 52
  in English. Strokes and corrections gain a word in a hundred or nothing: there the fingers decide.
  `OwnFrequenciesTest`.
- **The word you are on your way to** (2026-12-24, sprint 7). While what was typed was no word yet ("tra"),
  words near it filled the strip ("tea", "tar") and those it goes on to ("training") came after them, so
  hardly ever. Both now stand in one order, the likelier first, and a beginning with a slip in it is
  found too ("trsi", `WordList.goingOn`). Simulated typing, 6,000 words a language: in the middle of a word the one
  meant is in the strip in 56 of 100 cases instead of 37 in German, 58 instead of 35 in English, and picking it as soon as
  it shows saves 36 letters of 100 instead of 28 and 26; with hasty fingers 34 instead of 19. The price: of the
  few finished words with a slip that a space does not put right, 1 to 3 in 100 fewer find theirs in the
  strip. What a space puts in is as before.
- **Pasting with a tap** (2026-12-24, sprint 7). What was copied in the last three minutes stands above the
  keys, on one line, until something is typed: an address, a link, a code. A tap writes it, once. Fields for
  digits, addresses and passwords, which have no words offered, get a row for it. What an app marked as a
  password (`ClipDescription.EXTRA_IS_SENSITIVE`), and anything in a password field, shows as dots. The text is read
  only when it is about to be offered, stays in memory until then and is written down nowhere; there is no list of
  older copies. A switch in the settings turns it off. Android 8 or later, which says when something was
  copied. `PasteTest`.
- **Words of many messages** (2026-12-24, sprint 7; found on the S24). "wirk" offered "wirkte" and "wirkt", and "zusa"
  first "zu sa". Some 600 German words that messages are made of (`EverydayWords`, written for the keyboard) count as more
  usual than the encyclopedia the list was counted from has them, and two words that lack the space between them are
  offered where they are likelier than the words the beginning goes on to. Measured with word frequencies of another
  source (wordfreq, not shipped): 1 letter in 250 less to type, so it is these words that gain, not the average; what a
  space puts in stays as right as it was, and of 2,508 pairs typed as one word 38 are no longer offered apart.
- **Emoji for words** (2026-12-24, sprint 7; the rest of "Later, maybe" for the strip). A word that stands for a picture
  is offered it in the last place above the keys, while it is typed or drawn and after its space: "Pizza" and its slice. A
  tap ends the word as a space does, which puts "pizzs" right too, and writes the emoji after it, in the skin tone
  chosen for it. The words, some 400 in German and 340 in English (`EmojiWords`), are written for the keyboard: the
  emoji's own names are those of pictures ("Weinglas") and their search words fit too much. Illness and
  death have none. Words of two and three letters wait for their space, since "bee" is mostly the beginning of "been". The
  emoji list is loaded when the first such word is typed, not with the keyboard. A switch in the settings turns it off.
  `EmojiForWordsTest`.
- **Long words in the strip** (2026-12-24, sprint 7; found on the emulator). "zusammengefasst" ran over its neighbour's place
  and the edge of the screen. A word too long for its third is written smaller, down to 11 px; of one that is too long
  even so ("Zusammengehörigkeitsgefühl") the middle goes, since such words are told apart by their ends.
- **Two languages at once** (2026-12-25, sprint 8). Whoever writes German on a phone writes English there as well, and
  the German list took it for slips: "could" became "Gould", "night" "nicht". Now the words of both lists count, whatever the
  letters. Which language is written is told by the last words before the caret (`leaning`), and its list is the one that
  offers, corrects and is drawn from; a word of the other one counts there as 45 steps rarer than its own list says
  (`STRANGE`), which is enough to be kept as it was typed and to be found where nothing of the first is as near. Simulated
  with 30 messages in each language and 20 mixed ones: of an English message typed on the German keys with thumbs that
  scatter by 9 px, 2.5 % of the words come out wrong instead of 25.5 (none instead of 10 % typed without a slip), as many as on the
  English keys (2.4); German ones stay at 2.9 (2.8), mixed ones go from 8.7 to 4.8. Of 4,000 words drawn from a German
  dictionary 123 are changed instead of 121. An English word drawn in one stroke among German ones is found 87 times of 100
  instead of 22, and German ones as often as before. Looking for a stroke takes a quarter longer on the desktop, the words for the
  strip twice as long (0.7 ms), both away from the key itself. Words of the other language are not kept as the user's own. A switch in the
  settings turns it off; it is off from the start only where both the phone and the keyboard are English.
  The second list takes 5 MB on an Android 12 emulator. `TwoLanguagesTest`. Not tried on a phone.
- **Words of now, and of Austria** (2026-12-25, sprint 8). LatinIME's list is of 2014 and of Germany: of 440 words of phones, school,
  shops and food it lacked 160, and typed right "gecheckt" became "gescheckt", "gehostet" "gekostet" and "Billa" "Villa". Some 370 are
  added (`EverydayWords`), less usual than what was there, so that they come after it. 3 of the 440 are changed now instead of 20, all
  three slips of far more usual words ("haten" for "hatten"). In the messages above that mix both languages 3.7 % come out wrong instead
  of 4.8, and in the German ones as many as before. `WordListTest`.
- **The next word, from the first day** (2026-12-25, sprint 8). After a space the strip was empty until the user had written the same two
  words before. `UsualNext` has what usually follows some 300 words of messages in both languages ("guten": "Morgen", "Abend", "Tag"),
  written for the keyboard. The user's own come before them, and those that begin with the letters typed come before other words that do
  ("habe" after "ich h"). A field that asks not to learn shows these too, since they are nobody's history. In the simulated messages above
  the next word is offered for 19 % of the words in German and 23 % in English, and whoever picks each word as soon as it is offered needs
  14 % fewer taps (1,080 instead of 1,259 in German). The messages and the pairs are by the same hand, so a person will see less of it.
  `LearnedWordsTest`.
- **Keys to be heard** (2026-12-25, sprint 8). A switch in the settings, off to begin with: every key plays the phone's own key sound, and
  the space bar, the backspace and Enter have theirs (`AudioManager.playSoundEffect`, which needs no permission). A silent phone stays
  silent. `KeyboardTest`.
- **Words taken with a slide** (2026-12-25, sprint 8). Several words were deleted by holding the backspace, which takes a letter
  every 60 ms, fifteen of them, before it goes on by words, and stops a word too late. The finger now slides from the backspace
  to the left, as on Gboard: after 28 px the word before the caret is gone, and one more every 28 px. On the way back they
  return, the last one first, and back on the key everything stands there again, the letter included that went with the touch.
  The other keys step back meanwhile, each word ticks, and the finger may leave the key's row. A thumb that rolls, one on its
  way up to the letters and one that rests on the key while another types take no word (`KeyboardModel.wiping`,
  `WipeWordsTest`). What was taken is kept nowhere once the finger lifts. No switch: held still, the backspace does what it did.
- **Slips in words put together** (2026-12-26, sprint 8). German writes words together, and the list has the fewest of them:
  of 476 compounds from messages it lacks 221. A slip in one stayed ("Hausaufgabenhfet"), and a few that were right were
  taken for the nearest word of the list ("Teetasse" became "Terrasse", "Postkasten" became "Postkarten"). A word now stays where
  it reads as two or three words of the list, with what joins them and without the ending a word loses before the next
  ("Wollmütze"; `WordList.isJoined`). Where one part is a word and the other is one with a slip, the whole is put right
  (`WordList.compound`): by a space where two letters are swapped or the finger was nearer the key beside than the middle of
  its own, and no second word is as near; offered in the strip otherwise ("Schneehode": "Hose" or "Hofe"). Only where German is
  written. Simulated messages full of such words, typed by scattering thumbs: 102 wrong words of 1,528 where there were 168,
  none where every key was hit, and none more in everyday German, English and mixed messages (`CompoundSlipsTest`).
- **Capitals for words put together** (2026-12-26, sprint 8). A noun of the list gets its capital by itself ("haus"), one
  the list lacks stayed small ("winterjacke"), among words that all had theirs. A word that reads as words of the list
  (`WordList.isJoined`) and ends in a noun now gets it too (`WordList.joinedNoun`): the last word says what the whole is, so
  "steinalt" and "weiterschlafen" stay small. Two things stand in the way and are met by hand. The list has many nouns small,
  for the verb or adjective they are too ("regen", "essen", "fest", "kabel"): some sixty of every day count as nouns after a
  noun ("Schneeregen", but "aufregen"). And many words end in letters that spell a noun ("folgende" in "Ende", "politisch" in
  "Tisch"): a word with an adjective's or a participle's ending gets none. Measured on the list itself: of 221 compounds from
  messages that it lacks 184 get their capital (of the other 37, twelve are no nouns), and of its 27,752 usual small words
  131 would, were they not in it (0.5 %).
- **A usual word for another** (2026-12-26, sprint 8). "hast di" for "hast du", "mit mit" for "mit mir": the key beside,
  and a word again, often as usual as the one that was meant. No list tells the two apart, so they stayed, and they are
  most of what scattering thumbs still get wrong in everyday messages. What the user wrote after the word before tells
  (`NextWords.meant`): the pairs kept for the words offered after a space say how often each word followed, and one that
  was written there many times as often as what was typed is meant, where the finger landed near its key. How near goes
  by how often: after ten "hast du" within 3 logical pixels of the edge between the two keys (a key is 35 wide), after a
  hundred within 8, never from the key's middle, and not where the place of the finger is not known. A right word made
  wrong is worse than a slip that stays: on the very edge the other word must have been written seven times as often
  (`SURE`), a word written everywhere ("wir", "dem") counts as written there once though it never was, and dots left out or
  two letters the wrong way round are not told this way. Taken back with the backspace, what was typed is kept from then
  on and counted as written there. Nothing of it in a field that asks not to learn. Simulated with thumbs that scatter
  9 logical pixels, after other messages typed three times: 70 wrong words of 2,792 where there were 77 in German, 60 of
  2,936 for 70 in English, 46 of 1,472 for 50 in mixed ones; after the same messages typed twenty times 58, 57 and 39. No
  right word was made wrong in any of them. By the numbers alone, who writes "mit Tim" for the first time after ten "mit
  Tom" has it changed three times in a hundred, after fifty eleven times (`PairSlipsTest`). The pairs serve twice more.
  Where the word is not put in, it is offered in the strip (`NextWords.near`). And of the words a word that is none may
  be, the one written there before counts as likelier by how often (`NextWords.likelier`): "mit mur" is "mit mir" to who
  writes that, whatever "nur" is to the list. In the same simulation that is up to 6 wrong words fewer in a run, and 3 to
  20 with thumbs that scatter 12 pixels, where more words have two slips; one word came out wrong that was right before.
- **"ss" for "ß"** (2026-12-26, sprint 8). The "ß" is a long press on the s, so who is in a hurry types "ss" for it, as the
  Swiss always do. To the corrections that was a letter too many and a wrong one, as far as any slip: of 45 everyday words
  typed so 17 came out with their "ß", 27 stayed as they were ("fuss", "süss", "heissen", "ausserdem", "strassenbahn") and
  "weisst" became "weist". Now two s for the one "ß" cost what dots left out cost (`KeyNeighbours.TWO_FOR_ONE`,
  in `Slips.put`), so the word with the "ß" is the nearest by far. A word the list knows as the Swiss write it gives way to
  the one with the "ß" where that is far more usual (`WordList.withSharpS`: "gross", "Strasse", "Spass", "weiss", "ausser",
  thirty in the list), and stays where it is a word of its own ("Masse" and "Maße", "floss" and "Floß", "Busse"). Of the
  45, 44 come out with their "ß" now, all but the rare "Stoß". Taken back once, a word stays as it was typed, so who
  writes as the Swiss do says so once a word; a setting for that is not built. Messages typed by the simulation come out
  as before, but for "weißt" (`SharpSTest`).
- **"ue" for "ü"** (2026-12-27). Who comes from a keyboard without umlauts writes "gruesse" and "fuer", and nearly nothing of
  it was understood: of the 2,098 usual words of the list that have an umlaut one came out right typed so, and 286 became
  another word ("schoen" was made "schien", "muessen" "liessen"). Two letters for one now cost what dots left out cost, as
  "ss" for "ß" does (`KeyNeighbours.isTwoForOne`), and a word may be shorter by as many letters as there are such pairs
  (`KeyNeighbours.shortest`): all but four of them come out right, and all but two of those typed with "ss" for an "ß" too
  ("groesste"); the strip offers "Grüße" at "gruess". A word that is spelled so ("neue", "aktuell", "Feuer") is in the list and stays; one that the
  list lacks is hardly hit by mistake, since the one with the umlaut must exist. A name typed with its capital stays as well
  ("Krueger"); typed small it is the far more usual word (`WordList.withUmlaut`: "koenig", "mueller", and without its dots
  "gluck", which was "Gluck", the composer). Looking for this it showed that a word that *begins* with an umlaut was never
  found without its dots: "uber", "offnung" and "ubrigens" stayed, because the search began with the letter typed and those beside
  it alone. Simulated German, English and mixed messages come out letter for letter as before (`UmlautTest`).
- **Words that begin with an umlaut** (2026-12-27). LatinIME's German list has 886 words that begin with a capital umlaut
  and 63 with a small one: "Übernahme", but not "übernehmen", nor "ändern", "öffnen", "älter", "öffentlich". What it lacks
  was made into what it has, though it was typed right: of 303 such words of every day 20 were changed ("älter" into
  "Ämter", "üben" into "übel", "übernommen" into "überkommen"), and none was offered or could be put right. They are written by
  hand now, the usual ones as `EverydayWords.germanUmlauts`, the others behind them; typed right all 303 stay, and typed
  without dots or with "ue" all but four and all come out. "ängstlich" had become "ängstmich": a word and the syllable that
  makes another of it ("-lich", "-heit", "-keit") read as two words put together with a slip in the second, and so did any the
  list lacks ("vergesslich" "vergessmich", "wachheit" "Wachzeit"). Such a one stays now (`WordList.isDerived`).
- **Words that are said** (2026-12-27). To see what else is changed though it is typed right, the 30,000 most usual German
  words of films, forums and news (the Python package `wordfreq`, for measuring only) were typed with every key hit in its
  middle: 681 came out as another, half of them the Swiss "ss", which is meant, and the rest names, English, and words an
  encyclopedia has no use for: "geschmeckt" was made "geschmückt", "geguckt" "geduckt", "konntest" "könntest", "leckeren"
  "lockeren", "deins" "eins", "tippe" "Rippe". 387 of those are written by hand now (`EverydayWords.germanSpoken` and the rarer
  ones behind it); 581 are left. 35 coarse ones are known and never offered, as those LatinIME marks: "scheisse" had become
  "schieße". One that is a key beside a usual word is left out on purpose: as a slip of "Jacke" it would be sent. Short words
  that are mostly slips of usual ones ("hatt" of "hat") are not in it either. Simulated messages come out letter for
  letter as before (`WordListTest`).
- **What sentences begin with** (2026-12-27). A sentence's first word has none before it, so the pairs of words said nothing
  about it. They now know a beginning too (`NextWords.START`): in a field that writes sentences, which it says by asking for
  their capitals, the first word of a message, of a line and after a sentence's end counts as written after it. A slip there
  is told like any other ("wir" for "wie" with the finger on the edge between the two keys), and what the user began with
  three times or more stands in the strip before the first letter; less often may be chance, and an empty field is what
  everyone who looks on sees. Not in a search, a name or a field that asks not to learn, and forgotten with the rest. What
  it does for slips is small: with thumbs that scatter 12 logical pixels 148 of 1,920 first words came out wrong where there
  were 177, with 9 pixels 49 for 59, and no run had more wrong words than before (`FirstWordsTest`).
- **Several slips in a long word** (2026-12-27). A correction reached one letter that is wrong, or two of the keys beside
  hit near their edges. Thumbs in a hurry miss every fifth key, so a long word has three such letters often enough, and it was
  left as it stood: "schilsrneut", "eogemzlich", "dxhile". Such a word is now looked for by itself (`WordList.slipped`): one as
  long, from six letters on, in which up to half the letters are those of keys beside, where the fingers landed, taken
  together, nearer the keys meant than their own keys' middles (0.45 a slip, where a key hit in its middle comes to 0.55).
  That is what tells it from a word the list lacks, a name or another language's, whose letters are hit where they are:
  without the places nothing is guessed. Nor where a second word is nearly as likely ("angrnommrm" is "angekommen" or
  "angenommen"), where only the ending differs, and in what reads as words put together. The 6,600 most usual words of five
  letters and more, typed twelve times each by thumbs that scatter 9 logical pixels: of 1,532 that were left as typed 529 come
  out right now, with 12 pixels 6,517 of 11,628, and 15 as another word of the list; of 2,214 words the list lacks that were
  typed right none is changed. Simulated messages with 12 pixels: 474 of 5,064 words wrong where there were 577, of those
  with six letters and more 89 for 192; with 9 pixels 121 for 126. A thumb that lands 6 pixels right of and 8 below the keys'
  middles, before the keyboard knows it, got 32 of 2,000 words wrong where there were 66 (`SeveralSlipsTest`, `OwnSlipsTest`).
- **The short words of names and titles** (2026-12-27). LatinIME's German list was counted in an encyclopedia: the "di",
  "de" and "van" of foreign names, the "and", "for" and "one" of English titles and abbreviations ("dt", "hl") are among its
  most usual words, and a common word is never changed. So "du" with the i beside it stayed "di", "so" stayed "do", "den"
  stayed "sen", the most frequent mistakes left in simulated messages. 187 such words of two and three letters, picked by
  hand (`SELDOM` in `keyboard_words.py`), now count as hardly usual: one typed with care stays, one whose letter was hit at
  the edge to the key of one of the commonest words becomes that one. What is said, however seldom it is written ("na", "ne",
  "och"), is not among them, nor what differs from a usual word in its dots or a doubled letter, which no finger's place
  tells ("ha", "sol"). The English list has "Mr" and "St" so. Simulated messages, thumbs that scatter 9 logical pixels:
  110 of 5,064 German words wrong where there were 121, of mixed ones 41 of 1,104 for 46, of English ones 62 of 2,202 for 64.
  Of the 30,000 most usual German words typed in the middle of their keys 593 come out as another where there were 591:
  "viersen" and "maassen", which the list lacks, had only been kept for reading as two words with "sen", and "vieleicht"
  is put right now. "Gender" and "gendern" are words of today in `EverydayWords` (`WordListTest`).
- **A noun or a slip** (2026-12-27). A word the list knows was only asked whether it lacks a capital or its dots: "fass"
  became "Fass", "gabe" became "gäbe", "warze" "Warze". Each is far more often a usual word with one key missed ("dass",
  "habe", "warte"), and such nouns were a fifth of what simulated messages still got wrong. Where the finger landed within
  3 logical pixels of the edge to the key that makes the more usual word, a space writes that one (`WordList.beside`); for
  a noun that is usual itself only one of the commonest words ("mut" for "mit"), and never for a common one ("Ost",
  "Licht"). In the middle of its keys, and where the place is not known, the noun stays. The same holds for a word that
  is none and may lack its dots or have an s for its ß: "sas" at the edge to the d is "das", not "saß". Simulated
  messages, thumbs that scatter 9 logical pixels: 101 of 5,064 German words wrong where there were 110, of English ones 59
  of 2,202 for 62. Each of the 30,000 most usual German words typed ten times so: 35 typings with a slip come out right
  that did not, and 3 typed right become another word ("gast", "sir", "abteil"). A wider edge (10 pixels) put right a
  third more slips and changed nine times as many nouns typed right, and was dropped (`NounOrSlipTest`).

### W11 · Log viewer and database client

Added on 2026-12-18 at the maintainer's wish (a note on the phone): the two tools the README
names when it says what kpui is for, "text- and data-heavy desktop tools (editors, log viewers,
database clients)". The editor is track E; these are the other two, small, to show the claim.

- [x] A log viewer (`examples/apps/logs/`): the lines of a log taken apart (Logback and Log4j,
  ISO times, Python and journald's short form, `logcat -v threadtime`; a stack trace continues
  its line), a list that builds only the rows in view, a filter by words and by level with the
  counts per level, the newest line kept in view as the log grows, the whole line below the
  list. Desktop: `runLogs`, or `--app=logs --file=...` to follow a file as `tail -f` does.
  Android: `LogsActivity`, this app's own logcat as it is written.
- [x] A database client (`examples/apps/db/`): the tables with their row counts (a row of chips
  on a phone), a statement with Run and Ctrl+Enter, earlier statements, the result as a grid
  whose rows are built in view and whose columns take the width of their values, NULL apart
  from text, the cell looked at below, errors in the database's words. Desktop: SQLite through
  JDBC (`sqlite-jdbc`, only in `examples/desktop`), `runDatabase` with a made-up file or
  `--app=database --file=...`; Android: its own SQLite, `DatabaseActivity` on a database of
  the app's.
- [ ] Next: open a log or a database file from the phone's files (W4), copy a cell or a line,
  sort by a column, edit a cell in place, and a log of a million lines measured against the
  frame budget (M0's scenarios).

  Built, not yet checked on a phone (the box stays open until then):
  - **Files.** Both tools have an Open button (K5's picker). On Android a text file handed over
    by another app opens in the log viewer and an SQLite file in the database client (`VIEW`
    filters; Files hands over `.log` as `text/plain` and `.db`, `.sqlite`, `.sqlite3` as
    `application/vnd.sqlite3`). A log is read once, in pieces of 256 KB away from the UI
    thread, and reading stops with a notice where memory runs out. SQLite opens paths, so a
    database from a provider or the picker is a copy and the client says so; only a file that
    this app's own Files hands over is opened where it lies.
  - **Copy.** The line or the cell looked at, with a button that answers "Copied" or with
    Ctrl+C; NULL is copied as nothing.
  - **Sort.** A click on a column's name sorts upwards, the next downwards, the third gives
    the order the rows came in: NULL first, numbers by value, text without regard to case,
    within the rows the client holds (it says so when the result was cut at its limit).
  - **Edit.** In a table opened from the list, a double click, Enter or the Edit button puts a
    field into the cell; Enter saves, Escape gives up, "Set NULL" writes NULL. A row is named
    by SQLite's rowid (`SqliteEdits`, shared by JDBC and Android), exactly one row must match
    or nothing is written, and the cell then shows what the column made of the text. What a
    statement gave, views and `WITHOUT ROWID` tables are not edited.
  - **A million lines.** `./gradlew :examples:desktop:logsBench` measures the viewer as M0's
    scenarios are measured. Typing in the filter stopped the UI thread for 300 ms a letter
    and a level for 40 to 70 ms; now a changed filter goes through the log in slices of 4 ms
    between frames (the list is right about 125 ms after the last letter), and lines that
    arrive go behind the rows shown instead of copying them. Scrolling, jumping, following
    500 new lines a frame and looking at a line stay under 8.3 ms at the 95th percentile on
    the development machine.
  - **An index, not the lines** (2026-12-20). The viewer keeps where each line ends and its
    level, nine bytes a line, and reads a line's text when it is shown (the last 512 taken
    apart are kept) and the filter's in blocks of 512 KB, looking for words in ASCII in the
    bytes. A file opened (`LogFile.Seekable`: the desktop's `--file`, which is followed as it
    grows and read again when it was rotated, and on Android a provider's file descriptor) is
    read where it lies; logcat, a pipe and the picker's bytes stay in memory as bytes. A
    million lines from a file: 280 MB of heap before (77 MB of them the made-up text the
    bench holds), now 18 MB; kept in memory as logcat's, about 100 MB. Looking for words in
    blocks also made the filter faster: on the same busy machine the list was right 142 ms
    after the last letter (307 before) and 15 ms after a level (88). A jump of 20 000
    lines read the lines it shows one at a time; now (2026-12-21) it reads them in one go,
    with a few lines above them, 16 KB from the file, which brought the reading and taking
    apart of a screen of 45 rows from about 80 to 60 µs of the thread's time. The rest of such
    a frame, about 3 ms of the thread's time with 200 000 lines, is laying out and painting the
    45 rows that are new, which a log in memory costs alike. So the gap of 9.7 ms against 5.1 at
    the 95th percentile did not come from reading the file, which takes under a tenth of a
    millisecond; the machine was busy for those runs.
  - **Keys in the grid** (2026-12-20). The arrow keys move the cell looked at, Home and End
    along its row (with Ctrl to the first and last cell), Page Up and Page Down by the rows in
    view less one, all by the rows as the grid shows them, sorted or not; the grid scrolls
    both ways to keep the cell whole in view. Enter and F2 edit, Enter saves, and the keys are
    the grid's again afterwards. Screenshot `database-keys-phone`.

Checked by `ToolsTest`; screenshots `logs`, `logs-warnings-dark`, `logs-phone`, `logs-copy`,
`database`, `database-query-dark`, `database-phone`, `database-sorted`, `database-edit-dark`,
`database-edit-phone`, `database-keys-phone`.

### W12 · Calendar

Added on 2026-12-22 at the maintainer's wish (issue #504): a calendar, linked with the clock, so
that "remind me on that day to do this" rings.

- [x] **The app** (`calendar/` in `examples/apps`): a month over the chosen day, the hours of a
  week and of a day, and a list of what comes in the next year; on a wide window the month's
  cells hold titles and the day stands beside it. Events and reminders (a moment without a
  length) with a place, notes, a notification and a repeat (days, weeks on chosen weekdays,
  months by the day or by "the second Tuesday", years; for good, until a day or a number of
  times), changed or deleted for one time, the following ones or all of them. Search over
  titles and places, calendars switched on and off, ISO week numbers. `CalendarSource` is where
  the events come from, `MemoryCalendars` a made-up pupil's for the desktop
  (`./gradlew :examples:desktop:runCalendar`), the tests and the screenshots.
- [x] **Time.** The app counts the wall clock's minutes (`WallTime`), so that an event at 9:00 is
  at 9:00 on both sides of a change to summer time and days are plain arithmetic; only the
  source knows zones and moments. `Repeat` is the part of iCalendar's rules an editor shows;
  a rule that says more is kept as it is and not simplified.
- [x] **The clock rings for an event** (W1). "Alarm" in the editor gives an event an alarm: not a
  notification that is missed, but the clock's own, over the lock screen, with snooze. Which
  events ring is kept in the app (`CalendarRings`), as no calendar format has a word for it;
  the clock gets the next three times of each (`ClockModel.setLinked`) and lists them under
  "From the calendar", where a tap opens the event. Planned anew when the calendar changes,
  when one rang, after a restart, and when a sync moved an event (`CalendarChangesJob`, a job
  that waits for a change of the store and costs nothing until then).
- [x] **Android**: `CalendarContract` (`AndroidCalendars`), the store all calendar apps and
  accounts share. DAVx⁵ keeps it in step with a CalDAV server, kpui-backend's among them, so
  no Google account is needed; a phone without any account gets a calendar of its own with
  the first event. `CalendarActivity` answers `ACTION_INSERT`, `ACTION_VIEW` of an event and of
  a moment, and the launcher's tap on the date. Notifications come from the store's
  `EVENT_REMINDER`; since every calendar app hears it, kpui's stays quiet while another one is
  installed, until it is switched on under "Calendars".
- [x] **The same calendars on the phone and the computer** (`CalendarSync`): the app signs in to
  kpui-backend under "Sync", as the notes do and with the same account, and keeps the
  collections `calendars` and `calendar_items` in step. What it keeps is a folder of `.ics`
  files (`StoredCalendars`, one folder a calendar, the layout vdirsyncer and khal use), so the
  desktop has a calendar of its own at last, with or without an account
  (`installToolbox` puts it into the application menu). An event is written back with
  everything another program put into it, attendees included; two devices that
  changed different things of one event keep both (`IcalMerge`), and of the same thing the
  later change stays. Series follow the whole of iCalendar's rules (`RecurrenceRule`), in the
  zone the event names. On Android these calendars stand beside the phone's
  (`JoinedCalendars`), need no permission, remind by themselves (`OwnReminderReceiver`), ring
  through the clock like any other, and sync once in an hour while the app is closed
  (`CalendarSyncJob`). Run against a real server with three devices in two time zones
  (`CalendarSyncIntegrationTest`) and beside another CalDAV program.
  Without the permission for the phone's calendars the app shows only its own, and says so above
  them with a button to allow it; closed, the notice stays only in the list of calendars.
- [x] **On the home screen** (`CalendarWidget`, `CalendarWidgets` on Android): the date, what
  is on now and what comes next, today and on the days after, as many as the widget has room
  for; from 4×2 cells down to 2×2, in light and dark. A tap on an event opens it, the plus
  writes a new one. It is drawn anew when the calendar changes, whichever app or sync changed
  it, and at the minute an event ends or a day begins, without waking the phone. The picture
  is kpui's, and so is what takes the taps and is read aloud: `renderWidget` finds the rows in
  the view (FEEDBACK 240).
- [x] **Calendar files** (`CalendarFile`): an `.ics` file, a school's timetable or a ticket, opens
  from a mail, a chat or the files (Android's "Open with" and "Share"; on the desktop the menu
  entry of `installToolbox` takes such files), or with "Add from a file" in the menu. The app
  shows what is in it and adds nothing until it is told to which calendar. Series come with
  the times that were moved, called off or added, and keep the hours of their own time zone.
  What is in the calendar already is left out, and in the app's own calendars a newer file
  replaces what an older one brought, by the events' `UID`.
  The other way round, "Share" on an event's page hands it to another app as such a file, on the
  desktop to a file the user names: one time of a series, or all of it with what was moved and
  called off. The reminders and the people who are asked stay out (`IcalItem.forOthers`).
- [x] **Calendars from the web** (`SubscribedCalendars`): a school's timetable, public holidays,
  the days the bins are emptied. "Add from the web" takes the link a publisher gives, and a
  `webcal:` link in the browser or a mail opens the app with it filled in; the user still says
  yes. The calendar only shows, with a name and a colour the user can change, and says where it
  is from and as of when. It is fetched anew while the app is open (every 15 minutes) and by the
  hourly job (`CalendarSyncJob`) while it is closed; the server's `ETag` saves the download when
  nothing changed. The last state stays on the device: without a connection, or when the server
  answers with something that is no calendar, the events stay and the list says since when
  it was not updated. Such an address can be the key to a private calendar, so messages name only
  its server. No permission is needed, here as with the app's own calendars. The publisher's
  reminders are left out, and a subscription belongs to the device it was made on. The user says
  for the whole calendar when it reminds, such as at 18:00 on the day before the bins are
  emptied (`CalendarLeads`), and one event of it, or of any other calendar that cannot be
  written to, can ring in the clock.
- [x] **The computer reminds** (`DesktopReminders`, Linux): a notification at the time set in an
  event, which a click opens. No program of kpui's waits for that. While an event ahead reminds,
  or there is something to fetch, the installed calendar keeps a timer with the user's systemd
  (`kpui-calendar-….timer` under `~/.config/systemd/user`), which starts it without a window for
  under a second: at the minute the next one is due, and once an hour to sync and to fetch the
  calendars from the web, so that an event written on the phone reminds here too. What was due
  while the computer was off comes at the next login, up to half a day late. "Remind of events"
  under "Calendars" switches it off and takes the timer away, as `uninstallToolbox` does. Without
  systemd, or run from the build, the open calendar reminds itself; Windows and macOS do not
  remind. There is one calendar window for a folder now: a file, a link or a reminder opens in
  the one that runs. "Alarm" shows only where the clock app can ring, so not in the installed
  calendar, whose alarms nothing would have rung.
- [x] **Tasks** (`IcalTask`, `TaskState`), what is to be done and ticked off, beside "remind me
  then": with a day or a time they are due, or without one. "Tasks" lists them by what comes first,
  the overdue ones on top and the done ones folded away; on their day they stand among the events,
  and what is overdue stands with today until it is done. The editor makes one as it makes an event
  or a reminder, with a repeat, a notification, whose "Done" ticks it off without the app being
  opened, and the clock's alarm. They are the `VTODO`s of the app's own calendars, so they sync with
  kpui-backend, and those that Nextcloud Tasks, Tasks.org or Thunderbird wrote show and keep what
  else those put into them. A task that repeats is there once: ticked off it is due again the next
  time from today on, as Tasks.org does it, and a tick can be taken back. Android's own store knows no tasks, so
  on a phone without an account the first one makes a calendar "Tasks" of the app's.
  The home-screen widget shows those that are due.
- [x] **Birthdays** (`BirthdayCalendar`) of the contacts, once the user adds them under "Calendars" or
  in the menu: "Anna turns 30", or "Anna's birthday" where the contact has no year, each year on the
  day. Nothing is copied; what is corrected in the contacts is so in the calendar. They remind in the
  morning, or before, to find a present, can ring in the clock, stand in the widget and the search, and
  lead to the contact. On the phone they are read from its contacts, whichever account those are in
  (`AndroidBirthdays`), after asking for the permission; on the computer from the folder of kpui's
  contacts, or any folder `contacts` with vCards beside the calendar's (`StoredBirthdays`).
- [x] **Public holidays** (`HolidayCalendar`) of 33 countries, to switch on by name under "Public holidays",
  the device's own country first; Germany's states, Switzerland's cantons, the parts of the United Kingdom, and
  Alsace and Moselle have their own. Nothing is fetched: `HolidayPlaces` has the laws' rules (the 26th of
  October, the Friday before Easter, the first Monday of May, a day off for a holiday on a weekend), which
  were compared with the Python package `holidays` for 2024 to 2040. Each place is a calendar with a name, a colour and
  a reminder to set. Not in it are the countries whose holidays go by the moon, and the days off that
  a government moves by decree (Hungary, Latvia, Greece's first of May): a calendar from the web has those.
- [x] **The month on a phone's whole page** (`MonthDrag`): pulled down, or with a tap on the bar below it, the
  month fills the page and its days name their events instead of having dots; pulled up, or with a tap on a
  day, it stands over that day's list again. It follows the finger, and which of the two it was is kept. There and beside the
  day on a wide window an event that lasts for days is one bar across them (`CalendarGrid.week`), and a
  day with more than fits says how many are missing. A phone on its side has dots.
- [x] **To any day**: the month's name in the header opens the months of the year and the years on the
  month's page, a month's days on the week's and the day's; the date pickers in the editor lead there too.
- [x] **Several notifications**: up to five for an event, a line each in the editor, and "Custom…" for a
  time no list has, for notifications and for the alarm (`CustomLead`): a number of minutes, hours, days or
  weeks, up to four weeks before; for a whole day the days before and the time on that day. An event that becomes a
  whole day keeps them, the day before stays the day before.
- [x] **A colour of its own** (`EventColors`): an event or task shows in its calendar's colour or in one of ten
  others, chosen in the editor; for one time of a series too. Files name it as other programs do (`COLOR` of
  RFC 7986), so it syncs with them; on a phone it is the event's colour in the phone's calendars, for an
  account with colours of its own, like Google's, the closest of these.
- [x] **Once more, later** (`RemindLater`): a notification has a button that shows it again, in ten minutes
  for an event with a time, in an hour for a task or a whole day; pressed again, it puts it off again. On a
  phone that holds for the events of the phone's calendars too, of which Android reminds only once, and after a
  restart; on a computer the timer is set for it. An event that was moved, deleted or ticked off meanwhile
  stays quiet.
- [x] **Written in one line** (`QuickEntry`): a title that says when it is, "Dentist Friday 15:30 for 45 min" or
  "Training jeden Montag 18 Uhr", shows the day, the hours, the repeat and the place it means below the
  field, and a tap or Enter takes them out of the title and sets them. German and English, with the same reading of
  dates as the messages (`TextFinds`), more generous here: "Friday" alone is a day, "at 3" is in the
  afternoon. Nothing is set unasked, and a title that came with an event is left alone.
- [x] **A copy** of an event, a reminder or a task from its page, open in the editor for its day to be changed.
- [x] **Moved by hand** (`HoursDrag`): in the week and the day an event goes to another time or day under
  a finger that has rested on it, or under the mouse at once, by quarters of an hour; its lower edge
  sets the end, and a free place dragged over is a new event of that length. The hours scroll along near
  their edge, whole days move in the row above them. What it would become is shown before it is let go. Of a series the app asks which
  times are meant, and "Undo" takes a move back. The editor is the way to the same for the keyboard and
  for screen readers.
- Left out on purpose: invitations and guests, attachments, and time zones of single events in
  the editor; of tasks, which one belongs under which other, and priorities, which are kept but not
  shown, and tasks in a calendar file or in a calendar from the web. Which events ring in the clock is each phone's
  own.
- [x] **Run against a real calendar store** (an Android 11 emulator, 2026-12-23): single times
  changed and called off, a series split, moved and deleted with its exceptions, whole days, a
  rule the editor does not know, the notifications at their minute, and the clock ringing over the
  lock screen after another app had moved the event. The store finds a series' exceptions by
  the id a server gave it (`_sync_id`); in a calendar of the phone's own there is none, and the
  first exception made the other times disappear, so the app gives such a series one itself.
- [ ] Tried with a calendar that DAVx⁵ syncs.
- [ ] The sync on a phone: over USB or TLS, an hour's sync while the app is closed, and a
  reminder of an event that was written on the computer.
- [ ] In daily use on the S24 in place of the phone's calendar.

### W13 · Health

Added on 2026-12-23 at the maintainer's wish: a step counter that needs neither Google Play
services nor Health Connect nor an account. Its numbers stay on the phone. The same evening the
maintainer asked for "other health things, like screen time" beside the steps, so the step counter
became a page of kpui Health.

- [x] **The overview** (`health/` in `examples/apps`): today's steps, screen time, night and water, a
  card each, which the settings turn off one by one. The notification and the widget lead to the
  steps. `./gradlew :examples:desktop:runHealth` shows a made-up day.
- [x] **Screen time** (`ScreenTime`, `ScreenLog`): how long the phone was used in a day, by the hour,
  by the app and against the week, and how often it was unlocked. It is made from Android's own
  record (`UsageStatsManager.queryEvents`), with the usage access that kpui Settings asks for too
  (SE3). Two apps side by side count once. Android forgets its record after a few days: kpui reads
  it when it is opened and once a day (`ScreenTimeJob`), keeps the hours for two months, the apps
  for two weeks and the total for good. kpui's own apps, one package here, are told apart by their
  activity.
- [x] **The night**: the longest time without the phone between the evening and the next midday, three
  hours at least; looks of under two minutes do not end it. It is not called sleep, since nobody
  measured any.
- [x] **Water**: a tap for each glass, with a goal and the size of the glass.
- [ ] Next, if wanted: weight, a limit for the screen time with a reminder, the night over the weeks,
  a widget for the screen time.

- [x] **The steps** (`steps/` in `examples/apps`): the day's steps in a ring that closes at the
  goal, the distance and what is left, the steps of each hour, the week with the goal as a line
  across it, and the average, the row of days with the goal reached and the best day. A tap on a
  bar or the arrows show another day. In the settings the goal, the length of a step, counting on
  and off, and deleting everything. `SampleSteps` is a made-up person's for the desktop
  (`./gradlew :examples:desktop:runHealth`), the tests and the screenshots.
- [x] **Counting** (`StepLog`). Android's `TYPE_STEP_COUNTER` says how many steps there were since
  the phone started, so steps are the difference of two readings. A restart begins at zero again;
  what was walked between the start and the first reading counts, unless it is more than a person
  can walk in that time. Steps after a gap are spread evenly over it, also over midnight. The days
  and the reading they reach up to are written as one value, so that a process that ends at any
  moment loses nothing and counts nothing twice. Days keep their hours for two months and their
  total for good.
- [x] **Android** (`StepsAndroid.kt`): the sensor counts only while an app listens. "Count all day"
  keeps a foreground service of the type `health` for that, with a silent notification that shows
  the steps; it holds no wake lock, and the sensor keeps the steps for up to five minutes while
  the phone is awake and as long as it sleeps. The S24's sensor cannot keep them: it counts on
  while the phone sleeps, so it is asked anew when the screen turns on. Without the service the app listens while it runs and looks
  at the counter once an hour (`StepsJob`). It goes on after a restart and an update; the launcher
  sees to that too, since Android can lose the message about an update of the app that is the home
  screen (seen on the S24, two of four updates). Android 10 and later ask for "Physical activity"
  when the user first wants to count.
- [x] **Its own eyes** (`StepFinder`, `MotionSteps` on Android): the S24's two step sensors left
  out most of short walks (33 and 26 of 100 steps, silent for up to 38 seconds). So the steps are
  found in the accelerometer too, and of a walk the count that saw more of it holds. The
  "significant motion" sensor wakes the phone when it is carried, and a minute after the last step
  the accelerometer and the wake lock are off again. A walk on the S24: 159 of about 170 steps,
  the sensor 89. What shakes a phone in a hand or a car can look like a walk, so found steps count
  only within a minute of a word of the phone's own counter, and wait for it until then. A stricter
  rhythm would cost real steps: on the recorded walk the gaps differ by a fifth to a third. For a
  drive or a walk that counted wrong, `adb shell setprop log.tag.kpui-steps DEBUG` has the sensors
  written into a file on the phone (`StepRecorder`), which can be played back to `StepFinder`.
- [x] **On the home screen** (`StepsWidget`, `StepsWidgets` on Android): the ring with today's
  steps, the distance, what is left and the last seven days; in 2×2 cells the ring alone and in
  one row the number beside a small one, in light and dark. A tap opens the app. It is drawn when
  steps were written down, which is every few minutes at most, and when a day begins, never when
  it would say the same, and nothing wakes the phone for it.
- [x] No cloud backup (`allowBackup` is off for the example apps), which would send the steps to
  Google.
- Left out on purpose: calories (they need weight and age and are a guess all the same), the kind
  of movement (Google's activity recognition), and other apps' steps.
- [ ] On a phone: whether its sensor gives what is expected here (`adb shell dumpsys sensorservice`),
  a walk counted by hand and beside the maker's own counter, a night with the screen off, a restart,
  and a day later the service still there.
- [ ] What it costs of the battery over a day, with "Count all day" on and off.
- [ ] In daily use on the S24.

## Not planned

RCS (no API for apps other than the system's), visual voicemail, call recording (Android does
not let apps record calls), a camera that matches Samsung's (W6 says why), and cloud backup of
photos to any company's servers.

## How each item is checked

Every item has tests in `examples/apps` (headless, phone width, virtual clock) against made-up
sources, new screenshots where the look changes, and a check on the Galaxy S24 with the
maintainer's own photos, messages and calls. The roles are taken only when the item that needs
them is checked, and given back to Samsung's apps afterwards until the maintainer decides to
keep kpui's. Messages and calls are checked with a second phone or SIM, never by sending to
people who did not ask for it. What was hard goes into FEEDBACK.md; frame times are measured
with a release build, as for the launcher.
