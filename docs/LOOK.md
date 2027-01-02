# The kpui look

The default apps (phone, messages, chat, gallery, contacts, launcher) should be
recognisable as kpui at a glance, the way a ripple says Material or frosted glass says iOS.
This page records the look that was chosen and the directions that were tried and dropped, so
the work can be picked up later. The apps have it today ("Where it stands" below), and
`kpui-components` brings the shape and the motion for anyone's theme.

## The signature: the drop ("Tropfen")

Every surface has three rounded corners and one nearly square corner, the top-right one:

```kotlin
rounded(r, 4.px, r, r)   // topLeft, topRight, bottomRight, bottomLeft
```

with `r` around 14–20 px depending on the size of the surface (keys and tabs about 16 px, the
call button 20 px, cards 14 px). Buttons, keys, cards, the chosen tab and text fields use it.
Round things that are round for a reason (avatars, the backspace key's touch area) stay round.

Why this shape: the name has a sharp part and a soft part, the "k" and "pui". The square corner
is the "k", the rounded ones are the rest. It is unusual enough to be noticed, and it still
sits well next to the launcher, whose icons and folders are round. It needs no new drawing
code: per-corner radii already work on every renderer.

## Size: small, like the name

kpui is written in lower case, and its controls follow: a little smaller and quieter than the
platform's usual ones, with more air around them instead of bigger blocks. As a guide, about
one step below what the first try on the phone used:

- buttons, text fields and the rows of a menu 44 px high on the phone (instead of 48–64), keys of
  a dial pad about 56 px;
- the call button about 56 px high and narrower, the tab bar about 56 px;
- corner radii scaled with it, about 14–20 px;
- titles about 24 px, body text 15 px.

Touch targets still stay at least 44 px: where a control is drawn smaller, its touch area is
not. On the desktop the existing `controlHeight` of 32 px already fits.

## Type

Light rather than heavy. Text in `Normal` weight, titles and labels in `Medium`, no bold
display numbers, no uppercase titles. Titles about 24 px (see Size). The platform's UI font for now.

## Colour

What people are used to, not a brand colour:

- Light: an off-white window (`#F4F4F2`), white surfaces, near-black text (`#111111`).
- Dark: a near-black window (`#111111`), dark grey surfaces (`#1F1F1F`), white text.
- One calm accent: kpui's green, `#246F45` with white on it in light themes and `#4CB87A`
  with `#0A1F14` on it in dark ones (`KpuiGreen` and `kpuiThemes()` in the apps' `Common.kt`;
  the first green, `#2E8B57`, stayed under 4.5:1 for text). In the phone app it marks calling
  (the call button, outgoing calls); other apps may pick another calm accent, never a loud one.
- The chosen tab is a neutral raised block in the drop shape, not a coloured one, in the bar at a
  phone's foot and in the rail that takes its place on a low or wide window (`navigationFrame` in `Common.kt` puts
  an app's pages into the one or the other).
- Red only for what is wrong or missed (`palette.danger`).

### The user's own shape and colour

That is the look as designed, and what everybody gets who changes nothing. Whoever wants another
picks it once for all apps, in the settings app or the launcher's settings under "Shape and
colour": the shape (drop, round, pill, square, leaf, or Material 3, which brings its own surfaces
along) and one colour (nine by name, or any hue). `AppLook` in the apps' `Look.kt` holds both; open apps change right away.

For an app that means:

- Cut surfaces with `drop(radius)`, never with a drop written out, and fill with
  `theme.palette.accent`, never with a colour of the file's own. Then it follows by itself.
- A sheet at the foot of the screen takes the shape as a button does, at its two upper corners: the
  component `sheet` by itself, a panel like it with `sheetCorners()`.
- Make its themes with `kpuiThemes` or `AppThemes`, not `Themes`; `Follows` says how much of the
  look they take (a page over a picture or a wallpaper keeps its surfaces).
- An app in a package of its own asks `LookProvider` (`content://dev.kpui.examples.gallery.look`)
  for the choice and watches it, as the keyboard does (`KeyboardLook`).
- The apps that are released as APKs of their own do so by themselves
  (`LookFollower`): they ask the APK with all apps and the released launcher. Their page "Shape
  and colour" (`LookView`), where the user can also turn that off, is in the menu of the app's icon and
  behind "Additional settings in the app" on Android's page about the app. A new one needs
  only `LookActivity` in its manifest.
- On a desktop with kpui's shell (`examples/shell`) the apps of `examples/desktop` have the shape
  and the accent picked in its settings (`ShellLook`), until the page "Shape and colour" in the
  settings app says otherwise.
- A colour that means something stays: calling is green and hanging up red whatever the accent.
- Every shade passes 4.5:1 on both windows (`AppColor.of`, `LookTest`). So a yellow is ochre on
  a light page and a red is a light one on a dark page.

### A glow in the colour of what heads a screen

Where one strongly coloured thing heads a screen, the background behind it takes a faint wash
of that thing's own colour: strongest right behind it, fading into the window colour within
about twice its size. The thing itself stays flat. Samsung's contact editor shows a coloured
avatar without it (the "M" sits on plain black); a profile header with the avatar's blue
fading into the dark window is the look wanted.

- `headGlow` (`Common.kt` in examples/apps) draws it: on a contact's page, the call screen, the
  page about a chat, and an app's page in the settings. Other places it fits, not only behind
  circles: wherever a screen has one picture or colour that says what it is about.
- The colour comes from that thing: the hue of an initial, the dominant colour of a picture
  (`Image.mainColor`, worked out once for each image, not per frame). A grey picture gives none,
  and then there is no glow.
- Low opacity (roughly 15–25 % in dark, less in light), so it reads as light, not as a
  gradient fill; this stays clear of the purple-blue gradients avoided below.
- Only once per screen, for the one large thing at its head; never for items in lists.
- It scrolls away with the thing it belongs to, and lies under the top bar, which has no
  background of its own.

### The top is the page's

No app has a bar at its top, neither one of a colour of its own nor a shade that dims what passes
below it. The top is open, as the weather's is: what the page shows runs on up under the phone's
status bar as it is, and only what one needs at any place of the page floats over it, each part on
its own: the buttons, the search field, on a page behind the first one its title.

- `underTop` (`kpui-components`) builds it: the screen reaches up behind the status bar, the bar
  lies over the content, and the content's scroll container begins at the window's top and
  leaves the room of both at rest (`pt(room)`). A `topBar` in it has its parts float by itself; a
  bar built by hand uses `topTitle`, `topHeading { }` and `topActions { }`.
- The name of an app ("Calendar", "Photos") belongs to its page: `topTitle` stands at the top left at
  rest, goes up with what is scrolled and fades out before it reaches the clock. It says where one
  is when the app opens; after that the content does. Nothing passes behind it, so it has no
  ground and no words ever lie over others.
- An app whose first page is searched (below) has no name there: the search field stands in its
  place, in one row with the buttons (`searchTop` in `examples/apps`). A name over the field left
  its row nearly empty, and the field's placeholder says it again ("Search notes").
- The title of a page behind the first one stays (`topHeading`), since there one wants to see
  which album, person or folder is open: in one pill with the way back, not beside it, so that the
  two read as one thing.
- The buttons stand together on one ground (`topActions`), the search field beside them on another. Both
  and a title that stays are cut in the shape the user picked, the drop unless told otherwise
  ("The user's own shape and colour"). Every such ground, called a pill here whatever its corners,
  has the surface colour, opaque, since words that shine through would mix with its own, and an
  edge (`floatingEdge()`): a hairline, on a light page a little stronger and with a soft low
  shadow, since the cards that pass below are white too. All of it stands 12 px from the window's
  edges. The one filled button of an editor ("Save") needs no pill around it.
- Four buttons are the most in a pill, the menu included; what is rarer goes into the menu. A menu
  is there only where it holds something.
- A search field stands in the bar where searching is how one gets about in the app (files, notes,
  messages, chats, contacts, calls, settings): on the first page in the row of the buttons, where
  the app's name would be, and on a page behind it, which has a title that stays, in a row of its
  own under that. Where one looks through the page itself first (a calendar, photos, a document),
  search is a button that opens a page with the field in the bar.
- Only behind the status bar lies a shade, of the page's own colour or of what heads the page (the
  sky of the weather, black behind a photo), so that the clock and the signs can be read: 80 % of
  it at the window's edge, about 70 % behind the clock (4.5 to 1 at the least, over black or
  white), and gone 44 px below the status bar. It is one long fade, eased at both ends. A nearly
  opaque one that ended within 20 px lay over a picture like a strip of fog. The Android host
  reads the colour there and gives the status bar light or dark signs to match. A screen whose bar
  is placed by itself, over a picture or a map, lays `topShade` there.
- What says something once (what's new, a missing permission) begins below the bar and stays;
  what belongs to the page (a line above a list, the time above the cities) scrolls with it.
- The pages behind an app's first screen have the same top: an event, an editor, a trash, a
  search, the settings. On a page with a colour of its own, as a coloured note, the shade has that
  colour. A search keeps its field, and what narrows it, in the bar; what it found runs on under
  both.
- A page whose content does not scroll from its top (a month, a dial pad, a framed log) keeps its
  bar on the page's colour; that is the same look standing still. A camera has no page: its
  picture fills the whole screen, and what works it floats over the picture.
- The room of the bar is a padding, and an element has one: a second `pt` on it takes the room
  away. The clock's large time lay under its title that way; what has a padding of its own goes
  into a box of its own.
- Buttons beside each other stand on one line by their middle, also where one is smaller
  (`itemsCenter()`, which `topActions` has). A sign is drawn around the middle of its grid of 24.
- The foot is the page's too. What scrolls to the window's foot runs on behind the system's three
  buttons and fades into the page's colour, from 16 px above them to that colour alone where their
  signs begin; with gestures it shows to the edge. `overflowYScroll` and the lists do this by
  themselves: a page only has to end at the bar, without a border, a round corner or a box of
  another colour around what scrolls.
- Above a bar of the app's own that stays (tabs, a message's field, the actions for chosen photos)
  what scrolls ends there, and does not run on behind it: the bar has no colour of its own, and
  its signs would stand on what passes below them. It fades into the page's colour over the last
  24 px instead of being cut: `fadeFoot()` on the scroll container or the list. The fade is there
  only while something is below, so the last row stands whole. Such a bar needs no line above it.
  Where the bar goes (the keyboard is up, the app has no tabs) the rule above takes over by itself.

## Motion: nothing just pops up

Added 2026-12-19 by the maintainer. Everything that appears above the content comes in and goes
out with real motion: dialogs, menus and context menus, tooltips, sheets and drawers, the command
palette, the editor's completion popup, the text toolbar, snackbars, and an app's own overlays
such as a launcher folder. None of them may switch between "there" and "not there" from one
frame to the next. At the same time the motion has to feel natural: people should notice that
the app feels smooth, not that something is being animated.

What "natural" means here:

- **Short.** Nobody waits for a popup. Coming in takes 100–250 ms depending on how large the
  thing is and how far it travels; going out is quicker, about two thirds of that, because
  whoever closes something is already looking elsewhere. Values to start from:

  | What | In | Out | How it moves |
  | --- | --- | --- | --- |
  | Tooltip | 100 ms | 75 ms | fades only |
  | Menu, context menu, completion popup, text toolbar | 150 ms | 100 ms | fades, and unfolds from 95 % out of the side it hangs from |
  | Dialog, command palette | 200 ms | 150 ms | fades and grows from 96 % around its middle; the scrim fades with it |
  | Page over the whole window | 200 ms | 150 ms | fades only |
  | Sheet, drawer | 250 ms | 200 ms | slides from its edge; the scrim fades with the distance |
  | Snackbar | 200 ms | 150 ms | slides up from the bottom edge and fades |

- **From where it belongs.** The motion says where the thing comes from: a menu out of its
  button (one opened below moves down, one flipped above moves up), a context menu out of the
  point that was pressed, a sheet out of its edge, a dialog in the middle of the window. Nothing
  flies in from a side that has nothing to do with it.
- **Soft landing, quick exit.** Coming in eases out: fast at first, slowing into place
  (`Easing.EaseOut`). Going out speeds up as it leaves (`Easing.EaseIn`, the same curve run
  backwards). Linear motion only where a finger drives it.
- **Calm.** No bounce, no overshoot, no elastic snap, nothing that spins, flips or zooms from
  nothing. Apart from sheets and drawers, which travel their own size, a popup moves a few
  pixels at most or grows from a few per cent below its size; most of what the eye takes in
  is the fade.
- **Interruptible.** Closing something that is still opening turns it back from where it is,
  and opening it again while it closes does the same. It never jumps to the end or starts over
  (`animate` already glides on from the current value).
- **Follows the finger.** A sheet that is dragged stays under the finger, and when the finger
  lifts it carries on at the finger's speed, closing or settling back, instead of starting a
  fixed timer.
- **Never in the way.** Motion never delays input. A popup takes presses and keys from its first
  frame; focus moves into it at once and back at once when it closes; a popup on its way out
  takes no input at all, so a press goes to what is below it, and a second press on a menu's
  button while the menu closes opens it again. Tests do not wait for motion unless they test it
  (`VirtualClock`).
- **Less motion when the system asks for it.** When the user turned animations down (Android's
  "Remove animations", that is an animator duration scale of 0; `prefers-reduced-motion` in the
  browser; GNOME's animations switch), popups only fade, in about 100 ms, or appear at once
  when the scale is 0 (`SystemAppearance.motion`, which the hosts set).
- **Cheap.** Only opacity, offset and scale change from frame to frame; the content is laid out when it
  opens, not again in every frame of the motion, and the motion allocates nothing per frame (the
  rule for hot paths in `AGENTS.md`).

A scale reads more naturally than an offset for what opens out of something (a dialog growing
from 96 %, a menu unfolding from its button), so menus and dialogs grow (`PopoverMotion.grow`);
`shift` stays for a popup of one's own that should travel instead.

### Where motion stands

- Screens pushed and popped with `Nav` slide (260 ms, `Nav.SLIDE_MILLIS`); popups should feel
  like part of the same family.
- Every popover comes in and goes out (roadmap I3b, done 2026-12-19): `PopoverMotion` in
  `kpui-core` is the motion of one popover (`fade`, `shift`, `grow`, `slide`, `None`), `Theme.motion`
  in `kpui-components` holds the table above for tooltips, menus, dialogs, sheets and pages, and a
  popover that was told nothing fades out of its anchor's side. A popup's hitboxes are in
  place from its first frame; on its way out it is a picture that takes no input.
- What a finger lets go of goes on at the finger's speed on a `Spring` (2026-12-23):
  `animate(target, Spring(), held = dragging, velocity = speed)` for an app's own panels, and
  kpui's sheets, drawers, pagers and standing sheets by themselves. It never swings past its target, turns
  round without a jerk when the target changes, and is on its way in the first frame after the
  finger lifted. A spring's time runs until it is a thousandth from its target, so one of
  320 ms looks as quick as an ease-out of 240 ms: take about four thirds of the times above.
  What opens by a tap keeps its `Easing`; springs are for what fingers move.
- The system's wish for less motion is read on Android (an animator duration scale of 0), in
  the browser (`prefers-reduced-motion`) and on the JVM desktop (GNOME's and macOS's
  switches). The native desktop host (SDL) and Windows do not read theirs yet.
- An app's own overlays that are not popovers have to bring their own motion, as the launcher's
  folder does (a finger lifts an app out of it and goes on over the pages, and a press in a
  popover ends there). A floating `snackbar` is a popover and comes and goes with
  `Theme.motion.floating`; one that is laid out in a column of bars (`floating = false`) only
  fades in, within 150 ms, and is gone at once.
- Growing (2026-12-20): what grows is drawn into a layer of its own at its size and that
  picture is scaled around the point that stays put (`Scene.pushLayer(opacity, scale, x, y)`);
  Skia and Android scale the canvas, the GPU renderers sample the layer's texture. Only the
  picture grows: its box and hitboxes are in place from the first frame.

## Tried and dropped

The four directions were drawn as phone screens first (design canvas, not in the repository):

- **Chamfer ("Fase")**: the top-right corner cut off at 45°, no rounding, no shadows, a signal
  orange, bold grotesque type. Tried in the phone app on the phone. Dropped: it clashes with
  the round launcher, and bold type plus orange felt too loud.
- **Grid ("Raster")**: a visible 8 px grid, hairlines, crop marks at the corners, monospace
  labels. Needs the renderer to draw patterns; too technical for everyday apps.
- **Status line ("Statuszeile")**: an editor-like status line at the bottom of every app and a
  command palette instead of menus. Kept in mind for the code editor (track E), not as the look.
- **Ink ("Tinte")**: e-ink black on paper, greys as dot patterns. Needs patterns, and too
  austere for the everyday apps.

Avoided on purpose in all of them: purple-blue gradients, frosted glass, soft drop shadows,
rounded cards with a coloured left border, emoji as icons.

### The site is two looks, on purpose

The project's site keeps to that list everywhere but on its start page. The guides, the
components' pages and the guide to the apps (`site/style.css`) are flat as the apps are:
hairlines, no shadow, no blur behind the header, the accent only as a colour of words, and every
colour of words at 4.5:1 or more against each ground it stands on. The start page
(`site/landing.css`) is an advertisement, a night on Isle's island: its bar is frosted over the
film and what can be pressed glows in the hour's colours. That is the web's way of lifting
things and stays there; it is no model for an app's screen.

## Where it stands

Every default app has the look. The shape is `Metrics.cornerStyle` in `kpui-components`, the
drop one of five; the apps' colours are `kpuiThemes()` in `Common.kt` and their shared helper is
`drop(radius)`. What the user picks instead is `AppLook` (`Look.kt`, "The user's own shape and
colour" above). What each app was missing on the way is in [DESIGN-ROADMAP.md](DESIGN-ROADMAP.md),
which is done, and the rules for new screens are in [DESIGN-STANDARDS.md](DESIGN-STANDARDS.md).

## Next steps

1. Done: `Metrics.cornerStyle` is the shape of a theme, the drop one of five.
2. Done: buttons, fields, cards, menus and dialogs take it from there.
3. Done: one shared theme for the default apps, `kpuiThemes()`; each app keeps only its accent.
4. Done: every app is over, the launcher and the keyboard too.
5. Done: a glow in the colour of what heads a screen (above).
6. Open: an app icon or logo from the same shape: a drop with the "k" in it.
