package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.reasonOf
import dev.kpui.skin.*

/** The icons of the launcher's own buttons, on a grid of 24. */
internal object LauncherIcons {
    const val Up = "M5 15l7-7 7 7"
    const val Wallpaper = "M4 5h16v14H4zM4 16l5-5 4 4 3-3 4 4"
    const val Plus = "M12 5v14M5 12h14"
    const val Widgets = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"
    const val Trash = "M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"
    const val Sliders = "M4 7h9M17 7h3M15 5v4M4 17h3M11 17h9M9 15v4"
    const val Check = "M5 12.5l4.5 4.5L19 7"
}

/**
 * What the launcher promises its skins: the home screen, the same while it is arranged, and all apps, by
 * names that stay. They lie on the user's wallpaper, which a skin may cover. What one does with a finger (the
 * pages, the drawer that is pulled up, an app that is dragged) belongs to the launcher, in every skin; so do the
 * settings and the kids mode. `docs/SKINS.md` has it for designers.
 */
object LauncherContract : SkinContract("launcher", version = 1, OWN_LOOK) {
    override val light: Theme = Theme.light()
    override val dark: Theme = launcherThemes().dark
    override val wallpaper: LinearGradient get() = DarkWallpaper

    // ---- the home screen --------------------------------------------------------------------

    /** The pages with the apps, the folders, the clock and the widgets. */
    val pages = area(
        "home.pages", role = "pages", label = "Pages", room = Size(260f, 180f), upright = 320f,
        inside = mapOf("clock" to null, "date" to null, "label" to null, "folder" to null, "badge" to null),
        preview = { _, scale -> samplePage(scale) },
    )
    val dots = area("home.dots", role = "dots", label = "Which page is shown", room = Size(44f, 20f), collapses = true, preview = { look, scale -> sampleDots(look, scale) })

    /** Opens all apps, as a swipe up does. */
    val apps = action("home.apps", role = "apps", label = "All apps", icon = LauncherIcons.Up, word = SlotWord("All apps", "appsWord"))

    /** The apps that are on every page. Not there where the user turned it off. */
    val dock = area(
        "home.dock", role = "dock", label = "Dock", room = Size(64f, 64f), collapses = true, clipped = false,
        preview = { look, scale -> sampleDock(look.columns == 1, scale) },
    )

    private val homeSlots = listOf(pages, dots, apps, dock)
    val home = screen("home", homeSlots, behind = "home")

    // ---- while it is arranged ---------------------------------------------------------------

    private fun edit(id: String, label: String, icon: String) = action("edit.$id", role = "edit", label = label, icon = icon, word = SlotWord(label, "editWord", lines = 2))

    val pickWallpaper = edit("wallpaper", "Wallpaper", LauncherIcons.Wallpaper)
    val addPage = edit("add-page", "Add page", LauncherIcons.Plus)
    val addWidget = edit("widgets", "Widgets", LauncherIcons.Widgets)
    val removePage = edit("remove-page", "Remove page", LauncherIcons.Trash)
    val settings = edit("settings", "Settings", LauncherIcons.Sliders)
    val done = edit("done", "Done", LauncherIcons.Check)
    val edit = screen("edit", listOf(pages, dots, dock, pickWallpaper, addPage, addWidget, removePage, settings, done), behind = "home")

    // ---- all apps ---------------------------------------------------------------------------

    val search = area("drawer.search", role = "search", label = "Search", room = Size(150f, 44f), clipped = false) { look, scale ->
        justifyCenter(); px((18 * scale).px)
        text("Search apps") { size((look.size * scale).px); maxLines(1); ellipsis() }
    }

    /** What the search finds besides apps. */
    val results = area("drawer.results", role = "result", label = "Results", room = Size(240f, 52f), collapses = true)

    /** The user's own apps or those of the work profile, where there is one. */
    val tabs = area("drawer.tabs", role = "tab", label = "Personal or work", room = Size(240f, 44f), collapses = true)

    /** The apps, or what a command wrote. With one or two columns they are lines, with the name beside the icon. */
    val list = area(
        "drawer.apps", role = "drawerApps", label = "All apps", room = Size(260f, 84f), mostColumns = 6,
        inside = mapOf("label" to null, "folder" to null, "badge" to null), preview = { look, scale -> sampleApps(look.columns ?: 4, scale) },
    )
    val drawerDots = area("drawer.dots", role = "dots", label = "Which page is shown", room = Size(44f, 20f), collapses = true, preview = { look, scale -> sampleDots(look, scale) })

    private val drawerSlots = listOf(search, results, tabs, list, drawerDots)
    val drawer = screen("drawer", drawerSlots, flowing = true, typed = listOf(search, results, list), behind = "drawer")

    /** The same where the user wants the search field at the foot, for an arrangement of [drawer] that is the launcher's own. */
    val drawerFoot = screen("drawerFoot", drawerSlots, flowing = true, typed = listOf(search, results, list), behind = "drawer")

    /** An open folder's card. */
    override val ownRoles: List<String> get() = listOf("panel")
}

/** How [role] looks where this runs. */
internal fun lookOf(role: String): SlotLook = (CurrentSkin.current ?: LauncherContract.defaultSkin.wear(theme)).look(role)

/** This text as [look] has it, [scale] times as large. */
internal fun Text.written(look: SlotLook, scale: Float = 1f) {
    size((look.size * scale).px); weight(look.weight); color(look.text)
    look.font?.let { fontFamily(it) }
}

/**
 * What the launcher itself draws on the wallpaper, as outlines and lights behind an app: white in its own look, which has
 * a shade under it on a light wallpaper, and in any other skin the colour of the names there.
 */
internal fun markColor(): Color = CurrentSkin.current?.takeUnless { it.skin.isDefault }?.look("label")?.text ?: Color.White

// ---- what stands for the apps in a skin's picture -----------------------------------------------

private val SAMPLES = listOf("Mail" to 245f, "Calendar" to 12f, "Maps" to 160f, "Notes" to 60f, "Weather" to 200f, "Gallery" to 340f, "Clock" to 265f, "Files" to 30f)

private fun ParentElement.sampleIcon(at: Int, side: Float, scale: Float) = div {
    val hue = SAMPLES[at % SAMPLES.size].second
    size((side * scale).px); flexNone(); rounded((side * 0.28f * scale).px); bg(linearGradient(140f, hsla(hue, 0.55f, 0.48f), hsla(hue + 40f, 0.6f, 0.38f)))
}

private fun ParentElement.sampleWord(text: String, look: SlotLook, scale: Float) = text(text) { written(look, scale); maxLines(1) }

private fun Div.samplePage(scale: Float) {
    val label = lookOf("label")
    col(); px((8 * scale).px)
    div {
        flexWeight(2f); col(); justifyCenter(); px((20 * scale).px); minH(0.px)
        sampleWord("09:41", lookOf("clock"), scale)
        sampleWord("Wednesday, 2 December", lookOf("date"), scale)
    }
    for (row in 0 until 3) div {
        flex1(); row(); minH(0.px)
        for (at in row * 4 until row * 4 + 4) div {
            flex1(); col(); itemsCenter(); justifyCenter(); gap((6 * scale).px); minW(0.px)
            if (at < SAMPLES.size) { sampleIcon(at, 52f, scale); sampleWord(SAMPLES[at].first, label, scale) }
        }
    }
}

private fun Div.sampleDock(upright: Boolean, scale: Float) {
    if (upright) col() else row()
    itemsCenter(); justifyAround(); p((8 * scale).px)
    for (at in 3..6) sampleIcon(at, 48f, scale)
}

private fun Div.sampleDots(look: SlotLook, scale: Float) {
    row(); center(); gap((8 * scale).px)
    for (at in 0 until 3) div { size(((if (at == 0) 8 else 6) * scale).px); roundedFull(); bg(look.text.withAlpha(if (at == 0) 0.95f else 0.45f)) }
}

private fun Div.sampleApps(columns: Int, scale: Float) {
    val label = lookOf("label")
    col(); px((8 * scale).px)
    val isList = columns <= LIST_COLUMNS
    for (row in 0 until if (isList) 9 else 6) div {
        flex1(); row(); minH(0.px)
        for (at in row * columns until row * columns + columns) div {
            flex1(); itemsCenter(); minW(0.px)
            if (isList) { row(); px((12 * scale).px); gap((14 * scale).px) } else { col(); justifyCenter(); gap((6 * scale).px) }
            sampleIcon(at, if (isList) 40f else 52f, scale)
            sampleWord(SAMPLES[at % SAMPLES.size].first, label, scale)
        }
    }
}

/** With as many columns or fewer all apps are lines: the name is beside the icon. */
internal const val LIST_COLUMNS = 2

/** The launcher's own look, as a manifest like any other. */
private const val OWN_LOOK = """{
  "format": 1, "app": "launcher", "contract": 1, "id": "default", "name": "kpui",
  "styles": {
    "home":       { "fill": "none" },
    "drawer":     { "fill": "#000000", "alpha": 0.55 },
    "pages":      { "text": "ink" },
    "clock":      { "text": "ink", "size": 72, "weight": "light" },
    "date":       { "text": "inkMuted", "size": 17 },
    "label":      { "text": "ink", "size": 12 },
    "folder":     { "fill": "#ffffff", "alpha": 0.28, "text": "ink" },
    "badge":      { "fill": "#d93a2f", "text": "#ffffff", "size": 11, "weight": "bold" },
    "dots":       { "text": "ink" },
    "apps":       { "text": "inkMuted", "size": 22, "stroke": 2.4, "radius": 16 },
    "appsWord":   { "text": "inkMuted", "size": 12 },
    "dock":       { "fill": "#ffffff", "alpha": [0.16, 0.32], "text": "ink", "radius": 28, "corners": "round" },
    "edit":       { "fill": "veil", "alpha": [0.38, 0.5], "text": "ink", "size": 20, "stroke": 2, "radius": 16, "corners": "drop" },
    "editWord":   { "text": "ink", "size": 10 },
    "search":     { "fill": "ink", "alpha": 0.14, "text": "ink", "size": 14, "radius": 22, "corners": "round" },
    "result":     { "text": "ink", "size": 15, "radius": 16, "corners": "drop" },
    "tab":        { "text": "ink", "size": 14, "weight": "medium", "radius": 18, "corners": "round" },
    "drawerApps": { "text": "ink" },
    "panel":      { "fill": "#2a2a33", "alpha": 0.96, "text": "#ffffff", "size": 18, "weight": "medium", "radius": 28, "corners": "drop" }
  },
  "screens": {
    "home": [
      { "root": { "pad": [12, 0], "column": [
        { "slot": "home.pages", "weight": 1 },
        { "slot": "home.dots" },
        { "slot": "home.apps", "height": 51 },
        { "pad": [8, 16, 0, 16], "column": [{ "slot": "home.dock" }] }
      ] } },
      { "when": "wide", "styles": { "apps": { "word": "none" } }, "root": { "pad": [4, 0], "row": [
        { "weight": 1, "column": [
          { "slot": "home.pages", "weight": 1 },
          { "height": 44, "row": [{ "space": 1 }, { "slot": "home.dots", "width": 200 }, { "slot": "home.apps", "width": 64, "height": 44 }, { "space": 1 }] }
        ] },
        { "pad": 8, "column": [{ "slot": "home.dock", "width": 72, "weight": 1, "columns": 1 }] }
      ] } }
    ],
    "edit": [
      { "root": { "pad": [12, 0], "column": [
        { "slot": "home.pages", "weight": 1 },
        { "slot": "home.dots" },
        { "height": 80, "pad": [8, 8], "gap": 4, "row": [
          { "slot": "edit.wallpaper", "weight": 1 }, { "slot": "edit.add-page", "weight": 1 }, { "slot": "edit.widgets", "weight": 1 },
          { "slot": "edit.remove-page", "weight": 1 }, { "slot": "edit.settings", "weight": 1 }, { "slot": "edit.done", "weight": 1 }
        ] },
        { "pad": [8, 16, 0, 16], "column": [{ "slot": "home.dock" }] }
      ] } },
      { "when": "wide", "root": { "pad": [4, 0], "row": [
        { "weight": 1, "column": [
          { "slot": "home.pages", "weight": 1 },
          { "slot": "home.dots" },
          { "height": 66, "pad": [4, 10], "gap": 4, "row": [
            { "slot": "edit.wallpaper", "weight": 1 }, { "slot": "edit.add-page", "weight": 1 }, { "slot": "edit.widgets", "weight": 1 },
            { "slot": "edit.remove-page", "weight": 1 }, { "slot": "edit.settings", "weight": 1 }, { "slot": "edit.done", "weight": 1 }
          ] }
        ] },
        { "pad": 8, "column": [{ "slot": "home.dock", "width": 72, "weight": 1, "columns": 1 }] }
      ] } }
    ],
    "drawer": [{ "root": { "column": [
      { "height": 68, "pad": [12, 16], "row": [{ "slot": "drawer.search", "weight": 1 }] },
      { "pad": [0, 12, 8, 12], "column": [{ "slot": "drawer.results" }] },
      { "pad": [0, 16], "column": [{ "slot": "drawer.tabs" }] },
      { "slot": "drawer.apps", "weight": 1 },
      { "slot": "drawer.dots", "height": 28 }
    ] } }, { "when": "low", "root": { "column": [
      { "height": 52, "pad": [4, 16], "row": [{ "slot": "drawer.search", "weight": 1 }] },
      { "pad": [0, 12], "column": [{ "slot": "drawer.results" }] },
      { "slot": "drawer.apps", "weight": 1 }
    ] } }],
    "drawerFoot": [{ "root": { "column": [
      { "slot": "drawer.apps", "weight": 1 },
      { "slot": "drawer.dots", "height": 28 },
      { "pad": [0, 16], "column": [{ "slot": "drawer.tabs" }] },
      { "pad": [0, 12, 8, 12], "column": [{ "slot": "drawer.results" }] },
      { "height": 68, "pad": [12, 16], "row": [{ "slot": "drawer.search", "weight": 1 }] }
    ] } }, { "when": "low", "root": { "column": [
      { "slot": "drawer.apps", "weight": 1 },
      { "pad": [0, 12], "column": [{ "slot": "drawer.results" }] },
      { "height": 52, "pad": [4, 16], "row": [{ "slot": "drawer.search", "weight": 1 }] }
    ] } }]
  }
}"""

/** A sheet of paper in the place of the wallpaper, the dock as a strip along its foot, and all apps as an index with one to a line. */
private const val PAPER = """{
  "format": 1, "app": "launcher", "contract": 1,
  "id": "dev.kpui.paper", "name": "Paper", "author": "kpui",
  "tokens": {
    "colors": {
      "light": { "window": "#fbf7ee", "surface": "#f1eadb", "text": "#2a2420", "textMuted": "#6b6054", "accent": "#9a3b26", "onAccent": "#fff8ec", "danger": "#a3222b", "line": "#d9cdb6" },
      "dark": { "window": "#1b1815", "surface": "#2a2521", "text": "#efe6d8", "textMuted": "#b3a797", "accent": "#e79a7e", "onAccent": "#2a120a", "danger": "#ff8f85", "line": "#4a423a" }
    },
    "corners": "square", "font": "serif"
  },
  "styles": {
    "home":       { "fill": "window" },
    "drawer":     { "fill": "window" },
    "pages":      { "text": "text" },
    "clock":      { "text": "text", "size": 76, "weight": "normal" },
    "date":       { "text": "accent", "size": 18 },
    "label":      { "text": "text", "size": 13 },
    "folder":     { "fill": "surface", "border": "line", "text": "text" },
    "badge":      { "fill": "accent", "text": "onAccent" },
    "dots":       { "text": "accent" },
    "apps":       { "text": "accent", "word": "beside", "size": 18, "stroke": 2, "radius": 4 },
    "appsWord":   { "size": 16 },
    "dock":       { "fill": "surface", "text": "text", "radius": 0 },
    "edit":       { "fill": "surface", "text": "text", "radius": 4, "word": "beside", "size": 18 },
    "editWord":   { "text": "text", "size": 13 },
    "search":     { "fill": "none", "border": "line", "text": "text", "size": 17, "radius": 4 },
    "result":     { "text": "text", "size": 16, "radius": 4 },
    "tab":        { "text": "text", "size": 15, "weight": "normal", "radius": 4 },
    "drawerApps": { "text": "text" },
    "panel":      { "fill": "surface", "border": "line", "text": "text", "size": 20, "weight": "normal", "radius": 4 }
  },
  "screens": {
    "home": [
      { "root": { "column": [
        { "height": 52, "pad": [4, 8, 4, 16], "row": [
          { "slot": "home.dots", "width": 120 }, { "space": 1 }, { "slot": "home.apps", "width": 130, "height": 44 }
        ] },
        { "slot": "home.pages", "weight": 1 },
        { "slot": "home.dock", "height": 84 }
      ] } },
      { "when": "wide", "root": { "row": [
        { "slot": "home.dock", "width": 76, "columns": 1 },
        { "weight": 1, "column": [
          { "slot": "home.pages", "weight": 1 },
          { "height": 48, "pad": [2, 8], "row": [{ "slot": "home.dots", "width": 160 }, { "space": 1 }, { "slot": "home.apps", "width": 130, "height": 44 }] }
        ] }
      ] } }
    ],
    "edit": [{ "root": { "column": [
      { "height": 112, "pad": [8, 12], "gap": 6, "grid": [
        ["edit.wallpaper", "edit.widgets", "edit.settings"],
        ["edit.add-page", "edit.remove-page", "edit.done"]
      ] },
      { "slot": "home.pages", "weight": 1 },
      { "height": 28, "row": [{ "space": 1 }, { "slot": "home.dots", "width": 200 }, { "space": 1 }] },
      { "slot": "home.dock", "height": 84 }
    ] } }],
    "drawer": [
      { "root": { "column": [
        { "height": 68, "pad": [12, 20], "row": [{ "slot": "drawer.search", "weight": 1 }] },
        { "pad": [0, 16, 8, 16], "column": [{ "slot": "drawer.results" }] },
        { "pad": [0, 20], "column": [{ "slot": "drawer.tabs" }] },
        { "slot": "drawer.apps", "weight": 1, "columns": 1 },
        { "slot": "drawer.dots", "height": 28 }
      ] } },
      { "when": "low", "root": { "column": [
        { "height": 52, "pad": [4, 20], "row": [{ "slot": "drawer.search", "weight": 1 }] },
        { "pad": [0, 16], "column": [{ "slot": "drawer.results" }] },
        { "slot": "drawer.apps", "weight": 1, "columns": 2 }
      ] } }
    ]
  }
}"""

/** The dock as a rail down the left side with the way to all apps at its foot, as on a desktop; the search field is where the thumb is. */
private const val RAIL = """{
  "format": 1, "app": "launcher", "contract": 1,
  "id": "dev.kpui.rail", "name": "Rail", "author": "kpui",
  "tokens": {
    "colors": {
      "dark": { "window": "#101418", "surface": "#1b2228", "text": "#eef3f6", "textMuted": "#a8b6bf", "accent": "#5fd3bc", "onAccent": "#00231c", "danger": "#ff9a8f" }
    },
    "corners": "round"
  },
  "styles": {
    "drawer":     { "fill": "#06090c", "alpha": [0.62, 0.78] },
    "clock":      { "text": "ink", "size": 64, "weight": "bold" },
    "date":       { "text": "inkMuted", "size": 16, "weight": "medium" },
    "rail":       { "fill": "veil", "alpha": [0.42, 0.5], "radius": 26 },
    "dock":       { "fill": "none", "text": "ink", "radius": 0 },
    "apps":       { "fill": "accent", "text": "onAccent", "size": 24, "word": "none", "radius": 22 },
    "edit":       { "fill": "veil", "alpha": [0.42, 0.55], "text": "ink", "size": 22, "word": "none", "radius": 22, "corners": "round" },
    "search":     { "fill": "#ffffff", "text": "#101418", "size": 16, "radius": 24 },
    "panel":      { "fill": "surface", "alpha": 0.97, "text": "text", "radius": 26, "corners": "round" }
  },
  "screens": {
    "home": [
      { "root": { "pad": [10, 0, 10, 8], "row": [
        { "style": "rail", "width": 76, "pad": [6, 6, 8, 6], "column": [
          { "slot": "home.dock", "weight": 1, "columns": 1 },
          { "slot": "home.apps", "height": 60 }
        ] },
        { "weight": 1, "column": [
          { "slot": "home.pages", "weight": 1 },
          { "slot": "home.dots" }
        ] }
      ] } },
      { "when": "wide", "root": { "pad": [6, 0, 6, 8], "row": [
        { "style": "rail", "width": 76, "pad": [4, 6, 8, 6], "column": [
          { "slot": "home.dock", "weight": 1, "columns": 1 },
          { "slot": "home.apps", "height": 48 }
        ] },
        { "weight": 1, "column": [
          { "slot": "home.pages", "weight": 1 },
          { "slot": "home.dots" }
        ] }
      ] } }
    ],
    "edit": [
      { "root": { "pad": [10, 0, 10, 8], "row": [
        { "style": "rail", "width": 76, "pad": 6, "column": [{ "slot": "home.dock", "weight": 1, "columns": 1 }] },
        { "weight": 1, "column": [
          { "slot": "home.pages", "weight": 1 },
          { "slot": "home.dots" },
          { "height": 56, "pad": [6, 8], "gap": 2, "row": [
            { "slot": "edit.wallpaper", "weight": 1 }, { "slot": "edit.add-page", "weight": 1 }, { "slot": "edit.widgets", "weight": 1 },
            { "slot": "edit.remove-page", "weight": 1 }, { "slot": "edit.settings", "weight": 1 }
          ] },
          { "height": 52, "pad": [0, 8, 4, 8], "row": [{ "slot": "edit.done", "weight": 1 }] }
        ] }
      ] } }
    ],
    "drawer": [
      { "root": { "column": [
        { "slot": "drawer.dots", "height": 28 },
        { "slot": "drawer.apps", "weight": 1, "columns": 5 },
        { "pad": [0, 16], "column": [{ "slot": "drawer.tabs" }] },
        { "pad": [0, 12, 8, 12], "column": [{ "slot": "drawer.results" }] },
        { "height": 68, "pad": [8, 16, 12, 16], "row": [{ "slot": "drawer.search", "weight": 1 }] }
      ] } },
      { "when": "low", "root": { "column": [
        { "slot": "drawer.apps", "weight": 1, "columns": 6 },
        { "pad": [0, 12], "column": [{ "slot": "drawer.results" }] },
        { "height": 52, "pad": [4, 16], "row": [{ "slot": "drawer.search", "weight": 1 }] }
      ] } }
    ]
  }
}"""

/** Black and typed: the dock at the top, all apps behind a bar as wide as the screen, and two to a line. */
private const val MONO = """{
  "format": 1, "app": "launcher", "contract": 1,
  "id": "dev.kpui.mono", "name": "Mono", "author": "kpui",
  "tokens": {
    "colors": {
      "dark": { "window": "#000000", "surface": "#161616", "text": "#f2f2f2", "textMuted": "#a6a6a6", "accent": "#d7ff3e", "onAccent": "#151a00", "danger": "#ff8c82", "line": "#3a3a3a" }
    },
    "corners": "square", "font": "mono"
  },
  "styles": {
    "home":       { "fill": "window" },
    "drawer":     { "fill": "window" },
    "pages":      { "text": "text" },
    "clock":      { "text": "accent", "size": 68, "weight": "bold" },
    "date":       { "text": "textMuted", "size": 15 },
    "label":      { "text": "text", "size": 11 },
    "folder":     { "fill": "none", "border": "line", "text": "text" },
    "badge":      { "fill": "accent", "text": "onAccent" },
    "dots":       { "text": "accent" },
    "apps":       { "fill": "accent", "text": "onAccent", "word": "beside", "size": 20, "stroke": 2.4, "radius": 0 },
    "appsWord":   { "text": "onAccent", "size": 16, "weight": "bold" },
    "dock":       { "fill": "none", "border": "line", "text": "text", "radius": 0 },
    "edit":       { "fill": "none", "border": "line", "text": "text", "radius": 0, "size": 20 },
    "editWord":   { "text": "textMuted", "size": 10 },
    "search":     { "fill": "surface", "text": "text", "size": 15, "radius": 0 },
    "result":     { "text": "text", "size": 14, "radius": 0 },
    "tab":        { "text": "text", "fillOn": "accent", "textOn": "onAccent", "size": 14, "radius": 0 },
    "drawerApps": { "text": "text" },
    "panel":      { "fill": "surface", "border": "line", "text": "text", "size": 17, "weight": "bold", "radius": 0 }
  },
  "screens": {
    "home": [
      { "root": { "pad": [8, 0, 0, 0], "column": [
        { "pad": [0, 12], "column": [{ "slot": "home.dock", "height": 76 }] },
        { "slot": "home.pages", "weight": 1 },
        { "slot": "home.dots" },
        { "slot": "home.apps", "height": 56 }
      ] } },
      { "when": "wide", "root": { "column": [
        { "slot": "home.pages", "weight": 1 },
        { "height": 68, "row": [
          { "slot": "home.dock", "weight": 1 }, { "slot": "home.dots", "width": 110 }, { "slot": "home.apps", "width": 130 }
        ] }
      ] } }
    ],
    "edit": [{ "root": { "pad": [8, 0, 0, 0], "column": [
      { "pad": [0, 12], "column": [{ "slot": "home.dock", "height": 76 }] },
      { "slot": "home.pages", "weight": 1 },
      { "slot": "home.dots" },
      { "height": 120, "pad": [0, 12, 8, 12], "gap": 4, "grid": [
        ["edit.wallpaper", "edit.add-page", "edit.widgets"],
        ["edit.remove-page", "edit.settings", "edit.done"]
      ] }
    ] } }],
    "drawer": [
      { "root": { "pad": [8, 0, 0, 0], "column": [
        { "pad": [0, 12], "column": [{ "slot": "drawer.search", "height": 48 }] },
        { "pad": [0, 12], "column": [{ "slot": "drawer.results" }] },
        { "pad": [0, 12], "column": [{ "slot": "drawer.tabs" }] },
        { "slot": "drawer.apps", "weight": 1, "columns": 2 },
        { "slot": "drawer.dots", "height": 28 }
      ] } },
      { "when": "low", "root": { "column": [
        { "pad": [0, 12], "column": [{ "slot": "drawer.search", "height": 44 }] },
        { "pad": [0, 12], "column": [{ "slot": "drawer.results" }] },
        { "slot": "drawer.apps", "weight": 1, "columns": 2 }
      ] } }
    ]
  }
}"""

/** The manifests that come with the launcher; the tests check that each is clean. */
internal val launcherManifests: List<String> = listOf(PAPER, RAIL, MONO)

/** The launcher's skins and the one chosen, kept in [settings]. */
fun launcherSkins(settings: SettingsStore = SettingsStore.inMemory()): SkinHost = SkinHost(LauncherContract, launcherManifests, settings, ::reasonOf)
