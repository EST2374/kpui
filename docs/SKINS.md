# Skins: another look for an app, as data

A designer can give one of the apps another look and another arrangement, and its user picks it
while the app runs. What the app does stays the same. The calculator is the first app with skins
(a prototype of December 2026); the code is in `examples/apps`, the folder `skin/` and
`calculator/CalculatorSkins.kt`.

![The calculator's own look, its three skins and the page they are chosen on](images/calculator-skins.png)

A skin is a JSON file. There is no code in it, no address and no file name, so a skin from a
stranger can look bad at worst, and the validator keeps it from being unusable.

This is not `AppLook` (`docs/LOOK.md`): that is one shape and one colour of the user's for all apps.
A skin belongs to one app and brings a whole look. The app's own look follows `AppLook` as
before, a skin does not.

## Three layers

| Layer | In the calculator | Who may change it |
| --- | --- | --- |
| **Core**: state and actions | `CalculatorModel`: `expression`, `history`, `press("=")`. It knows nothing of skins | The app |
| **Contract**: names for what is shown | `CalculatorContract`: slots (`keypad.equals`), roles (`digit`, `operator`), regions, limits | The app, with a version |
| **Skin**: the look | A manifest: colours, corners, font, icons, arrangement | Anybody |

The view stands between them. It walks through the skin's grid, asks the contract for each slot and
draws the app's own key there with the app's own handler. So a skin can never name an action, only a
place for a slot.

What belongs to the app and is in no manifest:

- **The sign on a key and what a screen reader says.** A skin that could write "+" on the minus key
  would change what the app does.
- **The way out.** The button that opens the choice of skins is placed by the app, in every skin.
- **The panels of the modes.** Converter, programmer's mode and history take a skin's colours and
  corners and keep the app's arrangement.

## How it fits into kpui

- `SkinChoice` is an `Entity` of its own beside the model. `current` is `state`, so views that read
  it render again when it changes, and nothing else has to be told.
- `SkinThemes` is a `Themes` whose `current` is the skin's theme. `surface(look)` gives it to
  everything inside: menus, dialogs, the feedback form. Without a skin it returns the app's own theme
  object, so the app looks as it did, pixel for pixel.
- What a theme cannot say, the look of a role and the grid, the view reads from
  `skins.current`. `Skin.look(role, theme)` decides every value, for the view *and* for the validator:
  what was measured is what is drawn.
- What a skin leaves out is `null` and means "as the app has it". The app's own look is the skin that
  says nothing, and a fallback is a part left out. There is no second code path for it.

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
  "colors": {
    "light": { "window": "#f4f4f2", "accent": "#246f45" },
    "dark": { "window": "#1e1c1b", "accent": "#f2c230", "onAccent": "#1e1c1b" }
  },
  "shape": { "corners": "round", "radius": 28, "gap": 8 },
  "type": { "family": "sans" },
  "roles": {
    "operator": { "fill": "#6b4a35", "text": "#ffffff", "size": 28 },
    "display": { "fill": "#b9c2a8", "text": "#1d2118" },
    "preview": { "text": "#3f4638" }
  },
  "icons": { "tools.backspace": "M8.5 5.5H20v13H8.5L3 12z" },
  "layout": {
    "regions": ["display", "tools", "keypad"],
    "share": 2.1,
    "grid": [
      ["keypad.clear",   "keypad.brackets", "keypad.percent", "keypad.sign"],
      ["keypad.digit.7", "keypad.digit.8",  "keypad.digit.9", "keypad.divide"],
      ["keypad.digit.4", "keypad.digit.5",  "keypad.digit.6", "keypad.times"],
      ["keypad.digit.1", "keypad.digit.2",  "keypad.digit.3", "keypad.minus"],
      ["keypad.digit.0", "keypad.digit.0",  "keypad.point",   "keypad.plus"],
      ["keypad.equals",  "keypad.equals",   "keypad.equals",  "keypad.equals"]
    ]
  }
}
```

Only `format`, `app`, `contract`, `id` and `name` are needed. `version` counts up with every change that is
given to others. `layout` is stage 2, everything before it
stage 1.

| Part | Values |
| --- | --- |
| `colors` | `window`, `surface`, `text`, `textMuted`, `accent`, `onAccent`, `danger`, each `#rrggbb` without transparency. With one of `light` and `dark` only, it holds in both modes. Pressed surfaces, borders and the like are worked out |
| `shape` | `corners`: `round`, `drop`, `pill`, `square`, `leaf`; `radius` 0 to 40; `gap` 2 to 16 |
| `type` | `family`: `sans`, `serif`, `mono` |
| `roles` | `digit`, `operator`, `clear`, `equals`, `function`, `display`, `preview`; each with `fill` and `text` (a colour or the name of one above), `size`, `weight` (`light` to `bold`), `radius`, `corners`. `preview`, the result under what is typed, lies on `display` and has no `fill` |
| `icons` | SVG path data on a grid of 24 × 24, for `tools.history`, `tools.converter`, `tools.programmer`, `tools.scientific`, `tools.backspace` |
| `layout` | `regions` from the top down; `share`, the keys' height where the display has 1 (1.2 to 2.2); `grid`, where a name in neighbouring cells is one key over all of them and `null` an empty cell |

JSON and not TOML: the apps have a reader for JSON, and TOML would be a new dependency.
The Kotlin side is `Skin`, `RoleStyle`, `SkinLayout` and `GridSlot` in `Skin.kt`.

## The validator

`SkinValidator(contract).check(text)` never throws. It gives back a `SkinCheck`: the skin with
every faulty part left out, and the issues, each with its path (`roles.digit.size`).

| Found | What falls back |
| --- | --- |
| No JSON, another app, a newer contract or format, more than 64 KB | Everything; there is no skin |
| A wrong type, an unknown role or icon, a number out of its range | That value |
| An icon that is no path or leaves its button | That icon |
| Contrast under 4.5:1 (3:1 from 24 px on, but not for the display, whose text shrinks), measured for every text in both modes | All colours: a mix of two palettes is nobody's design |
| A key missing, unknown, in two places or no rectangle; a region missing | The arrangement |
| Keys under 44 × 44 on a phone of 360 × 640 | The arrangement and the gap |
| A sign wider than its key there | The sizes and the font |
| An unknown field | Nothing; it is a note for the designer |

What is left is measured once more, so a skin that comes out can be used. There are two ways to
use the result: a skin that is **offered to others** has to be clean (`isClean`), a skin that is
**there already**, perhaps from before an update, is shown with what is left of it.

On its side the calculator uses a skin's grid only when it has no more rows than its own (five),
as the screen has no room for a sixth. The sizes on a phone lying on its side and with the
scientific keys open are not measured by the validator; there the app's own keys are under 44 px on
the smallest phones already.

## Switching while it runs

1. A tap on a picture calls `skins.choose(skin)`: one assignment, kept in the app's settings.
2. The view read `skins.current`, so it renders again, with another theme and another grid.
3. The view object, the model and the ids (`key-7`) are the same. The expression, the caret, the
   history, an open mode and the keyboard's focus were never touched, so nothing has to be saved or
   brought back.

For a designer the file is followed while it is edited, and what is wrong is printed:

```
./gradlew :examples:desktop:run --args="--app=calculator --skin=/path/to/my-skin.json"
```

A file caught halfway through saving is no skin, and the last good one stays.

## A skin from a file

"From a file" on the page with the skins asks for a manifest. On the desktop and in the browser it can be
dropped onto the calculator too. On Android the calculator is offered as "Skin for kpui Calculator"
where another app opens or shares a JSON file. All of them lead to the same question:

- **A clean skin** is shown in small with its name and author, and "Add" keeps and chooses it. With the
  id of a skin the user has already it takes that one's place, and the page says which version goes
  and which comes. The ids of the skins that come with the app cannot be taken.
- **A skin with a fault** is not added. Its user reads that, and can copy the list of issues for
  whoever made it. One for a newer contract asks for an update of the app instead.

The manifest is kept as JSON in the app's settings (`skin-files`), not in a folder: it is a few
kilobytes, and the settings are there on every platform. It is the whole manifest, with what this
version does not know, and it is checked again each time the app starts. Up to 24 fit. A skin of the
user's own can be removed on the same page, with "Undo" until the page closes.

## Making a look of one's own

"Adjust" on the page with the skins opens the workshop on the look that applies. It is for two kinds of
people, and both work on the same thing, the text of the manifest: every control changes one place in it
(`SkinWorkshop.set`), and what a control does not know stays as it is.

- **Colours, Shape, Keys** are for somebody who never saw a manifest. A colour opens three sliders (hue,
  strength, lightness) or takes a value like `#246f45`. The colours are called by what they paint,
  "Page", "Keys", "Clear and errors", not by their names in the contract.
- **Text** is the whole manifest, for a designer. Another arrangement of the keys than the ones to
  choose from under "Shape" is made here, in `grid`.

The calculator beside it (from 800 px on; a small picture on a phone) shows the skin as it is written,
faults included: a picture that jumps back to the app's own colours while one drags at a slider helps
nobody. The validator answers to every change, and "Save" and "Share" wait until it has nothing against
it. Where a text is hard to read, **"Make it readable"** makes that text lighter or darker, as little as
it takes, and brings the ground of a key nearer to the page's only where the text alone cannot do it
(`SkinContract.readable`).

What is saved:

- A skin made here is changed itself, as its next version. Any other is copied under a new id and the
  name "My …", so that a later version of the original does not take the changes away.
- The app's own look has no colours in its manifest, as it follows the theme. A copy of it says all of
  them, with the accent and the corners the user picked for every kpui app.
- "Share" hands on the manifest as a file, which is what "From a file" takes. The desktop, where there is
  nobody to share with, asks where to save it, and a browser that cannot share downloads it.

Going back with changes asks before it drops them.

## What comes next

Each step is a branch of its own and leaves the app working.

- [x] **SK1 Contract and stage 1.** Slots, roles, colours, corners, font. *Done when* the
  calculator without a skin is the same pixel for pixel.
- [x] **SK2 Validator.** Types, ranges, contrast, fallback per part. *Done when* no text makes it
  throw and the skins that come with the app are clean.
- [x] **SK3 Stage 2.** Grid, regions, touch targets. *Done when* every key of every skin is there and
  at least 44 px on 360 × 640, measured on what is painted.
- [x] **SK4 Switching and live reload.** *Done when* a switch in the middle of a calculation loses
  nothing.
- [ ] **SK5 On a phone.** The three skins on a real phone in both directions, with a large font
  and with TalkBack.
  - Done on 2026-12-31 on a Galaxy S24 Ultra (Android 17, debug build of the calculator): every skin
    upright and sideways, light and dark, at font scale 1.3 (large signs hardly grow there, as
    Android wants it; small text does), a switch in the middle of a calculation, the choice kept
    after the process was killed. The labels a screen reader gets were read from the accessibility
    tree, which showed a bug of kpui, now fixed (FEEDBACK.md 275).
  - Open: TalkBack itself, turned on and listened to. And three stalls of 1 to 3 seconds within 14
    seconds (choosing Numpad, turning the phone, opening the choice), seen in one process and in
    none of the turns and switches repeated afterwards: the cause is not known, and the release
    build was not measured.
- [x] **SK6 A skin from a file.** Pick, drop or open a file, see its issues, keep it. Only clean ones are
  taken; a skin can be removed again. *Open:* "Open with" on a real phone; the simulated Android has it
  (`CalculatorSkinTest`).
- [ ] **SK7 A second app.** The phone's dial pad and call page. This decides what of `skin/` is
  general. *New there:* slots that may not be moved or recoloured freely (`call.accept` and
  `call.decline` need a fixed order and colours that cannot be mistaken), and slots that come and go.
- [ ] **SK8 Into kpui.** Once two apps use it: `skin/` into a module of its own, with the public
  contrast function that kpui lacks (FEEDBACK.md 273).
- [ ] **SK9 Pictures and fonts.** A skin as a ZIP with a list of its files. Needs limits for the size
  of a picture once unpacked and a decision about fonts, whose readers are a target for attacks.
- [x] **SK10 A tool for designers and users.** The workshop above, in the app itself and so on its web
  page too: controls and the manifest beside the calculator, with the validator's answers. *Open:* a real
  phone; arranging the keys by dragging them, which today needs the text.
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

Open questions: whether a skin may have an arrangement of its own for a phone on its side, and whether
one skin can cover several apps (stage 1 could).
