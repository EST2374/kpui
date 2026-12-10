# The kpui look

The default apps (phone, messages, chat, music, gallery, contacts, launcher) should be
recognisable as kpui at a glance, the way a ripple says Material or frosted glass says iOS.
This page records the look that was chosen and the directions that were tried and dropped, so
the work can be picked up later. Nothing here is implemented in `kpui-components` yet.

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

- buttons and text fields about 40 px high on the phone (instead of 48–64), keys of a dial
  pad about 56 px;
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
- One calm accent: green `#2E8B57` with white on it. In the phone app it marks calling (the
  call button, outgoing calls); other apps may pick another calm accent, never a loud one.
- The chosen tab is a neutral raised block in the drop shape, not a coloured one.
- Red only for what is wrong or missed (`palette.danger`).

### Later: a glow in the colour of what heads a screen

Issue #174.

Where one strongly coloured thing heads a screen, the background behind it takes a faint wash
of that thing's own colour: strongest right behind it, fading into the window colour within
about twice its size. The thing itself stays flat. Samsung's contact editor shows a coloured
avatar without it (the "M" sits on plain black); a profile header with the avatar's blue
fading into the dark window is the look wanted.

- Where it fits, not only behind circles: a contact's or profile's avatar, the call screen,
  the cover art in the music player, a photo opened in the gallery, an app's icon in a detail
  page. Wherever a screen has one picture or colour that says what it is about.
- The colour comes from that thing: the hue of an initial, the dominant colour of a picture
  (computed once when the image is decoded, not per frame).
- Low opacity (roughly 15–25 % in dark, less in light), so it reads as light, not as a
  gradient fill; this stays clear of the purple-blue gradients avoided below.
- Only once per screen, for the one large thing at its head; never for items in lists.
- Needs a radial (or soft-edged) gradient the renderers can draw (Skia, Android, the GPU path);
  check whether `Scene` has one before adding it.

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

## Where it stands

A first try lives on the branch `feat/fase-theme-phone`, the phone app only: the drop as a
local helper `drop(fill, radius)` in `PhoneView.kt`, the colours above in `phoneThemes`.

## Next steps

1. A metric in `Metrics` for the shape (the radius and which corner stays square), so the
   drop is a theme value rather than a call in each app.
2. The components (`button`, `textField`, cards, tabs, switches) take it from the theme.
3. One shared theme for the default apps with the colours above; each app keeps only its
   accent.
4. Move the apps over one by one, the launcher last; check each on the phone, light and dark.
5. An app icon or logo from the same shape: a drop with the "k" in it.
