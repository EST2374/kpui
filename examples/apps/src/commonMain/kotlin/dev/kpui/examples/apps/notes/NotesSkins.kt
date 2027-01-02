package dev.kpui.examples.apps.notes

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.reasonOf
import dev.kpui.skin.*

/** The notes' own icons, on the 24 unit grid of [AppIcons]. */
internal object NoteIcons {
    const val Pin = "M9 4h6l-1 6 3 3v1H7v-1l3-3zM12 14v6"
    const val Trash = AppIcons.Trash
    const val Share = AppIcons.Share
    const val Checklist = "M4 6.5l1.8 1.8L9 5M4 13.5l1.8 1.8L9 12M12 7h8M12 14h8M12 20h8M4.5 19.5h3"
    const val Close = "M7 7l10 10M17 7 7 17"
    const val Read = "M3 5.5C5.5 4.5 8.5 4.5 12 6.5c3.5-2 6.5-2 9-1V19c-2.5-1-5.5-1-9 1-3.5-2-6.5-2-9-1zM12 6.5V20"
    const val Edit = AppIcons.Edit
    const val Present = "M3 4h18v12H3zM12 16v4M8 20h8M10 7.5v5l4.5-2.5z"
    const val Markdown = "M3 6h18v12H3zM6.5 15V9l2.5 3 2.5-3v6M15.5 9v6M13.5 13l2 2 2-2"
    const val Components = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"
}

/**
 * What the notes promise their skins: the list, and an open note to write and to read, by names that stay. The
 * trash, the account and the slides are the app's own, in the skin's colours. `docs/SKINS.md` has it
 * for designers.
 */
object NotesContract : SkinContract("notes", version = 1, OWN_LOOK) {
    // With the drop that the apps are designed with (AppLook without a choice).
    override val light: Theme = notesThemes().light.withCorners(CornerStyle.Drop, 10.px)
    override val dark: Theme = notesThemes().dark.withCorners(CornerStyle.Drop, 10.px)

    // ---- the list ---------------------------------------------------------------------------

    val title = value("list.title", role = "title", label = "Title", sample = "Notes", heading = true)

    /** The button for a wish or a fault, with the form it opens. */
    val feedback = area("list.feedback", role = "tool", label = "Send feedback", room = Size(40f, 40f), clipped = false) { _, scale ->
        center()
        icon(FeedbackButton.FeedbackIcon) { size((20f * scale).px); stroke(1.8f) }
    }
    val trash = action("list.trash", role = "tool", label = "Trash", icon = NoteIcons.Trash)

    /** Exports the notes, opens the sync, and the page with the skins. */
    val listMenu = action("list.menu", role = "tool", label = "More", icon = AppIcons.MoreVertical, filled = true)
    val search = area("list.search", role = "search", label = "Search", room = Size(120f, 44f), clipped = false) { look, scale ->
        justifyCenter(); px((16 * scale).px)
        text("Search notes") { size((look.size * scale).px); maxLines(1); ellipsis() }
    }
    val notes = area(
        "list.notes", role = "list", label = "Notes", room = Size(240f, 32f), mostColumns = 3,
        inside = mapOf("heading" to null, "card" to null, "cardText" to "card"), preview = { look, scale -> sampleCards(look.columns ?: 1, scale) },
    )
    val new = action("list.new", role = "new", label = "New note", icon = AppIcons.Plus, word = SlotWord("New note", "newWord"))

    val list = screen("list", slots, flowing = true, typed = listOf(search, notes))

    // ---- an open note -----------------------------------------------------------------------

    /** Not there while the list is beside the note. */
    val back = action("note.back", role = "tool", label = "Back", icon = AppIcons.Back, collapses = true)

    /** To the formatted note, and from there to writing again. */
    val mode = action("note.mode", role = "tool", label = "Read", icon = NoteIcons.Read, icons = mapOf("write" to NoteIcons.Edit))
    val pin = toggle("note.pin", role = "tool", label = "Pin", icon = NoteIcons.Pin)
    /** Not there where the host has nothing to share with. */
    val share = action("note.share", role = "tool", label = "Share", icon = NoteIcons.Share, collapses = true)
    val noteMenu = action("note.menu", role = "tool", label = "More", icon = AppIcons.MoreVertical, filled = true)
    val page = area(
        "note.page", role = "page", label = "Note", room = Size(240f, 56f), inside = mapOf("pageTitle" to null),
        preview = { look, scale -> samplePage(look, scale) },
    )

    /** What can be put into the note: Markdown, and what the note draws. */
    val insert = action("note.insert", role = "insert", label = "Insert", icon = AppIcons.Plus, icons = mapOf("open" to NoteIcons.Close))
    val checklist = action("note.checklist", role = "checklist", label = "Checklist", icon = NoteIcons.Checklist, word = SlotWord("Checklist", "checklistWord"))
    val edited = value("note.edited", role = "edited", label = "Saved", sample = "Edited 12:30")

    private val above = listOf(back, mode, pin, share, noteMenu, page)

    /** A note that is written on. */
    val writing = screen("note", above + listOf(insert, checklist, edited), flowing = true, typed = listOf(page, insert, checklist))

    /** The same as its Markdown says it looks. */
    val reading = screen("reading", above + edited, flowing = true)
}

// What stands for the notes in a skin's picture: three of them, as the list draws its own.
private fun Div.sampleCards(columns: Int, scale: Float) {
    val skin = CurrentSkin.current ?: return
    val card = skin.look("card")
    val words = skin.look("cardText")
    col(); gap((8 * scale).px); px((12 * scale).px)
    val notes = listOf("Shopping" to "Milk, bread, apples", "Trip" to "Tickets, charger", "Soup" to "Two onions, one leek", "Ideas" to "A garden on the roof")
    for (line in notes.chunked(columns)) div {
        row(); gap((8 * scale).px); flexNone()
        for ((title, text) in line) div {
            col(); flex1(); minW(0.px); gap((6 * scale).px); p((14 * scale).px)
            bg(card)
            if (card.radius > 0f) corners((card.radius * scale).px, card.corners)
            card.border?.let { border((1.5f * scale).px, it) }
            text(title) { size((card.size * scale).px); weight(card.weight); card.font?.let { fontFamily(it) }; color(card.text); maxLines(1); ellipsis() }
            text(text) { size((words.size * scale).px); weight(words.weight); words.font?.let { fontFamily(it) }; color(words.text); maxLines(1); ellipsis() }
        }
    }
}

// And an open note.
private fun Div.samplePage(look: SlotLook, scale: Float) {
    val title = CurrentSkin.current?.look("pageTitle") ?: return
    col(); gap((12 * scale).px); px((20 * scale).px)
    text("Shopping") { size((title.size * scale).px); weight(title.weight); title.font?.let { fontFamily(it) }; color(title.text); maxLines(1) }
    for (line in listOf("Milk", "Bread", "Apples")) text(line) { size((look.size * scale).px); weight(look.weight); look.font?.let { fontFamily(it) }; color(look.text); maxLines(1) }
}

/** The app's own look, as a manifest like any other. */
private const val OWN_LOOK = """{
  "format": 1, "app": "notes", "contract": 1, "id": "default", "name": "kpui",
  "tokens": {
    "colors": { "light": { "newEdge": "#246f45" }, "dark": { "newEdge": "#5abe85" } }
  },
  "styles": {
    "float":         { "fill": "surface", "radius": 20, "floats": true },
    "title":         { "text": "text", "size": 24, "weight": "medium", "align": "start" },
    "tool":          { "text": "text", "size": 24, "radius": 24, "corners": "round" },
    "search":        { "fill": "surface", "text": "text", "size": 14, "radius": 20 },
    "list":          { "text": "text", "size": 14 },
    "heading":       { "text": "textMuted", "size": 13, "weight": "medium" },
    "card":          { "fill": "surface", "text": "text", "size": 17, "weight": "medium", "radius": 18 },
    "cardText":      { "text": "textMuted", "size": 14 },
    "new":           { "fill": "accent", "text": "onAccent", "size": 28, "radius": 22, "stroke": 2, "word": "none", "border": "newEdge" },
    "newWord":       { "size": 15, "weight": "medium" },
    "page":          { "text": "text", "size": 17 },
    "pageTitle":     { "text": "text", "size": 24, "weight": "medium" },
    "insert":        { "fill": "accent", "text": "onAccent", "size": 28, "radius": 22, "stroke": 2, "border": "newEdge" },
    "bar":           { "fill": "surface" },
    "checklist":     { "text": "accent", "size": 22, "radius": 14, "stroke": 1.7, "word": "beside" },
    "checklistWord": { "text": "text", "size": 14, "weight": "medium" },
    "edited":        { "text": "textMuted", "size": 12, "align": "end" }
  },
  "screens": {
    "list": [
      { "root": {
        "page": "list.notes",
        "top": { "height": 112, "column": [
          { "height": 60, "pad": [5, 12, 5, 24], "gap": 6, "row": [
            { "slot": "list.title", "weight": 1 },
            { "style": "float", "row": [{ "slot": "list.feedback" }, { "slot": "list.trash", "width": 44 }, { "slot": "list.menu", "width": 44 }] }
          ] },
          { "height": 52, "pad": [0, 12, 8, 12], "row": [{ "slot": "list.search", "weight": 1 }] }
        ] },
        "bottom": { "height": 96, "pad": [12, 20, 24, 20], "row": [{ "space": 1 }, { "slot": "list.new", "width": 60 }] }
      } },
      { "when": "beside",
        "styles": { "new": { "fill": "none", "border": "none", "text": "text", "size": 24, "radius": 24, "corners": "round", "stroke": 1.8 } },
        "root": {
          "page": "list.notes",
          "top": { "height": 112, "column": [
            { "height": 60, "pad": [5, 12, 5, 24], "gap": 6, "row": [
              { "slot": "list.title", "weight": 1 },
              { "style": "float", "row": [{ "slot": "list.feedback" }, { "slot": "list.new", "width": 44 }, { "slot": "list.trash", "width": 44 }, { "slot": "list.menu", "width": 44 }] }
            ] },
            { "height": 52, "pad": [0, 12, 8, 12], "row": [{ "slot": "list.search", "weight": 1 }] }
          ] }
        } },
      { "when": "low", "root": {
        "page": "list.notes",
        "top": { "height": 52, "pad": [0, 12, 8, 12], "row": [{ "slot": "list.search", "weight": 1 }] }
      } }
    ],
    "note": [
      { "root": { "column": [
        { "weight": 1, "page": "note.page",
          "top": { "height": 60, "pad": [5, 12], "gap": 6, "row": [
            { "style": "float", "row": [{ "slot": "note.back", "width": 44 }] },
            { "space": 1 },
            { "style": "float", "row": [{ "slot": "note.mode", "width": 44 }, { "slot": "note.pin", "width": 44 }, { "slot": "note.share", "width": 44 }, { "slot": "note.menu", "width": 44 }] }
          ] },
          "bottom": { "height": 72, "pad": [0, 20, 12, 20], "row": [{ "space": 1 }, { "slot": "note.insert", "width": 60 }] }
        },
        { "style": "bar", "height": 52, "pad": [2, 84, 2, 14], "row": [{ "slot": "note.checklist" }, { "slot": "note.edited", "weight": 1 }] }
      ] } },
      { "when": "low", "root": { "column": [
        { "weight": 1, "page": "note.page" },
        { "style": "bar", "height": 52, "pad": [2, 14, 2, 14], "gap": 22, "row": [
          { "slot": "note.checklist" }, { "slot": "note.edited", "weight": 1 }, { "slot": "note.insert", "width": 44 }
        ] }
      ] } }
    ],
    "reading": [
      { "styles": { "edited": { "align": "start" } },
        "root": { "column": [
          { "weight": 1, "page": "note.page",
            "top": { "height": 60, "pad": [5, 12], "gap": 6, "row": [
              { "style": "float", "row": [{ "slot": "note.back", "width": 44 }] },
              { "space": 1 },
              { "style": "float", "row": [{ "slot": "note.mode", "width": 44 }, { "slot": "note.pin", "width": 44 }, { "slot": "note.share", "width": 44 }, { "slot": "note.menu", "width": 44 }] }
            ] }
          },
          { "height": 40, "pad": [0, 20], "row": [{ "slot": "note.edited", "weight": 1 }] }
        ] } }
    ]
  }
}"""

/** A notebook: serif, ruled cards without corners, everything that is done to a note along the foot. */
private const val PAPER = """{
  "format": 1, "app": "notes", "contract": 1,
  "id": "dev.kpui.paper", "name": "Paper", "author": "kpui",
  "tokens": {
    "colors": {
      "light": { "window": "#fbf7ee", "surface": "#f1eadb", "text": "#2a2420", "textMuted": "#6b6054", "accent": "#9a3b26", "onAccent": "#fff8ec", "danger": "#a3222b", "line": "#d9cdb6" },
      "dark": { "window": "#1b1815", "surface": "#2a2521", "text": "#efe6d8", "textMuted": "#b3a797", "accent": "#e79a7e", "onAccent": "#2a120a", "danger": "#ff8f85", "line": "#4a423a" }
    },
    "corners": "square", "font": "serif"
  },
  "styles": {
    "title":    { "size": 34, "weight": "normal" },
    "search":   { "fill": "window", "border": "line", "radius": 4, "size": 16 },
    "heading":  { "text": "accent", "size": 15, "weight": "normal" },
    "card":     { "fill": "window", "border": "line", "radius": 4, "size": 20, "weight": "normal" },
    "cardText": { "size": 15 },
    "new":      { "radius": 4, "size": 22, "word": "beside", "border": "none" },
    "newWord":  { "size": 17, "weight": "normal" },
    "page":     { "size": 18 },
    "pageTitle": { "size": 30, "weight": "normal" },
    "insert":   { "fill": "none", "text": "accent", "border": "none", "radius": 4 },
    "foot":     { "fill": "surface" }
  },
  "screens": {
    "list": [{ "root": { "column": [
      { "height": 64, "pad": [8, 8, 8, 24], "row": [
        { "slot": "list.title", "weight": 1 }, { "slot": "list.feedback" }, { "slot": "list.trash" }, { "slot": "list.menu" }
      ] },
      { "slot": "list.notes", "weight": 1 },
      { "style": "foot", "height": 64, "pad": [8, 12], "gap": 10, "row": [
        { "slot": "list.search", "weight": 1 }, { "slot": "list.new", "width": 148 }
      ] }
    ] } }],
    "note": [{ "styles": { "edited": { "align": "center" }, "checklist": { "word": "none" } }, "root": { "column": [
      { "height": 36, "pad": [6, 20], "row": [{ "slot": "note.edited", "weight": 1 }] },
      { "slot": "note.page", "weight": 1 },
      { "style": "foot", "height": 60, "pad": [6, 8], "row": [
        { "slot": "note.back" }, { "space": 1 }, { "slot": "note.checklist", "width": 48 }, { "slot": "note.insert", "width": 48 },
        { "space": 1 }, { "slot": "note.mode" }, { "slot": "note.pin" }, { "slot": "note.share" }, { "slot": "note.menu" }
      ] }
    ] } }],
    "reading": [{ "styles": { "edited": { "align": "center" } }, "root": { "column": [
      { "height": 36, "pad": [6, 20], "row": [{ "slot": "note.edited", "weight": 1 }] },
      { "slot": "note.page", "weight": 1 },
      { "style": "foot", "height": 60, "pad": [6, 8], "row": [
        { "slot": "note.back" }, { "space": 1 }, { "slot": "note.mode" }, { "slot": "note.pin" }, { "slot": "note.share" }, { "slot": "note.menu" }
      ] }
    ] } }]
  }
}"""

/** Dark at every hour: the notes as tiles in two columns, and one dock over them, where the thumb is. */
private const val DOCK = """{
  "format": 1, "app": "notes", "contract": 1,
  "id": "dev.kpui.dock", "name": "Dock", "author": "kpui",
  "tokens": {
    "colors": {
      "dark": { "window": "#0e1020", "surface": "#1c2038", "text": "#eef0ff", "textMuted": "#a9afd4", "accent": "#ffb454", "onAccent": "#2b1800", "danger": "#ff8a8a", "dock": "#2a3056" }
    },
    "corners": "round"
  },
  "styles": {
    "title":     { "size": 30, "weight": "bold", "align": "center" },
    "dock":      { "fill": "dock", "radius": 32, "floats": true },
    "search":    { "fill": "window", "radius": 22 },
    "heading":   { "size": 12, "weight": "semibold" },
    "card":      { "radius": 22, "size": 16, "weight": "semibold" },
    "cardText":  { "size": 13 },
    "new":       { "radius": 24, "size": 26, "border": "none" },
    "pageTitle": { "size": 28, "weight": "bold" },
    "insert":    { "radius": 24, "border": "none" },
    "checklist": { "word": "none" },
    "edited":    { "align": "center" }
  },
  "screens": {
    "list": [{ "root": {
      "page": "list.notes", "columns": 2,
      "top": { "height": 72, "pad": [8, 24], "row": [{ "slot": "list.title", "weight": 1 }] },
      "bottom": { "height": 96, "pad": [12, 12, 16, 12], "column": [
        { "style": "dock", "height": 64, "pad": 8, "row": [
          { "slot": "list.menu", "width": 44 }, { "slot": "list.trash", "width": 44 }, { "slot": "list.feedback" },
          { "slot": "list.search", "weight": 1 }, { "width": 8, "column": [] }, { "slot": "list.new", "width": 48 }
        ] }
      ] }
    } }],
    "note": [{ "root": {
      "page": "note.page",
      "top": { "height": 52, "pad": [4, 24], "row": [{ "slot": "note.edited", "weight": 1 }] },
      "bottom": { "height": 88, "pad": [8, 6, 16, 6], "column": [
        { "style": "dock", "height": 64, "pad": [8, 6], "row": [
          { "slot": "note.back", "width": 44 }, { "slot": "note.mode", "width": 44 }, { "slot": "note.pin", "width": 44 }, { "slot": "note.share", "width": 44 },
          { "space": 1 }, { "slot": "note.menu", "width": 44 }, { "slot": "note.checklist", "width": 44 }, { "width": 6, "column": [] }, { "slot": "note.insert", "width": 48 }
        ] }
      ] }
    } }],
    "reading": [{ "root": {
      "page": "note.page",
      "top": { "height": 52, "pad": [4, 24], "row": [{ "slot": "note.edited", "weight": 1 }] },
      "bottom": { "height": 88, "pad": [8, 12, 16, 12], "column": [
        { "style": "dock", "height": 64, "pad": [8, 12], "row": [
          { "slot": "note.back" }, { "space": 1 }, { "slot": "note.mode" }, { "slot": "note.pin" }, { "slot": "note.share" }, { "slot": "note.menu" }
        ] }
      ] }
    } }]
  }
}"""

/** An index: the buttons one under the other in a rail at the left, and the notes as close together as lines. */
private const val INDEX = """{
  "format": 1, "app": "notes", "contract": 1,
  "id": "dev.kpui.index", "name": "Index", "author": "kpui",
  "tokens": {
    "colors": {
      "light": { "window": "#ffffff", "surface": "#eef1f4", "text": "#101820", "textMuted": "#55616d", "accent": "#0b57d0", "onAccent": "#ffffff", "danger": "#b3261e", "rail": "#14202e", "onRail": "#e8eef5" },
      "dark": { "window": "#0b0f14", "surface": "#18202a", "text": "#e8eef5", "textMuted": "#9fb0c2", "accent": "#8ab4ff", "onAccent": "#06214d", "danger": "#ff8a80", "rail": "#1d2937", "onRail": "#e8eef5" }
    },
    "corners": "square"
  },
  "styles": {
    "rail":      { "fill": "rail" },
    "title":     { "size": 20, "weight": "bold" },
    "tool":      { "text": "onRail", "textOn": "#ffd166", "radius": 8 },
    "search":    { "radius": 6 },
    "heading":   { "text": "accent", "size": 12, "weight": "bold" },
    "card":      { "fill": "none", "size": 15, "weight": "semibold", "radius": 6 },
    "cardText":  { "size": 13 },
    "new":       { "radius": 8, "size": 26, "border": "none" },
    "page":      { "size": 16 },
    "pageTitle": { "size": 22, "weight": "bold" },
    "insert":    { "radius": 8, "border": "none" },
    "checklist": { "text": "onRail", "word": "none", "radius": 8 },
    "edited":    { "text": "onRail", "align": "start" }
  },
  "screens": {
    "list": [{ "root": { "row": [
      { "style": "rail", "width": 56, "pad": [8, 4], "gap": 2, "column": [
        { "slot": "list.new", "height": 48 }, { "space": 1 }, { "slot": "list.trash" }, { "slot": "list.feedback" }, { "slot": "list.menu" }
      ] },
      { "weight": 1, "column": [
        { "height": 44, "pad": [6, 24, 0, 24], "row": [{ "slot": "list.title", "weight": 1 }] },
        { "height": 56, "pad": [4, 12, 8, 12], "row": [{ "slot": "list.search", "weight": 1 }] },
        { "slot": "list.notes", "weight": 1 }
      ] }
    ] } }],
    "note": [{ "root": { "row": [
      { "style": "rail", "width": 56, "pad": [2, 4], "column": [
        { "height": 236, "grid": [["note.back"], ["note.mode"], ["note.checklist"], ["note.insert"], ["note.menu"]] },
        { "space": 1 }
      ] },
      { "weight": 1, "column": [
        { "style": "rail", "height": 48, "pad": [0, 4, 0, 12], "row": [{ "slot": "note.edited", "weight": 1 }, { "slot": "note.pin" }, { "slot": "note.share" }] },
        { "slot": "note.page", "weight": 1 }
      ] }
    ] } }],
    "reading": [{ "root": { "row": [
      { "style": "rail", "width": 56, "pad": [2, 4], "column": [
        { "height": 236, "grid": [["note.back"], ["note.mode"], ["note.pin"], ["note.share"], ["note.menu"]] },
        { "space": 1 }
      ] },
      { "weight": 1, "column": [
        { "style": "rail", "height": 48, "pad": [0, 12], "row": [{ "slot": "note.edited", "weight": 1 }] },
        { "slot": "note.page", "weight": 1 }
      ] }
    ] } }]
  }
}"""

/** The manifests that come with the notes; the tests check that each is clean. */
internal val notesManifests: List<String> = listOf(PAPER, DOCK, INDEX)

/** The notes' skins and the one chosen, kept in [settings]. Those of the user that have pictures are kept in [files]; without it they cannot be added. */
fun notesSkins(settings: SettingsStore = SettingsStore.inMemory(), files: SkinFiles? = null): SkinHost =
    SkinHost(NotesContract, notesManifests, settings, files, ::reasonOf)
