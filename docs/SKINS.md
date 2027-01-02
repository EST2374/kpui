# Skins: another look for an app, as data

A designer can give one of the apps another look and another arrangement, and its user picks it
while the app runs. What the app does stays the same. The engine is the module `kpui-skin`, and four
apps are on it: the calculator, the phone, the notes and the launcher (`examples/apps`,
`calculator/CalculatorSkins.kt`, `phone/PhoneSkins.kt`, `notes/NotesSkins.kt` and `launcher/LauncherSkins.kt`).

![The calculator's own look, its four skins and the page they are chosen on](images/calculator-skins.png)

![The calculator's other screens: the scientific keys, the converter and the programmer's mode in the skin Pocket, the history in Till roll, the scientific keys in groups in Numpad, and Pocket with the phone on its side](images/calculator-skins-modes.png)

![The phone's own look and its skins Paper, Handset and Board: the dial pad above, a call below](images/phone-skins.png)

![The notes' own look and its skins Paper, Dock and Index: the list above, an open note below](images/notes-skins.png)

![The launcher's own look and its skins Paper, Rail and Mono: the home screen above, all apps below](images/launcher-skins.png)

![The sample Workbench, a calculator skin with pictures: the calculator, the same on a small phone, its scientific keys, and the question whether to add it](images/calculator-skin-pictures.png)

A skin is a JSON file, or a ZIP file with that and its pictures. There is no code in it and no address,
so a skin from a stranger can look bad at worst, and the validator keeps it from being unusable.

This is not `AppLook` (`docs/LOOK.md`): that is one shape and one colour of the user's for all apps.
A skin belongs to one app and brings a whole look. The app's own look follows `AppLook` as
before, a skin does not.

## Three layers

| Layer | In the calculator | Who may change it |
| --- | --- | --- |
| **Core**: state and actions | `CalculatorModel`: `expression`, `history`, `press("=")`. It knows nothing of skins | The app |
| **Contract**: names for what is shown | `CalculatorContract`: slots (`keypad.equals`), each with a role, a sign and the words for a screen reader | The app, with a version |
| **Skin**: the look | A manifest: colours, styles, icons, arrangement | Anybody |

The app says once what each slot shows and does, and the engine draws the whole screen from the
skin's arrangement:

```kotlin
private val basic = CalculatorContract.basic.bind {
    result shows { model.preview.orEmpty() }
    historyButton does { model.historyOpen = !model.historyOpen }
    primary draws { look -> expression(look) }
}

override fun render() = surface(look) { col(); skinned(basic, look.worn) }
```

`bind` fails when a slot was forgotten, and names it. A skin can never name an action, only a place
for a slot, and the signs and a screen reader's words belong to the app: a skin that could write
"+" on the minus key would change what the app does.

**The app's own look is a manifest as well**, in the same format (`OWN_LOOK`). Whatever a skin leaves
out, and whatever is wrong in one, comes from there, so there is no second code path for it.

### The kinds of slot

| Kind | What it is | In the calculator |
| --- | --- | --- |
| `value` | A line of text. One too long ends in an ellipsis; one that is wrong looks like it | `display.result` |
| `action` | A button, with a sign or an icon | `keypad.equals`, `tools.backspace` |
| `toggle` | A button that is on or off | `tools.history` |
| `area` | A part the app draws itself, in the look it is given | `display.primary`, `history.list` |

The app says more about a slot where it has to, and a skin need not know:

- **Colours that no skin changes**, and a button to keep away from: a phone's answer key is green and
  never within 24 pixels of the one that declines.
- **A word** besides the sign or the icon: "Mute" under the microphone, "ABC" on the 2. The app writes
  it, and may write another as things change ("Galaxy Buds" in place of "Speaker"). The skin says
  where it goes, or leaves it out. A screen reader has the button's name in any case.
- **Not always there.** A button that is not there leaves its place empty, so that nothing around it
  moves. A few slots give up their room (`dial.sim` on a phone with one SIM): those are listed below.
- **One part for many keys.** `science.keys` shows the scientific keys in groups, one row at a time. An
  arrangement has either that part or each of its keys in a place of its own.
- **Parts inside a part.** An area may have roles of its own for what the app draws in it, as the cards in the
  list of the notes. A skin styles them like any other, and the validator reads them on each other.
- **In place of another.** With a second call, "Merge" is where "Add call" was. A skin arranges the
  one that is always there, and the other comes by itself.

## The manifest

```json
{
  "format": 1,
  "app": "calculator",
  "contract": 1,
  "id": "com.example.pocket",
  "name": "Pocket",
  "author": "Somebody",
  "version": 1,
  "tokens": {
    "colors": {
      "light": { "window": "#f4f4f2", "accent": "#246f45", "onAccent": "#ffffff", "glass": "#b9c2a8", "ink": "#1d2118" },
      "dark": { "window": "#1e1c1b", "accent": "#f2c230", "onAccent": "#1e1c1b", "glass": "#b9c2a8", "ink": "#1d2118" }
    },
    "sizes": { "gap": 8, "edge": 14, "keyCorners": 28 },
    "icons": { "tools.backspace": "M8.5 5.5H20v13H8.5L3 12z" },
    "corners": "round",
    "font": "sans"
  },
  "styles": {
    "glass":    { "fill": "glass", "radius": 10 },
    "display":  { "text": "ink", "size": 44, "font": "mono" },
    "result":   { "text": "ink", "size": 24, "font": "mono" },
    "digit":    { "radius": "keyCorners" },
    "operator": { "fill": "#6b4a35", "text": "#ffffff", "radius": "keyCorners" },
    "equals":   { "radius": "keyCorners", "weight": "bold" }
  },
  "screens": {
    "basic": [{ "root": {
      "column": [
        { "column": [{ "slot": "display.primary", "weight": 1 }, { "slot": "display.result" }], "style": "glass", "pad": [8, 16], "weight": 1 },
        { "row": [
          { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" },
          { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.look" }
        ] },
        { "grid": [
          ["keypad.clear",   "keypad.brackets", "keypad.percent", "tools.backspace"],
          ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9", "keypad.divide"],
          ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6", "keypad.times"],
          ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3", "keypad.minus"],
          ["keypad.sign",    "keypad.digit.0",  "keypad.point",   "keypad.plus"],
          ["keypad.equals",  "keypad.equals",   "keypad.equals",  "keypad.equals"]
        ], "gap": "gap", "weight": 2.3 }
      ],
      "gap": "gap", "pad": "edge"
    } }]
  }
}
```

Only `format`, `app`, `contract`, `id` and `name` are needed. `version` counts up with every change
that is given to others. Without `screens` a skin is **stage 1**, other colours and shapes on the
app's own arrangement; with it, **stage 2**.

**`tokens`** are named once and used in many places.

| Part | Values |
| --- | --- |
| `colors` | `#rrggbb` without transparency. `window`, `surface`, `text`, `textMuted`, `accent`, `onAccent` and `danger` are the theme's and colour the app's menus and dialogs too; any other name is the skin's own. What is left out of the seven, and pressed surfaces, borders and the like, is worked out. With one of `light` and `dark` only, it holds in both modes |
| `sizes` | Numbers of pixels by name |
| `icons` | SVG path data on a grid of 24 × 24, by the slot whose icon it is, or the name of a picture ("With pictures" below) |
| `corners` | `round`, `drop`, `pill`, `square`, `leaf` |
| `font` | `sans`, `serif`, `mono` |

**`styles`** say how the slots of a role look, and the skin's own boxes by names of its own. Each has
`fill` (`"none"` for none), `text` and `border`, a colour or the name of one; `size` and `radius`, a
number or the name of one; `weight` (`light`, `normal`, `medium`, `semibold`, `bold`); `font`,
`corners`; and `align` (`start`, `center`, `end`). What a style leaves out is as the app has it.
The buttons have some more:

| Field | Values |
| --- | --- |
| `face` | The size of the part that has the colour, with the sign in the middle: a round key of 64 with its word under it. `"none"`: the whole slot is the button |
| `word` | `under` or `beside` the sign, or `none` |
| `fillOn`, `textOn` | The colours of a toggle that is on. Without them it has the accent's |
| `stroke` | How thick the lines of its icon are |

`"floats": true`, for a button or a box, draws the fine edge and the low shadow of what lies over a page, in
place of a `border`.

**On the wallpaper.** The launcher lies on a picture of its user's. A skin covers it with a `fill` for `home` and
`drawer`, or lets it show (`"none"`), and has two things more for that:

- **Three colours that go by what is behind them**: `ink`, white on a dark wallpaper and nearly black on a light
  one; `inkMuted`, a little paler; and `veil`, the other way round, for what `ink` is read on.
- **`alpha`**, from 0.05 to 1: how much of what is behind it a `fill` covers. Two numbers, `[0.16, 0.32]`, are
  for a dark wallpaper and for a light one. A style with a `fill` of its own and no `alpha` is solid.

Nobody can measure a word on a picture beforehand. So a colour of the skin's own is checked as it is drawn there,
and is black or white where it could not be read. What a skin covers is measured like everywhere else.

The word itself has a role of its own for its colour and size (`caption`, `letters`, `callWord`).
Where a skin leaves the arrangement to the app, `face`, `word` and the button's shape come with the
app's arrangement as soon as it stands in for the skin's own, and the `align` of a line with them: a
round key needs the room it was made for.

**`screens`** have a list of arrangements for each screen: one without `when`, one with
`"when": "wide"` for a window wider than it is high, if the app has such a one, and one with
`"when": "short"` for an upright one lower than 700 pixels (790 while something is there that is not
always, such as a second call). A skin without a short one is measured with its usual one on the
smallest phone. A list or a page scrolls, so its usual arrangement is for a window of every shape, and two
more are possible: `"when": "low"`, while the keyboard leaves less than 240 pixels of a phone on its side and
only what is typed with has to be there, and `"when": "beside"`, for a list in the narrow half of a tablet. A
skin without them gets the app's there. An arrangement may have `styles` of its own beside its `root`, by the same names and with the same
fields. They go over the skin's and hold in that arrangement only: smaller signs where there are
more keys.

An arrangement is made of seven things:

| Part | What it is |
| --- | --- |
| `{ "column": [...] }`, `{ "row": [...] }` | A box with others in it; may have `gap`, `pad` and a `style` |
| `{ "grid": [[...], ...] }` | Cells of the same size. A name in neighbouring cells is one slot over all of them, `null` an empty cell; may have `gap` and `pad` |
| `{ "slot": "..." }` | The place of a slot. Each is there once |
| `{ "page": "...", "top": {...}, "bottom": {...} }` | The place of an area that scrolls, and boxes that lie over its upper and its lower end |
| `{ "image": "screw.png", "width": 18, "height": 18 }` | A picture to look at ("With pictures" below) |
| `{ "space": 1 }` | Nothing, with a weight |

A `weight` is a part's share of the room along its box; without one it takes what it needs. `pad` is
one number, `[top and bottom, sides]`, or `[top, right, bottom, left]`. A slot, a box and a grid may
have a `width` and a `height` in pixels instead of a share.

A `page` runs on under what lies over it, and behind the phone's status bar where it is at the top of the
screen. `top` and `bottom` are parts like any other, each with a `height`; the content begins and ends clear
of them, and can be touched between what is in them. A button there needs a fill, its own or that of a box
around it, since words pass below. A line of text in `top` without one goes up with the content. A skin that
wants fixed bars does without `page`: a column with the bar, the area with a `weight`, and the next bar.

An area whose content may stand in columns has them from `"columns": 2` beside its `slot` or `page`.

### With pictures

A skin with pictures is a ZIP file:

```
manifest.json
assets/walnut.jpg
assets/ivory.png
```

The manifest calls a picture by its name without the folder, `"walnut.jpg"`: letters, digits, dots, hyphens and
underscores, and `.png`, `.jpg`, `.jpeg` or `.webp` at the end. An archive of a folder with all that in it is as
good. There are three places for one:

- **Behind something.** A style has `"image"` beside its `fill`, and `"fit"` if it is not to `cover` the box:
  `contain` shows all of it, `stretch` pulls it to the size of the box. The picture lies on the `fill`, inside
  the border and the corners. The `fill` has to be a solid colour in the same style, for it is what is seen
  where the picture is clear, until it is loaded, and if it is ever lost. A style that says another `fill` and no
  `image` is without the picture of the one it goes over, and so is a toggle that is on with a `fillOn`.
- **By itself**, as a part of an arrangement: `{ "image": "screw.png", "width": 18, "height": 18 }`, with a `fit`
  as above. It takes a `weight` or its size along its box. Nothing can be done with
  it, and a screen reader does not name it.
- **As an icon**, under `icons`. Only its shape counts, what is opaque in it: the colour is that of the text, as
  with any other icon, so that it is as easy to see. It needs clear parts around it.

A home screen with a picture for `home` has a wallpaper of the skin's own.

**The limits**: 4 MB for the file and 8 MB once it is unpacked; 24 pictures of at most 2048 × 2048, and 8 million
pixels in all of them together, since an unpacked pixel takes four bytes whatever the file is like. Pictures that
move, SVG files and fonts are not taken.

[`docs/skins/workbench`](skins/workbench) is a sample for the calculator with all of the first two kinds. It is
zipped with `cd docs/skins/workbench && zip -r ../workbench.zip .`, and its pictures were drawn for it by a
program, so that anybody may use them.

### What the calculator has

Six screens. A skin may arrange any of them; the others keep the app's arrangement, in the skin's
colours, corners and sizes.

| Screen | When it is seen | Arrangements besides the usual one |
| --- | --- | --- |
| `basic` | What the calculator opens with, on a phone held upright | |
| `scientific` | The same with the scientific keys | `short` |
| `sideways` | The phone on its side, always with the scientific keys. Its usual arrangement is for a wide window | |
| `history` | All that was calculated | `wide` |
| `converter` | Units: 2.5 km in miles | `short`, `wide` |
| `programmer` | Whole numbers in four bases | `wide` |

What is on them, by role:

| Role | Slots | Where |
| --- | --- | --- |
| `display` | `display.primary`, what is typed | `basic`, `scientific`, `sideways`, `history` |
| | `convert.value`, the number to convert | `converter` |
| | `programmer.typed` | `programmer` |
| `result` | `display.result` | With `display.primary` |
| | `convert.result` | `converter` |
| `note` | `display.angle`: "DEG" while angles are in degrees. May be left out, and gives up its room | `scientific`, `sideways`, `history` |
| `history` | `history.list`, the last calculations above what is typed. May be left out: the history has a page | `basic` |
| | `history.page`, with the button that clears it | `history` |
| `tool` | `tools.history`, `tools.converter`, `tools.programmer`, `tools.backspace`, `tools.feedback` | All |
| | `tools.scientific` | All but `sideways` and `programmer` |
| | `tools.look`, the way to another skin | `basic`, `scientific`, `sideways`, `history` |
| `digit` | `keypad.digit.0` to `keypad.digit.9`, `keypad.sign` | All but `history` |
| | `keypad.point` | The same without `programmer` |
| | `keypad.hex.a` to `keypad.hex.f` | `programmer` |
| `operator` | `keypad.divide`, `keypad.times`, `keypad.minus`, `keypad.plus` | All but `history`. The converter does without, so a skin may leave them out there |
| | `keypad.brackets`, `keypad.percent` | The same without `programmer` |
| `clear` | `keypad.clear` | All but `history` |
| `equals` | `keypad.equals` | All but `history`. May be left out in `converter` |
| `function` | `keypad.second`, `keypad.hyp`, `keypad.angle`, `keypad.pi`, `keypad.e`, `keypad.rand`, `keypad.sin`, `keypad.cos`, `keypad.tan`, `keypad.ln`, `keypad.log`, `keypad.log2`, `keypad.square`, `keypad.power`, `keypad.root`, `keypad.cbrt`, `keypad.inverse`, `keypad.abs`, `keypad.factorial`, `keypad.ncr`, `keypad.npr`, `keypad.mod`, `keypad.powe`, `keypad.pow10` | `scientific`, `sideways` |
| | `keypad.and`, `keypad.or`, `keypad.xor`, `keypad.not`, `keypad.shl`, `keypad.shr`, `keypad.mod` | `programmer` |
| `choices` | `science.keys`, all 24 scientific keys in groups, in place of the single ones | `scientific`, `sideways` |
| | `convert.categories`: length, mass, ... | `converter` |
| `chip` | None: one of the choices in those two, with `fillOn` and `textOn` for the chosen one | |
| `unit` | `convert.from`, `convert.to`. A tap opens a menu | `converter` |
| `swap` | `convert.swap` | `converter` |
| `base` | `programmer.hex`, `programmer.dec`, `programmer.oct`, `programmer.bin`: the value in each base, with `fillOn` and `textOn` for the one that is typed in | `programmer` |

### What the phone has

Four screens: `pad`, the dial pad; `incoming`, a call that rings; `ongoing`, one that goes on; and
`tones`, the same with the keypad open. The tabs under the dial pad take 56 pixels from it. The lists
of calls and contacts keep the app's arrangement, in the skin's colours.

| Role | Slots |
| --- | --- |
| `suggestion` | `dial.suggestions`, the contacts that go with the digits so far. They scroll in what room they get |
| `number` | `dial.number`, what is dialed |
| `key` | `dial.key.0` to `dial.key.9`; `letters` is the role of the "ABC" on them |
| `sign` | `dial.key.star`, `dial.key.hash` |
| `sim` | `dial.sim`, which SIM the call goes with. Gives up its room on a phone with one |
| `callKey` | `dial.call`; `callWord` is the role of its "Call". Its colours are those of every key that calls, in the lists too |
| `tool` | `dial.backspace` |
| `portrait` | `call.portrait`, the picture of who it is. The only one a skin may leave out |
| `name` | `call.name` |
| `about` | `call.number`, which gives up its room while the number is all that is known, and `call.status`: "Incoming call", "0:42" |
| `hint` | `call.hint`: "Answering puts Ben on hold". Gives up its room |
| `party` | `call.parties`, the other call or the people of a conference. Gives up its room, and scrolls where it gets too little |
| `answer` | `call.accept`, `call.decline`. Green and red in every skin, and at least 24 pixels apart |
| `toggle` | `call.mute`, `call.keypad`, `call.audio`, `call.add`, `call.hold` |
| `end` | `call.end`. Red in every skin |
| `caption` | None: the words of the buttons of a call |
| `typed` | `call.typed`, the tones sent |
| `tone` | `call.tone.0` to `call.tone.9`, `call.tone.star`, `call.tone.hash` |
| `quiet` | `call.keypad-close` |

Two come by themselves with a second call and are named in no arrangement: `call.merge` where
`call.add` is, `call.swap` where `call.hold` is.

Some buttons have more than one icon, and a skin may bring each: `call.mute.on` for a microphone that
is off, `call.audio.ear`, `call.audio.headphones` and `call.audio.bluetooth` for where the call is heard.

The way to another skin is the button "Look" over the recent calls and the contacts. It is the app's
own, so no skin can lose it. In the app's own look a call is always dark; a skin says for itself.

### What the notes have

Three screens: `list`, all notes; `note`, one that is written on; and `reading`, the same formatted. All three
scroll. The trash, the account and the slides keep the app's arrangement, in the skin's colours.

| Role | Slots | Where |
| --- | --- | --- |
| `title` | `list.title` | `list` |
| `tool` | `list.trash`, `list.menu`, which has the way to another skin in it, and `list.feedback` | `list` |
| | `note.back`, `note.mode` between reading and writing, `note.pin`, `note.share`, `note.menu` | `note`, `reading` |
| `search` | `list.search`. Needed while the keyboard is open | `list` |
| `list` | `list.notes`, in up to three `columns`. Needed while the keyboard is open | `list` |
| `heading`, `card`, `cardText` | None: "Pinned" over some notes, a note with its title, and the lines of it | In `list.notes` |
| `new` | `list.new`; `newWord` is the role of its "New note" | `list` |
| `page` | `note.page`, with the size of its text. Needed while the keyboard is open | `note`, `reading` |
| `pageTitle` | None: the title of the note | In `note.page` |
| `insert` | `note.insert`, which opens what can be put into the note. Needed while the keyboard is open | `note` |
| `checklist` | `note.checklist`; `checklistWord` is the role of its word. Needed while the keyboard is open | `note` |
| `edited` | `note.edited`, when the note was changed last | `note`, `reading` |

`note.back` gives up its room where the list is beside the note, and `note.share` where there is no other app to
share with. Two buttons have another icon at times:
`note.mode.write` while the note is read, `note.insert.open` while its choices are open.

A note may have a colour, which its user gave it. It goes before whatever the skin has behind a card or the
page, and words that could not be read on it are black or white there.

### What the launcher has

Three screens: `home`; `edit`, the same while it is arranged, after a long press on a free place; and `drawer`, all
apps. The settings, the kids mode and the choice of a widget keep the app's arrangement, in the skin's colours.

| Role | Slots | Where |
| --- | --- | --- |
| `home`, `drawer` | None: what is behind the home screen and behind all apps. Without a `fill` it is the wallpaper | |
| `pages` | `home.pages`, the pages with the apps, the folders, the clock and the widgets: at least 260 × 180, and 320 high on an upright phone | `home`, `edit` |
| `clock`, `date`, `label`, `folder`, `badge` | None: the clock and the day under it, the name under an app, a folder, and the number on an app | In `home.pages`; `label`, `folder` and `badge` in `drawer.apps` too |
| `dots` | `home.dots` and `drawer.dots`, which page is shown | All three |
| `apps` | `home.apps`, which opens all apps; `appsWord` is the role of its word | `home` |
| `dock` | `home.dock`. With `"columns": 1` its apps are below each other | `home`, `edit` |
| `edit` | `edit.wallpaper`, `edit.add-page`, `edit.widgets`, `edit.remove-page`, `edit.settings`, `edit.done`; `editWord` is the role of their words, which may take two lines | `edit` |
| `search` | `drawer.search`. Needed while the keyboard is open | `drawer` |
| `result` | `drawer.results`, what the search finds besides apps. Needed while the keyboard is open | `drawer` |
| `tab` | `drawer.tabs`, the user's own apps or those of the work profile | `drawer` |
| `drawerApps` | `drawer.apps`, in up to six `columns`. With one or two they are lines, with the name beside the icon. Needed while the keyboard is open | `drawer` |
| `panel` | None: the card of an open folder | |

Not always there, and then without room: both rows of dots with a single page, the dock where its user turned it
off, the results, and the tabs without a work profile. In the edit mode the dots are there at all times.

`home` and `edit` have a usual arrangement and a `wide` one, `drawer` a usual one and a `low` one. The user may have
chosen to have the search field at the foot. That holds in the launcher's own arrangement (`drawerFoot`, which a skin
may have as well); a skin that arranges `drawer` and not `drawerFoot` has the field where it puts it.

What a finger does is the same in every skin, wherever the parts are: a swipe turns the page or opens all apps, a
long press arranges, an app is dragged into the dock. How many rows and columns the pages have is the user's
choice, and the icons are of the shape the user set.

JSON and not TOML: it is read with kotlinx.serialization, which the apps have already.

## The validator

`SkinValidator(contract).check(text)` never throws. It gives back a `SkinCheck`: the skin with
every faulty part left to the app's own look, and the issues, each with its path
(`styles.digit.size`).

| Found | What falls back |
| --- | --- |
| No JSON, another app, a newer contract or format, more than 64 KB | Everything |
| A ZIP file that is damaged or larger than allowed, without a `manifest.json`, with a name that leads out of it, or made to unpack to more than it says | Everything |
| A wrong type, an unknown role (or style of an arrangement) or icon, a number out of its range, a picture that is not in the file | That value |
| A picture that is none, is larger than allowed or cannot be read | That picture; the `fill` is there |
| Contrast under 4.5:1 (3:1 from 24 px on), of every text with what is behind it where it lies, in both modes | All colours and styles: a mix of two palettes is nobody's design |
| A required slot missing, one unknown or there twice, one that is no rectangle in a grid | The arrangement of that screen |
| On a phone of 360 × 640, upright and on its side where there is an arrangement for that, with everything there that comes and goes, and at 700 and 790 pixels of height where there is a short arrangement: a button under 44 × 44 or smaller than its sign, an area without the room it needs, slots over each other or off the screen, two that have to be apart | The arrangement of that screen; where it is the app's own, the styles |
| The same for a screen that scrolls, upright, on its side, and on the 360 × 240 that a keyboard leaves if it is typed on: also a button over a page with nothing behind it | The same |
| An unknown field, a file that is no picture, a picture that nothing shows | Nothing; it is a note for the designer |

The sizes are measured on a real layout: kpui lays the screen out, out of sight, with the same engine
that the app uses. Text is measured by a rule of thumb and not with a font, so that a skin passes or
fails on every system alike.

A text on a picture is read against all of it, since nobody knows where it will lie on another phone: each of 12 × 12
parts of the picture counts with a lighter and a darker colour, as far apart as its pixels are. So fine stripes of
black and white are black and white, and not a grey that any text could be read on. The `fill` below counts too.
A busy picture belongs behind a box with a plain one.

What is left is checked once more, so a skin that comes out can be used. There are two ways to
use the result: a skin that is **offered to others** has to be clean (`isClean`), a skin that is
**there already**, perhaps from before an update, is shown with what is left of it.

## Switching while it runs

1. A tap on a picture calls `skins.choose(skin)`: one assignment, kept in the app's settings.
2. The view read `skins.current`, so it renders again, with another theme and another arrangement.
3. The model knows nothing of it, so the expression, the caret and the history were never touched. And
   each slot keeps its `ElementState` wherever the skin puts it, since its identity counts from the view
   and not from the boxes around it (`Div.movableId`): a list is still scrolled to where it was, and
   the focus stays.

For a designer the file is followed while it is edited, and what is wrong is printed:

```
./gradlew :examples:desktop:run --args="--app=calculator --skin=/path/to/my-skin.json"
```

(`--app=phone`, `--app=notes` or `--app=launcher` for one of theirs.) The pictures are taken from a folder `assets`
beside the manifest, so the folder can be worked in as it is, and a `.zip` can be given too.

A file caught halfway through saving is no skin, and the last good one stays.

## A skin from a file

"From a file" on the page with the skins asks for a manifest or a ZIP file. On the desktop and in the browser one can
be dropped onto each of the apps too. On Android all of them are offered ("Skin for kpui
Calculator") where another app opens or shares a JSON file, and where one shares a ZIP file. They are not offered
for opening one: every archive on the phone would ask about skins. All of them lead to the same question:

- **A clean skin** is shown in small with its name and author, and "Add" keeps it and wears it. With the
  `id` of a skin the user has already it takes that one's place, and the page says which version goes
  and which comes. The ids of the skins that come with the app cannot be taken.
- **A skin with a fault** is not added. Its user reads that, and can copy the list of issues for
  whoever made it. One for a newer contract or format asks for an update of the app instead.

![A calculator skin from a file, the same among the others, one with a fault, and one for the phone](images/skin-from-a-file.png)

The manifest is kept in the app's settings (`skin-files`), not in a folder: it is a few kilobytes, and
the settings are there on every platform. It is the whole manifest, with what this version does not
know, and it is checked again whenever the app starts, which takes a few milliseconds. Of those that
are not worn that waits until the page opens. The file of a skin with pictures is kept whole as well, as
`<id>.zip` in a folder of the app's (`SkinFiles`, `SkinFolder`): in a browser that is in the page's own storage, and in its
backup. It is unpacked and checked anew when the skin is first drawn, which takes a moment in the background; until
then, and if the file is gone, the skin is there in its colours. Up to 24 skins fit. A user's own skin can be removed on the same
page, with "Undo" until the page closes.

## What a user changes

"Adjust" on the page with the skins has a control for everything to which the manifest gives a name under `tokens`:
its colours, its sizes, the corners and the font. A style with a colour or a number of its own (`"fill": "#6b4a35"`) is
not among them, so a designer decides with the names what is open to change. The names are what the user
reads: `keyCorners` is "Key corners", and the theme's own are called "Background", "Surfaces", "Small text" and so on. The
app's own look is not adjusted there: its colour and corners are in kpui Settings, for all apps.

![Adjusting a calculator skin: its colours and the sliders for one of them, one on which the text could not be read, and the calculator with what came of it](images/skin-adjust.png)

- **They are not in the skin.** The values are kept beside it, by its `id` (`skin-changes` in the settings,
  `SkinChanges`). When its designer brings out another version the user's are still there; a name that it does
  not have any more changes nothing. With the skin they are removed as well.
- **The app is never unusable.** Each step is checked as a skin from a file is, in a fraction of a millisecond for a
  colour. While a text could not be read or a key would be too small, only the small picture shows it, and the app
  keeps the last that worked. "Make it readable" finds the nearest that does: the same colour, lighter or darker,
  or a part of the way back. So two colours that only go together can be changed one after the other.
- **After an update of the app or the skin** that they do not go with any more, the skin is worn without the colours, or
  without the sizes, and they can be mended on the same page.

## Making a skin in the app

"Make your own" on the page with the skins opens the workshop on a copy of the skin that is worn, the app's own look
included. Nobody has to start from an empty file, and nobody needs a computer. It is the same page in every app and on every
platform. Next to a picture of the app, or above it on a phone, it has four parts:

- **Arrange.** The picture is the app, drawn with examples. A part is dragged onto another and they change places; without
  dragging, a tap on the one, "Swap" and a tap on the other do the same. What is chosen can be made larger and smaller,
  moved up and down with the block it is in, and left out if the contract lets it. What is left out waits under "Left out".
  Every screen and every size that the app has an arrangement for is in the list above it.
- **Colours.** The controls of "Adjust", and here they write into the skin.
- **Text.** The whole manifest, with what the validator says about it underneath. What is arranged shows up in it and
  the other way round, so somebody can begin with a finger and go on with the text, or bring one from a text editor.
- **Name.** What it is called and by whom.

![The workshop: a key is dragged onto another, a part with a fault, the colours and the manifest as text](images/skin-workshop.png)

- **The app wears what is being made**, whenever it has no fault, so it can be tried out at once: leaving the page keeps the
  work, and "Go on with" takes it up again, also after the next start (`skin-workshop` in the settings). With a fault the
  app stays with the last that had none, and the parts that it is about have a red frame in the picture.
- **Undo** takes back every step, those in the text too. What was thrown away comes back with the "Undo" that the page
  offers then.
- **"Keep"** makes it one of the user's own skins, and only if it is clean. Made here, it can be changed again, and counts as its
  next version then. A skin that somebody else made is copied instead, with an `id` of its own.
- **"Share"** gives it away as the file that "From a file" takes: a manifest, or with pictures a ZIP file. That is
  the way to whoever it is for, and the way to a computer. A program without a dialog for files has no such button
  (`SkinHost.hand`).

A screen that the skin leaves to the app is in the workshop in the app's arrangement. With the first thing that is
changed there it becomes the skin's own. Its forms are written out then, and a colour that could not be read on it is replaced
by the nearest that can. The workshop does not make new styles and brings in no new pictures: that is for the text, and for a
program that makes ZIP files.

## An app gets skins

1. Write its contract, an `object` of `SkinContract` with the slots of a screen and the app's own look as
   a manifest (`CalculatorContract`).
2. `bind` the slots to the model, and draw `skinned(screen, themes.worn)` in `surface(themes)` with
   `SkinThemes(host, themes)`. An app that is nothing but its slots can be a `SkinnedScreen`.
3. Compare its pictures with those from before: nothing may have changed.
4. Put a button for `tools.look` or its like into the contract, and behind it `skins.open()` and
   `skinSheet(themes, screen)`. With several screens, all of them are shown of a skin that is offered.
5. For skins from files: `onFileDrop { event -> event.files.firstOrNull()?.let(skins::offer) }` at the
   root, and on Android the two intent filters of `CalculatorActivity` with `offerSkin` (`SkinFiles.kt`).

## What comes next

Each step is a branch of its own and leaves the app working.

- [x] **SK1 Contract and stage 1.** Slots, roles, colours, corners, font. *Done when* the
  calculator without a skin is the same pixel for pixel.
- [x] **SK2 Validator.** Types, ranges, contrast, fallback per part. *Done when* no text makes it
  throw and the skins that come with the app are clean.
- [x] **SK3 Stage 2.** The whole screen from a skin's arrangement: columns, rows, grids. *Done when* every
  key of every skin is there and at least 44 px on 360 × 640, measured on what is painted.
- [x] **SK4 Switching and live reload.** *Done when* a switch in the middle of a calculation loses
  nothing.
- [x] **SK8 Into kpui.** The engine is the module `kpui-skin`. It is not published yet. Its API waited for
  the second app, which has changed it; publishing it is a step of its own now.
- [x] **SK7 A second app.** The phone's dial pad and call page, with the skins Paper, Handset and
  Board. *New there:* colours that no skin changes and room between two buttons, buttons with a word,
  slots that come and go or take another's place, an arrangement for short screens. *Done when* every
  skin dials, answers and hangs up alike on 360 × 640, and a switch during a call loses nothing.
- [x] **SK12 The whole calculator.** The scientific keys, the phone on its side, the history, the
  converter and the programmer's mode as screens that skins may arrange too. *New there:* styles of one
  arrangement, a part that stands for many keys, screens that are only ever wide. *Done when* every skin
  does the same in every mode, and every key is at least 44 px on 360 × 640, upright and on its side.
- [x] **SK13 The notes.** The list, an open note to write and one to read, with the skins Paper, Dock and
  Index. *New there:* pages that run on under what lies over them, columns, arrangements for an open keyboard
  and for half of a tablet, menus that hang from a button wherever it is, a colour of the user's that goes
  before the skin's. *Done when* the notes without a skin look as before, every skin writes, ticks, pins and
  reads alike, and a switch in the middle of a word keeps the caret.
- [x] **SK14 The launcher.** The home screen, the same while it is arranged, and all apps, with the skins Paper,
  Rail and Mono. *New there:* screens on a wallpaper, fills that let it through, colours that go by it, boxes that
  are known before the layout for what is ordered by numbers, words of two lines. *Done when* the launcher without
  a skin looks as before, every skin opens, searches, arranges and turns pages alike, and a switch keeps the page,
  the open drawer and what was typed in it.
- [ ] **SK5 On a phone.** The skins on a real phone, with a large font and with TalkBack.
  - On a Galaxy S24 on 2027-01-02: the calculator, the phone, the notes and the launcher in every skin,
    upright and on their side, with the system's large font, in dark mode. All that was tried did the same
    in each, nothing was cut off, a switch took at most 33 ms, and the slowest frame, the launcher's drawer
    opening in Rail, 36 ms. Three things were wrong there that no picture had shown, and are mended: Rail's
    buttons while the home screen is arranged were lost on a busy wallpaper, a line of the drawer took the
    finger only as high as its icon, and Pocket's keys for programmers had odd sizes.
  - *Open:* TalkBack, turned on and listened to, light mode, and the phone's pages in a real call.
  - The prototype before this engine was on a phone on 2026-12-31. Open from then: three stalls of 1 to 3 seconds within
    14 seconds (choosing Numpad, turning the phone, opening the choice), seen in one process and in
    none of the turns and switches repeated afterwards: the cause is not known.
- [x] **SK6 A skin from a file.** Pick, drop or open a file, see its issues, keep it. Only clean ones are
  taken; a skin can be removed again. On a real phone it was picked in the calculator, the notes and the launcher,
  and opened from Samsung's "My Files" with the calculator; the simulated Android has the rest (`SkinFileTest`).
- [x] **SK9 Pictures.** A skin as a ZIP file with pictures behind its boxes and keys, among them, and as
  icons. *New there:* a text is measured on the pixels of what is behind it, and a picture is measured before it
  is decoded. *Done when* files made to do harm are refused with a reason on every platform alike, and a skin with
  pictures is worn again after the next start of each app. **Fonts stay out**: a reader of font files is a target for
  attacks, and a skin that brings one would hand it to a stranger's file. The three families are what there is.
- [x] **SK15 What a user changes.** Colours, sizes, corners and the font of a skin, above. *Done when* they
  outlast an update of the skin, and nothing that somebody does to a skin that comes with an app makes it unusable
  (`SkinAdjustTest` tries the worst colours on all of them).
- [x] **SK10 A workshop for designers.** A skin is made in the app itself, above: parts dragged to their places, colours,
  the manifest as text with the validator's answers under it, and a file to give away. *Done when* every skin of
  every app can be begun with and every screen of it can be arranged (`SkinWorkshopTest`), a fault on the way never
  reaches the app, and nothing is lost by a restart.
- [ ] **SK11 A marketplace.** Below; needs SK5 and SK6 and accounts from kpui-backend.

## The marketplace (planned)

The maintainer's wish of 2026-12-31: a place where people put their skins and others find them, with
likes and ratings. Nothing of it is built. What is settled by what there is already:

- **It is not in the apps.** The released calculator has no internet access, and the guide promises
  that. The marketplace is a page of kpui's site. The browser downloads a skin and "Open with"
  hands the file to the app, which is SK6. An app of its own for it can follow, with internet access
  and without the apps losing their promise.
- **The same validator on both sides.** The server takes only clean skins (`isClean`) and the
  app checks again when it opens the file, since it need not trust where that came from. The
  contract tells the page which version of an app a skin needs.
- **Pictures are drawn, not uploaded.** The page draws the preview from the manifest with kpui in the
  browser (`examples/isle-web`). So a preview cannot show anything but the skin, and nobody has to look
  through uploaded pictures.

In steps, each useful without the next:

1. **A gallery without accounts.** Skins as files in a repository, added by pull request, on a static
   page with drawn previews. No server and no data about anybody. It shows whether people make skins.
2. **Uploading.** With a kpui account; versions of a skin, taking it down again, and a report button.
3. **Likes and ratings.** One per account and skin. Browsing and downloading stay without an account.
   Sort by a value that takes the number of ratings into account, or one rating of five stars leads
   the list.

To decide before step 2:

- **Whose an `id` is.** Today anybody can write any. The server has to give each account a prefix of its
  own, so that nobody can publish an "update" of somebody else's skin.
- **Who moderates.** Names, authors and descriptions are free text, and written reviews even more so.
  Stars without text at first save most of that work.
- **The law.** A public service with other people's content needs a way to report it, terms with a
  licence for the skins (CC BY 4.0, for example), and what the GDPR asks for, deletion with the account
  included. This needs somebody who knows the law, not only this list.
- **What it costs to run.** kpui-backend is made for a family's own server. A public one is B16 there, a
  hosted server, which is open.

Open question: whether one skin can cover several apps (stage 1 could).
