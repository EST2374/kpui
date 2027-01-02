package dev.kpui.examples.apps.notes

import dev.kpui.*
import dev.kpui.examples.apps.topNotices
import dev.kpui.examples.apps.tickCorners
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.counted
import dev.kpui.examples.apps.listHalf
import dev.kpui.examples.apps.nothingOpen
import dev.kpui.examples.apps.pageWidth
import dev.kpui.examples.apps.sideBySide
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.moving
import dev.kpui.examples.apps.whatsNew
import dev.kpui.examples.apps.notes.markdown.*
import dev.kpui.skin.*

/** The notes app's light and dark theme, starting in [mode]: the default apps' look and green. */
fun notesThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode, snackbars = true)

/** How high the bar over the trash is. */
private const val TRASH_BAR = 64f

/** What a note tinted [color] shows in this theme: its card, its page, its swatch. */
internal fun tinted(theme: Theme, color: NoteColor): Color = when (color) {
    NoteColor.None -> theme.palette.surface
    else -> rgb(if (theme.isDark) color.dark else color.light)
}

/** What the app shows of a sync with an account, where the host has one ([NotesView]); the notes do without. */
interface NotesAccount {
    /** The account screen, with the back arrow of the notes' screens. */
    fun view(onBack: () -> Unit): View

    /** Adds what the user has to know before the sync goes on, if there is anything; [look] changes its box. */
    fun ParentElement.notice(look: Div.() -> Unit)
}

/**
 * The notes app (APPS-ROADMAP.md, W3): the list with a search and the pinned notes on top, a
 * note open for writing, and the trash. On a tablet the list stays beside the note.
 */
class NotesView(
    val model: NotesModel,
    val themes: Themes = notesThemes(),
    /** The sync with kpui-backend, where the host offers it: the list's menu opens its account screen. */
    private val sync: NotesAccount? = null,
    /** The skins and the one chosen; the host keeps the choice in its settings. */
    val skins: SkinHost = notesSkins(),
) : View() {
    private val look = SkinThemes(skins, themes)

    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Notes")

    // What a delete asks before it happens.
    private var asking: Confirmation? by state(null)

    // The open note's editor is a view of its own: typing renders it and not the list.
    private var editor: NoteEditorView? = null

    // The presentation is a view of its own too: turning a slide renders it alone.
    private val presentation by lazy { PresentationView(model, themes) }

    // The account screen of the sync, a view of its own like the editor.
    private val account by lazy { sync?.view(onBack = { model.back() }) }

    private fun editorFor(draft: NoteDraft): NoteEditorView =
        editor?.takeIf { it.draft === draft } ?: NoteEditorView(model, draft, look).also { editor = it }

    override fun render(): Element = surface(look) {
        bg(theme.palette.window)
        skinSheet(look, NotesContract.list, NotesContract.writing)
        onFileDrop { event -> event.files.firstOrNull()?.let(skins::offer) }
        // Slides have the whole window.
        val beside = sideBySide() && model.nav.top !is NotesScreen.Present
        if (beside) {
            row()
            listHalf { listScreen() }
        } else {
            col()
        }
        navHost(model.nav, back = model::back, style = { minW(0.px) }) { screen ->
            when (screen) {
                NotesScreen.List -> if (beside) nothingOpen(NoteIcons.Edit, "Choose a note, or write a new one.") else listScreen()
                is NotesScreen.Open -> model.draft?.takeIf { it.name == screen.name }?.let { child(editorFor(it)) }
                NotesScreen.Trash -> trashScreen()
                is NotesScreen.Present -> child(presentation)
                NotesScreen.Account -> account?.let { child(it) }
            }
        }
        confirmDialog(asking, onClose = { asking = null })
    }

    // -----------------------------------------------------------------------------------------
    // The list
    // -----------------------------------------------------------------------------------------

    /** Whether the list's menu is open. */
    private var listMenuOpen by state(false)

    /** One entry of the list: a heading over a group, or a row of one or two cards. */
    private sealed interface Entry {
        data class Heading(val text: String) : Entry
        data class Cards(val notes: List<Note>) : Entry
    }

    private val list = NotesContract.list.bind {
        NotesContract.title shows { "Notes" }
        NotesContract.feedback draws { row(); center(); child(feedback) }
        NotesContract.trash does { model.openTrash() }
        NotesContract.listMenu does { listMenuOpen = !listMenuOpen }
        NotesContract.listMenu holds {
            menu(listMenuOpen, onClose = { listMenuOpen = false }, placement = Placement.BelowEnd) {
                item(if (model.exporting) "Exporting…" else "Export to a folder") { model.export() }.id("menu-export")
                if (sync != null) item("Sync") { listMenuOpen = false; model.openAccount() }.id("menu-sync")
                item("Look") { listMenuOpen = false; skins.open() }.id("menu-look")
            }
        }
        NotesContract.search draws { look -> searchField(look) }
        NotesContract.notes draws { look -> inInk(look) { notesPage(it, look) } }
        NotesContract.new does { model.create() }
    }

    private fun Div.listScreen() {
        // The screen's box is absolute already, which places the bar below.
        skinned(list, look.worn, list.size() ?: SizeRule.Beside.takeIf { sideBySide() })
        val trashed = model.trashed
        val exported = model.exported
        if (trashed != null) undoBar(trashed) else if (model.unsaved != null) unsavedBar(model) else if (exported != null) exportBar(exported)
        else if (model.pictureProblem != null || model.adding > 0) pictureBar(model) else unreadBar(model)
    }

    private fun Div.searchField(look: SlotLook) {
        row(); itemsCenter()
        val palette = theme.palette.inkOf(look, look.fill ?: theme.palette.window)
        // The glass and the button stand by the theme's height of a control.
        themed(theme.copy(metrics = theme.metrics.copy(controlHeight = (if (look.border == null) 44 else 41).px), palette = palette)) {
            flex1(); minW(0.px)
            searchField(model.query, "Search notes", field = {
                includeComposition(); id("note-search"); corners(look.radius.px, look.corners); textSize(look.size.px)
                // With a ground and no edge of the skin's it may lie over the notes, and has the edge of what does.
                if (look.border != null || look.fill == null) { bg(Color.Transparent); border(0.px, Color.Transparent) }
                else { bg(look.fill!!); floatingEdge() }
            }) { model.query = it }
        }
    }

    /** The list, which runs on under what the skin has over its ends. */
    private fun Div.notesPage(box: Div, look: SlotLook) {
        val room = look.inset.top.px
        box.apply {
            val top = topNotices(room) {
                sync?.apply { notice { mx(16.px); mb(8.px) } }
                whatsNew { mx(16.px); mb(8.px) }
                moving { mx(16.px); mb(8.px) }
            }
            notesList(top, look)
        }
    }

    private fun Div.notesList(top: Px, look: SlotLook) {
        val palette = theme.palette
        val wide = if (pageWidth() >= 640f && !sideBySide()) 2 else 1
        val columns = maxOf(look.columns ?: 1, wide)
        val pinned = model.pinnedNotes
        val others = model.otherNotes
        val entries = ArrayList<Entry>()
        if (pinned.isNotEmpty()) {
            entries += Entry.Heading("Pinned")
            pinned.chunked(columns).forEach { entries += Entry.Cards(it) }
            if (others.isNotEmpty()) entries += Entry.Heading("Others")
        }
        others.chunked(columns).forEach { entries += Entry.Cards(it) }
        when {
            !model.loaded -> div { flex1() }
            entries.isEmpty() -> div {
                col(); flex1(); center(); px(32.px); pt(top)
                val text = when {
                    model.query.isNotBlank() -> "No note matches."
                    model.unread != null -> "Your notes could not be read. They are not deleted."
                    else -> "No notes yet. Tap + to write one."
                }
                text(text) { color(palette.textMuted); textCenter() }
            }
            else -> list(
                count = entries.size,
                key = { i -> entries[i].let { if (it is Entry.Heading) "h-${it.text}" else "n-${(it as Entry.Cards).notes.first().name}" } },
                estimatedHeight = 120.px,
                block = { id("notes-list"); flex1(); pt(top); pb(maxOf(look.inset.bottom, 16f).px); scrollPadding(top = top) },
            ) { index ->
                when (val entry = entries[index]) {
                    is Entry.Heading -> {
                        px(24.px); pt(12.px); pb(4.px)
                        text(entry.text) { written(lookOf("heading")) }
                    }
                    is Entry.Cards -> {
                        row(); gap(10.px); px(16.px); py(5.px); itemsStart()
                        for (note in entry.notes) noteCard(note)
                        repeat(columns - entry.notes.size) { div { flex1() } }
                    }
                }
            }
        }
    }

    private fun ParentElement.noteCard(note: Note) = div {
        val palette = theme.palette
        // On a colour that the user gave the note, a skin's words may not be readable.
        val tint = model.colorOf(note.name).takeIf { it != NoteColor.None }?.let { tinted(theme, it) }
        val card = lookOf("card").onTint(tint)
        val words = lookOf("cardText").let { if (tint != null) it.onTint(tint) else it }
        id("note-${note.name}"); col(); gap(6.px); flex1(); minW(0.px); p(14.px); cursorPointer()
        corners(card.radius.px, card.corners); card.fill?.let { bg(it) }; card.border?.let { border(1.5.px, it) }
        // Beside the list, the open note's card says that it is the one.
        if (sideBySide()) border(2.px, if (model.nav.top == NotesScreen.Open(note.name)) palette.accent else card.border ?: Color.Transparent)
        active { opacity(0.7f) }
        onClick { model.open(note) }
        val (title, body) = NoteText.split(note.text)
        if (title.isNotEmpty()) text(title) { written(card); ellipsis() }
        val lines = NoteText.preview(body, if (title.isEmpty()) 5 else 4)
        for (line in lines) {
            if (line.item) {
                div {
                    row(); itemsCenter(); gap(8.px)
                    tick(line.checked, 14f)
                    text(line.text) { written(words); ellipsis(); lineThrough(line.checked) }
                }
            } else {
                text(line.text) { written(words); maxLines(2) }
            }
        }
        val (done, all) = NoteText.progress(body)
        // The count below is of the whole list. Where the card shows only its start, a line says
        // how many more there are and how many of those are done: "2/5" under four items with
        // one tick looked like a wrong count. A list that begins further down has the count alone.
        val shown = lines.count { it.item }
        val hidden = all - shown
        if (shown > 0 && hidden > 0) {
            // Under the items' words, past their boxes.
            text(moreItems(hidden, done - lines.count { it.item && it.checked })) { written(words, 13f / 14f); pl(22.px); ellipsis() }
        }
        div {
            row(); itemsCenter(); gap(8.px); pt(2.px)
            text(shortWhen(note.modified)) { written(words, 12f / 14f) }
            if (all > 0) text("$done/$all") { written(words, 12f / 14f); weight(FontWeight.Medium); if (done == all && contrast(palette.accent, card.fill ?: palette.window) >= SMALL_TEXT) color(palette.accent) }
        }
    }

    // What a card says of the [hidden] checklist items it does not show, [done] of them ticked.
    private fun moreItems(hidden: Int, done: Int): String = "+$hidden more" + when (done) {
        0 -> ""
        hidden -> if (hidden == 1) ", done" else ", all done"
        else -> ", $done done"
    }

    /** "Moved to trash" with an undo, at the bottom while the move can be undone. */
    private fun Div.undoBar(note: Note) {
        snackbar(
            note.title.ifEmpty { "Note" } + " moved to trash",
            action = "Undo",
            onAction = model::undoTrash,
            style = { id("undo-bar"); right(96.px); bottom(28.px) },
        )
    }

    // -----------------------------------------------------------------------------------------
    // The trash
    // -----------------------------------------------------------------------------------------


    private fun Div.trashScreen() = underTop(height = TRASH_BAR.px, bar = { trashBar() }) { room -> trashList(room) }

    private fun Div.trashBar() {
        val palette = theme.palette
        div {
            row(); itemsCenter(); h(TRASH_BAR.px); px(12.px); flexNone(); gap(6.px)
            topHeading(back = if (!sideBySide()) ({ iconButton("trash-back", AppIcons.Back, "Back") { model.back() } }) else null) { text("Trash") { size(22.px) } }
            if (model.trash.isNotEmpty()) topActions {
                div {
                    id("empty-trash"); h(44.px); px(18.px); row(); center(); cursorPointer(); drop(20f)
                    active { bg(palette.surfacePressed) }
                    onClick {
                        asking = Confirmation(
                            "Empty the trash?", "${model.trash.size} ${if (model.trash.size == 1) "note is" else "notes are"} deleted for good.", "Delete",
                        ) { model.emptyTrash() }
                    }
                    text("Empty") { size(14.px); weight(FontWeight.Medium); color(palette.danger) }
                }
            }
        }
    }

    private fun Div.trashList(room: Px) {
        val palette = theme.palette
        // In the list and not over it, so that the notes run on under the bar.
        fun ParentElement.rule() = text("Notes are deleted ${NotesModel.TRASH_DAYS} days after they were moved here.") {
            px(24.px); pb(8.px); size(13.px); color(palette.textMuted)
        }
        val trash = model.trash
        if (trash.isEmpty()) {
            div { col(); flexNone(); pt(room); rule() }
            div {
                col(); flex1(); center()
                text("The trash is empty.") { color(palette.textMuted) }
            }
        } else {
            list(count = trash.size + 1, key = { if (it == 0) "rule" else "t-${trash[it - 1].name}" }, estimatedHeight = 110.px, block = { id("trash-list"); flex1(); pt(room); scrollPadding(top = room) }) { index ->
                if (index == 0) {
                    rule()
                    return@list
                }
                val note = trash[index - 1]
                col(); gap(6.px); mx(16.px); my(5.px); p(14.px); drop(18f); bg(palette.surface)
                val (title, body) = NoteText.split(note.text)
                if (title.isNotEmpty()) text(title) { size(17.px); weight(FontWeight.Medium); ellipsis() }
                NoteText.preview(body, 1).firstOrNull()?.let { line -> text(line.text) { size(14.px); color(palette.textMuted); ellipsis() } }
                div {
                    row(); itemsCenter(); gap(8.px)
                    val days = model.daysLeft(note)
                    text(if (days == 1) "1 day left" else "$days days left") { flex1(); size(12.px); color(palette.textMuted) }
                    smallButton("restore-${note.name}", "Restore", palette.accent) { model.restore(note) }
                    smallButton("delete-${note.name}", "Delete", palette.danger) {
                        asking = Confirmation("Delete this note for good?", "${title.ifEmpty { "The note" }} cannot be brought back.", "Delete") { model.deleteForever(note) }
                    }
                }
            }
        }
    }

    private fun ParentElement.smallButton(key: String, label: String, color: Color, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); h(36.px); px(12.px); row(); center(); cursorPointer(); drop(12f)
        active { bg(palette.surfacePressed) }
        onClick { onTap() }
        text(label) { size(14.px); weight(FontWeight.Medium); color(color) }
    }

    /** When a note was changed, short: the time today, the day before. */
    private fun shortWhen(millis: Long): String {
        val dates = model.dates
        val day = dates.day(millis)
        return if (day == dates.day(dates.now())) dates.time(millis) else dates.shortDate(day)
    }
}

/**
 * The open note: the title, the text and checklist items each in a field of their own, and a
 * bar with what can be done with them. The fields have no frame; the note is the page.
 */
class NoteEditorView(private val model: NotesModel, val draft: NoteDraft, private val look: SkinThemes) : View() {
    private var menuOpen by state(false)

    // What a delete asks before it happens.
    private var asking: Confirmation? by state(null)

    // Which toggle lists the reading view has folded; a change renders the note again.
    private val toggles = MdToggles { notify() }

    override fun render(): Element = div {
        val palette = theme.palette
        col(); flex1(); minH(0.px); relative()
        // A note's colour tints its page, to read and to write; a plain one keeps the window's.
        val color = model.colorOf(draft.name)
        if (color != NoteColor.None) bg(tinted(theme, color))
        confirmDialog(asking, onClose = { asking = null })
        // The note runs on under its bar and the status bar, in its own colour (docs/LOOK.md, "The top is the page's").
        val screen = if (draft.reading) reading else writing
        skinned(screen, look.worn, ground = if (color != NoteColor.None) tinted(theme, color) else null)
        exportedAbove()
    }

    private val writing = NotesContract.writing.bind {
        above()
        NotesContract.page draws { look -> tint(); inInk(look.onTint(tintOf())) { it.writingPage(look) } }
        NotesContract.insert does { fabOpen = !fabOpen }
        NotesContract.insert looksLike { if (fabOpen) "open" else null }
        NotesContract.insert holds { insertMenus() }
        NotesContract.checklist does { draft.addItem() }
        NotesContract.edited shows { editedWhen() }
    }

    private val reading = NotesContract.reading.bind {
        above()
        NotesContract.page draws { look -> tint(); inInk(look.onTint(tintOf())) { it.readingPage(look) } }
        NotesContract.edited shows { editedWhen() }
    }

    /** What both have: the buttons that are at the top in the app's own look. */
    private fun Bindings.above() {
        NotesContract.back does { model.close() }
        NotesContract.back isThereWhen { !sideBySide() }
        NotesContract.mode does { model.readMode(!draft.reading) }
        NotesContract.mode looksLike { if (draft.reading) "write" else null }
        NotesContract.mode isSpokenAs { if (draft.reading) "Edit" else "Read" }
        NotesContract.pin does { model.togglePin(draft.name) }
        NotesContract.pin isOnWhen { model.isPinned(draft.name) }
        NotesContract.share does { model.shareOpen() }
        NotesContract.noteMenu does { menuOpen = !menuOpen }
        NotesContract.noteMenu holds { noteMenu() }
    }

    // Over whatever the skin has behind the page: the colour is the user's.
    private fun Div.tint() {
        tintOf()?.let { bg(it) }
    }

    private fun Div.noteMenu() {
        val palette = theme.palette
        val color = model.colorOf(draft.name)
        menu(menuOpen, onClose = { menuOpen = false }, placement = Placement.BelowEnd) {
            section("Colour")
            div {
                row(); itemsCenter(); gap(6.px); px(10.px); pb(8.px); pt(2.px)
                for (swatch in NoteColor.entries) {
                    div {
                        id("color-${swatch.name}"); size(28.px); roundedFull(); flexNone(); cursorPointer()
                        touchOutset(3.px, 8.px)
                        label(swatch.label)
                        bg(tinted(theme, swatch))
                        when {
                            swatch == color -> border(2.px, palette.text)
                            swatch == NoteColor.None -> border(1.5.px, palette.border)
                        }
                        active { opacity(0.7f) }
                        onClick {
                            model.setColor(draft.name, swatch)
                            menuOpen = false
                        }
                    }
                }
            }
            item("Present") { menuOpen = false; model.present() }.id("present")
            if (draft.hasItems) {
                item("Untick all") { draft.uncheckAll() }
                item("Remove ticked items") { draft.removeChecked() }
            }
            item(if (model.exporting) "Exporting…" else "Export to a folder") {
                menuOpen = false
                model.export(draft.name)
            }.id("note-export")
            item("Move to trash") {
                menuOpen = false
                asking = Confirmation("Move this note to the trash?", "Notes in the trash are deleted for good after ${NotesModel.TRASH_DAYS} days.", "Move to trash") { model.moveToTrash(draft.name) }
            }
        }
    }

    private fun Div.writingPage(look: SlotLook) {
        val palette = theme.palette
        val room = look.inset.top.px
        val title = lookOf("pageTitle").onTint(tintOf())
        div {
            id("note-page"); col(); flex1(); minH(0.px); overflowYScroll(); fadeFoot(); px(20.px); pt(room); pb(maxOf(look.inset.bottom + 8f, 24f).px)
            // What the skin has over the page's foot, the insert button above all: the line being
            // written in stays above it, and the last one can scroll there.
            scrollPadding(top = room, bottom = maxOf(look.inset.bottom, 8f).px)
            // The title breaks into lines as the body does, so a long one shows from its start:
            // a one-line field kept its caret, at the end, in view and hid the start (W3). Enter
            // goes on to the text below instead of breaking the title, which is one line.
            add(dev.kpui.textArea(draft.title, { draft.editTitle(it) }) {
                id("note-title"); py(8.px); minLines(1)
                textSize(title.size.px); fontWeight(title.weight); title.font?.let { fontFamily(it) }; lineHeight(1.25f)
                bareField(palette, "Title"); textColor(title.text)
                onEnter { it.window.focusNext() }
            })
            for (block in draft.blocks) {
                if (block.item) item(block)
                else {
                    // A block that is exactly a table shows as a grid of cells, as a checklist
                    // item shows as a row; text before or after it keeps it a field.
                    val table = Markdown.tableOf(block.text)
                    val picture = NoteText.pictureOf(block.text)
                    when {
                        picture != null -> pictureBlock(block, picture)
                        table != null -> tableBlock(block, table)
                        else -> textBlock(block)
                    }
                }
            }
            // A tap below the text writes at its end.
            div { flex1(); minH(80.px) }
        }
    }

    /** How an export went, floating over the bar that comes next, which keeps clear of it. */
    private fun Div.exportedAbove() {
        val removed = draft.removed
        val exported = model.exported
        if (removed != null && !draft.reading) {
            snackbar(removed, action = "Undo", onAction = draft::undoRemoval, style = { id("undo-removal"); right(96.px); bottom(12.px) })
        } else if (model.unsaved != null) unsavedBar(model, above = 12f)
        else if (exported != null) exportBar(exported, above = 12f) else pictureBar(model, above = 12f)
    }

    /** The note as formatted Markdown; a tap on a checklist item ticks it. */
    private fun Div.readingPage(look: SlotLook) {
        val palette = theme.palette
        val title = lookOf("pageTitle").onTint(tintOf())
        val room = look.inset.top.px
        div {
            id("note-page"); col(); flex1(); minH(0.px); overflowYScroll(); px(20.px); pt((room.value + 8f).px); pb((look.inset.bottom + 48f).px); scrollPadding(top = room)
            // The page is as wide as a page reads well, also on a wide window.
            div {
                col(); wFull(); maxW(720.px); selfCenter()
                if (draft.title.isNotEmpty()) text(draft.title) { written(title, 28f / 24f); pb(12.px) }
                val blocks = Markdown.parse(draft.body())
                if (blocks.isEmpty() && draft.title.isEmpty()) {
                    text("This note is empty.") { color(palette.textMuted) }
                }
                markdown(blocks, MdLook(palette, onToggle = draft::toggleLine, onLink = model::openLink, image = model::image, toggles = toggles))
            }
        }
    }

    /** When the note was changed last; nothing for a new one. */
    private fun editedWhen(): String = model.notes.firstOrNull { it.name == draft.name }?.let { "Edited ${whenText(it.modified)}" }.orEmpty()

    private fun tintOf(): Color? = model.colorOf(draft.name).takeIf { it != NoteColor.None }?.let { tinted(theme, it) }

    private fun whenText(millis: Long): String {
        val dates = model.dates
        val day = dates.day(millis)
        return if (day == dates.day(dates.now())) dates.time(millis) else dates.shortDate(day)
    }

    private fun Div.textBlock(block: NoteBlock) {
        val field = dev.kpui.textArea(block.text, { draft.edit(block.id, it) }) {
            id("block-${block.id}"); py(6.px); minLines(1)
            textSize(lookOf("page").size.px); lineHeight(1.4f)
            bareField(theme.palette, if (draft.blocks.size == 1) "Note" else "")
            // Enter goes on with a Markdown list the line holds (FEEDBACK.md, apps 51); on any
            // other line the field breaks it plainly.
            onEnter { event ->
                val edit = NoteText.listEnter(event.text, event.selectionStart, event.selectionEnd)
                if (edit == null) event.propagate() else event.replace(edit.start, edit.end, edit.replacement)
            }
            takesPictures(block)
            onFocusChange { if (it) draft.focused = block.id }
            if (draft.focusOnShow == block.id) autoFocus()
        }
        add(field)
    }

    /** A picture pasted into the field of [block] goes into the note at the caret. */
    private fun TextInput.takesPictures(block: NoteBlock) = onPastePicture { event ->
        model.addPictures(listOf(event.picture), PicturePlace(block.id, event.text, event.selectionStart, event.selectionEnd))
    }

    /** A picture as the note shows it when read, with a button to take it out. */
    private fun Div.pictureBlock(block: NoteBlock, picture: NotePicture) = div {
        val palette = theme.palette
        id("picture-${block.id}"); relative(); py(6.px)
        markdown(
            listOf(MdBlock.Image(0, picture.alt, picture.source)),
            MdLook(palette, image = model::image),
        )
        div {
            // On a disc of the page's colour, to be seen on a picture of any.
            id("remove-${block.id}"); absolute(); top(10.px); right(4.px); size(40.px); row(); center(); cursorPointer(); roundedFull()
            bg(palette.window.withAlpha(0.8f)); keepFocus()
            label("Remove picture")
            active { bg(palette.surfacePressed) }
            onClick { draft.remove(block.id) }
            icon(NoteIcons.Close) { size(18.px); stroke(1.6f); color(palette.text) }
        }
    }

    /**
     * A table block as a grid of small fields, the header row over the rows, each cell writing
     * its cell of the Markdown back, and keys under the grid to grow and to shrink it.
     */
    private fun Div.tableBlock(block: NoteBlock, table: MdBlock.Table) = div {
        val palette = theme.palette
        id("table-${block.id}"); col(); gap(4.px); py(6.px)
        div {
            // As wide as its columns, scrolling sideways inside the page, as in the reading view.
            row(); overflowXScroll()
            div {
                col(); flexNone(); drop(12f); border(1.px, palette.border); overflowHidden()
                cellRow(block, table.header, header = true, row = 0)
                table.rows.forEachIndexed { r, cells -> cellRow(block, cells, header = false, row = r + 1) }
            }
        }
        div {
            row(); gap(2.px)
            tableKey("table-add-row-${block.id}", "Add row", "+ Row") { draft.addTableRow(block.id) }
            tableKey("table-del-row-${block.id}", "Remove row", "− Row") { draft.removeTableRow(block.id) }
            tableKey("table-add-col-${block.id}", "Add column", "+ Column") { draft.addTableColumn(block.id) }
            tableKey("table-del-col-${block.id}", "Remove column", "− Column") { draft.removeTableColumn(block.id) }
        }
    }

    /** One row of the grid: its cells as fields over the borders between the columns. */
    private fun Div.cellRow(block: NoteBlock, cells: List<String>, header: Boolean, row: Int) = div {
        val palette = theme.palette
        row()
        if (header) bg(palette.text.withAlpha(0.07f))
        if (row > 0) { borderT(1.px); borderColor(palette.border) }
        cells.forEachIndexed { c, cell ->
            div {
                w(120.px); flexNone()
                if (c > 0) { borderL(1.px); borderColor(palette.border) }
                add(dev.kpui.textArea(draft.cellText(block.id, row, c, cell), { draft.editCell(block.id, row, c, it) }) {
                    id("cell-${block.id}-$row-$c"); wFull(); px(8.px); py(7.px); minLines(1)
                    textSize(15.px); lineHeight(1.3f)
                    if (header) fontWeight(FontWeight.Medium)
                    bareField(palette, "")
                    onFocusChange { if (it) draft.focused = block.id else draft.leaveCell(block.id, row, c) }
                    // A table just inserted takes the focus in its first cell, as an item does.
                    if (header && c == 0 && draft.focusOnShow == block.id) autoFocus()
                })
            }
        }
    }

    /** A small key of the table's bar, a word on a drop of its own. */
    private fun Div.tableKey(key: String, label: String, text: String, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); h(30.px); px(8.px); row(); center(); cursorPointer(); drop(10f)
        label(label)
        active { bg(palette.surfacePressed) }
        onClick { onTap() }
        text(text) { size(12.px); color(palette.textMuted) }
    }

    private fun Div.item(block: NoteBlock) = div {
        val palette = theme.palette
        id("item-row-${block.id}"); row(); itemsStart(); gap(4.px)
        div {
            id("tick-${block.id}"); size(40.px); row(); center(); cursorPointer(); flexNone(); roundedFull()
            label(if (block.checked) "Untick" else "Tick")
            // Ticking while writing keeps the caret, and the keyboard, where they are.
            keepFocus()
            active { bg(palette.surfacePressed) }
            onClick { draft.toggle(block.id) }
            tick(block.checked, 20f)
        }
        add(dev.kpui.textArea(block.text, { draft.edit(block.id, it) }) {
            id("block-${block.id}"); flex1(); minW(0.px); py(9.px); minLines(1)
            textSize(lookOf("page").size.px)
            bareField(palette, "Item")
            // Ticked as the list shows it: muted and struck out.
            if (block.checked) { textColor(palette.textMuted); lineThrough() }
            takesPictures(block)
            onFocusChange { if (it) draft.focused = block.id }
            if (draft.focusOnShow == block.id) autoFocus()
        })
        div {
            id("remove-${block.id}"); size(40.px); row(); center(); cursorPointer(); flexNone(); roundedFull()
            label("Remove item")
            active { bg(palette.surfacePressed) }
            onClick { draft.remove(block.id) }
            icon(NoteIcons.Close) { size(18.px); stroke(1.6f); color(palette.textMuted) }
        }
    }

    private var markdownOpen by state(false)
    private var componentsOpen by state(false)

    private var fabOpen by state(false)

    /**
     * What can be inserted, behind one button (the maintainer's idea, instead of three side by side):
     * it unfolds into *Markdown* (text as Markdown writes it) and *Components* (blocks the note draws),
     * and each of the two opens its menu.
     */
    private fun Div.insertMenus() {
        val window = Kpui.currentWindow()
        popover(open = fabOpen, onClose = { fabOpen = false }, placement = Placement.AboveEnd, takesFocus = false) {
            col(); itemsEnd(); gap(10.px); pb(12.px)
            keepFocus()
            fabAction("insert-markdown", NoteIcons.Markdown, "Markdown") { markdownOpen = true }
            fabAction("insert-components", NoteIcons.Components, "Components") { componentsOpen = true }
        }
        menu(markdownOpen, onClose = { markdownOpen = false }, placement = Placement.AboveEnd) {
            section("Markdown")
            for ((label, snippet) in MarkdownSnippets) item(label) { draft.insert(snippet) }
        }
        menu(componentsOpen, onClose = { componentsOpen = false }, placement = Placement.AboveEnd) {
            section("Components")
            item("Checklist item") { draft.addItem() }
            if (model.picksPictures) item("Picture") { pickPictures(window) }.id("insert-picture")
            for ((label, snippet) in ComponentSnippets) item(label) { draft.insert(snippet) }
        }
    }

    /** Asks for pictures and puts them where the caret's text ends. */
    private fun pickPictures(window: Window?) {
        window ?: return
        // Where they go is where the focus was: the picker may take it away.
        val place = draft.endOfFocused()
        launch { model.addPictures(window.pickFiles(types = listOf("image/*"), multiple = true), place) }
    }

    /** One of the unfolded choices: its name on a pill with its icon. */
    private fun ParentElement.fabAction(key: String, path: String, label: String, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); h(44.px); px(16.px); row(); itemsCenter(); gap(8.px); cursorPointer()
        roundedFull(); bg(palette.surface); shadow(rgba(0, 0, 0, 0.2f), 8.px)
        active { bg(palette.surfacePressed) }
        onClick {
            fabOpen = false
            onTap()
        }
        icon(path) { size(20.px); stroke(1.8f); color(palette.accent) }
        text(label) { size(15.px); weight(FontWeight.Medium) }
    }

    private companion object {
        /** What the Markdown menu adds: text as Markdown writes it, with a place to write in. */
        val MarkdownSnippets = listOf(
            "Heading" to "## Heading",
            "Subheading" to "### Subheading",
            "Bulleted list" to "- ",
            "Numbered list" to "1. ",
            "Quote" to "> ",
            "Code" to "```\ncode\n```",
            "Link" to "[Text](https://)",
            "Divider" to "---",
        )

        /** What the components menu adds besides a checklist item: blocks the note draws. */
        val ComponentSnippets = listOf(
            "Table" to "| Column | Column |\n| --- | --- |\n|  |  |",
            "Toggle list" to "- Toggle\n  - Hidden until it opens",
            "Note" to "> [!NOTE] ",
            "Tip" to "> [!TIP] ",
            "Warning" to "> [!WARNING] ",
        )
    }
}

/** A text field without a frame, in the page's colours. */
private fun TextInput.bareField(palette: Palette, placeholder: String) {
    textColor(palette.text)
    placeholder(placeholder)
    placeholderColor(palette.textMuted)
    selectionColor(palette.selection)
    caretColor(palette.accent)
}

/** A check box as the list and the editor draw it: a drop-shaped square, filled when ticked. */
private fun ParentElement.tick(checked: Boolean, side: Float) = div {
    val palette = theme.palette
    size(side.px); flexNone(); row(); center(); tickCorners(side)
    if (checked) {
        bg(palette.accent)
        icon(AppIcons.Check) { size((side * 0.8f).px); stroke(2.4f); color(palette.onAccent) }
    } else {
        border(1.6.px, palette.textMuted)
    }
}

/** The components' icon button at the size of the other apps' bars: 48 pixels, a 24 pixel icon. */
private fun ParentElement.iconButton(key: String, path: String, label: String, active: Boolean = false, filled: Boolean = false, onTap: () -> Unit): Div =
    add(dev.kpui.iconButton(path, label, selected = active, filled = filled) {
        id(key); size(48.px); p(12.px); keepFocus()
        onClick { onTap() }
    })

/** That a picture is being added, or why it was not, at the bottom over the list or a note. */
private fun Div.pictureBar(model: NotesModel, above: Float = 28f) {
    val problem = model.pictureProblem
    if (problem == null && model.adding == 0) return
    snackbar(if (problem == null) "Adding the picture…" else "The picture was not added", style = { id("picture-bar"); right(96.px); bottom(above.px) }) {
        if (problem != null) text(problem) { size(12.px); color(rgb(0xBBBBBB)); maxLines(4) }
    }
}

/** That changes are not on the disk, and why, at the bottom over the list or a note until they are. */
private fun Div.unsavedBar(model: NotesModel, above: Float = 28f) {
    val unsaved = model.unsaved ?: return
    val name = unsaved.names.singleOrNull()
    val title = (model.notes + model.trash).firstOrNull { it.name == name }?.title.orEmpty()
    val message = when {
        model.savingAgain -> "Saving…"
        name == null -> "${unsaved.names.size} notes are not saved"
        title.isEmpty() -> "A note is not saved"
        else -> "$title is not saved"
    }
    snackbar(message, action = "Try again", onAction = model::saveAgain, style = { id("unsaved-bar"); right(96.px); bottom(above.px) }) {
        text("The changes are kept only while the app is open. ${unsaved.reason}") { size(12.px); color(rgb(0xBBBBBB)); maxLines(8) }
    }
}

/** That notes could not be read, and why, at the bottom over the list until they are. */
private fun Div.unreadBar(model: NotesModel) {
    val unread = model.unread ?: return
    val one = unread.names.size == 1
    val message = when {
        model.readingAgain -> "Reading…"
        unread.names.isEmpty() -> "Not all notes could be read"
        one -> "A note could not be read"
        else -> "${unread.names.size} notes could not be read"
    }
    snackbar(message, action = "Try again", onAction = model::readAgain, style = { id("unread-bar"); right(96.px); bottom(28.px) }) {
        text((if (one) "It is not deleted. " else "They are not deleted. ") + unread.reason) { size(12.px); color(rgb(0xBBBBBB)); maxLines(8) }
    }
}

/** How an export went, at the bottom for a few seconds after it, over the list or a note. */
private fun Div.exportBar(result: ExportResult, above: Float = 28f) {
    val notes = if (result.total == 1) "note" else "notes"
    val failed = result.failed
    val message = when {
        result.total == 0 -> "No notes to export"
        failed != null -> "Export failed after ${result.written} of ${result.total}"
        else -> "${result.written} $notes exported"
    }
    snackbar(message, style = { id("export-bar"); right(96.px); bottom(above.px) }) {
        // Why, and what to do about it: a full disk, a folder that is gone.
        if (failed != null) text(failed) { size(12.px); color(rgb(0xBBBBBB)); maxLines(4) }
    }
}

/** The look of what is drawn inside of a slot, in the skin that is worn here. */
private fun lookOf(role: String): SlotLook = (CurrentSkin.current ?: NotesContract.defaultSkin.wear(theme)).look(role)

/** This look with the colour that the user gave the note behind it; the app's own words are made for all of them. */
private fun SlotLook.onTint(tint: Color?): SlotLook =
    if (tint == null) this else if (CurrentSkin.current?.skin?.isDefault != false) copy(fill = tint) else filled(tint)

/** A text as [look] has it, [scale] times as large. */
private fun Text.written(look: SlotLook, scale: Float = 1f) {
    size((look.size * scale).px); weight(look.weight); look.font?.let { fontFamily(it) }; color(look.text)
}

/** These colours with the words in the ink of [look] on [ground]: fields, ticks and tables go by the palette. */
private fun Palette.inkOf(look: SlotLook, ground: Color): Palette =
    if (look.text == text) this else copy(text = look.text, textMuted = look.text.mix(ground, 0.25f))

/** What a part draws, with the words in the skin's ink; [draw] gets the box to draw in. */
private fun Div.inInk(look: SlotLook, draw: (Div) -> Unit) {
    col()
    val palette = theme.palette.inkOf(look, look.fill ?: theme.palette.window)
    if (palette == theme.palette) draw(this) else themed(theme.copy(palette = palette)) { col(); flex1(); minH(0.px); draw(this) }
}
