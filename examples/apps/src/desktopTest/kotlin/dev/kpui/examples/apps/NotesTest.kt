package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.notes.DocumentTree
import dev.kpui.examples.apps.notes.DocumentTreeFolder
import dev.kpui.examples.apps.notes.ExportFolderMemory
import dev.kpui.examples.apps.notes.ExportNames
import dev.kpui.examples.apps.notes.ExportResult
import dev.kpui.examples.apps.notes.FolderGrants
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.markdown.*
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.Note
import dev.kpui.examples.apps.notes.NoteColor
import dev.kpui.examples.apps.notes.NotesFolder
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesPlatform
import dev.kpui.examples.apps.notes.NotesScreen
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.SampleNotes
import dev.kpui.examples.apps.notes.notesThemes
import dev.kpui.examples.apps.notes.Shelf
import dev.kpui.examples.platform.JavaFolder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W3 of APPS-ROADMAP.md: the notes. */
class NotesTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private val now = SampleDates.DEC_6_2026_NOON

    private fun open(
        store: MemoryNoteStore = MemoryNoteStore(SampleNotes.notes, SampleNotes.trash),
        settings: SettingsStore = SettingsStore.inMemory(mapOf("pinned" to SampleNotes.pinned)),
        platform: NotesPlatform = object : NotesPlatform {},
        width: Int = 390,
        height: Int = 800,
        io: CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
    ): Pair<HeadlessWindow, NotesModel> {
        val model = NotesModel(store, settings, SampleDates(), platform, io)
        val window = HeadlessWindow(width, height, clock = VirtualClock()) { NotesView(model, notesThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.advance(0)
        return window to model
    }

    @Test
    fun aNoteIsReadAndWrittenBackUnchanged() {
        for (note in SampleNotes.notes + SampleNotes.trash) {
            val (title, body) = NoteText.split(note.text)
            var id = 0
            val blocks = NoteText.blocks(body) { id++ }
            assertEquals(note.text, NoteText.join(title, NoteText.write(blocks)), note.name)
        }
        assertEquals("Shopping" to "- [ ] Milk", NoteText.split("# Shopping\n\n- [ ] Milk"))
        assertEquals("" to "No heading\nhere", NoteText.split("No heading\nhere"))
        var id = 0
        val blocks = NoteText.blocks("Before\n- [x] Done\n* [ ] Open\nAfter") { id++ }
        assertEquals(listOf("Before", "Done", "Open", "After"), blocks.map { it.text })
        assertEquals(listOf(false, true, true, false), blocks.map { it.item })
        assertEquals(listOf(false, true, false, false), blocks.map { it.checked })
        assertEquals(2 to 5, NoteText.progress(NoteText.split(SampleNotes.notes[0].text).second))
    }

    @Test
    fun theListStaysAtItsTopWhenThePhoneIsTurned() {
        val (window, _) = open(MemoryNoteStore(SampleNotes.notes.take(5)))
        assertTrue(window.shows("Pinned"))
        window.resize(800, 390)
        window.advance(100)
        assertTrue(window.shows("Pinned"))
    }

    @Test
    fun aCardSaysHowManyItemsItLeavesOut() {
        val (window, _) = open()
        // Five things to buy, two ticked; the card shows the first four, one of them ticked.
        assertTrue(window.shows("2/5"))
        assertTrue(window.shows("+1 more, done"), "the fifth, which is ticked")
        // A list that is shown whole says nothing more: the weekend's three items.
        assertTrue(window.shows("1/3"))
        val trip = window.boundsOf("note-trip.md")
        assertTrue(window.find { it.text?.startsWith("+") == true }.none { it.bounds.y in trip.y..trip.bottom })
    }

    @Test
    fun theLastNoteScrollsClearOfTheButton() {
        val (window, model) = open()
        window.renderFrame()
        assertTrue(window.window.scroll(195f, 400f, 0f, 5000f), "the list scrolls")
        window.renderFrame()
        val last = window.boundsOf("note-${model.otherNotes.last().name}")
        val button = window.boundsOf("list.new")
        assertTrue(last.bottom <= button.y, "the last card ($last) ends above the button ($button)")
        java.io.File("build/notes").mkdirs()
        window.screenshot(java.io.File("build/notes/list-end.png"))
    }

    @Test
    fun theListShowsPinnedNotesFirstAndTheSearchNarrowsIt() {
        val (window, model) = open()
        assertTrue(window.shows("Pinned"))
        assertTrue(window.shows("Others"))
        assertEquals(listOf("shopping.md", "door-code.md"), model.pinnedNotes.map { it.name })
        // The others, the last changed first.
        assertEquals("trip.md", model.otherNotes.first().name)
        assertTrue(window.shows("2/5"))
        window.click("note-search")
        window.window.textInput("salzburg")
        window.renderFrame()
        assertTrue(window.shows("Weekend in Salzburg"))
        assertFalse(window.shows("Shopping"))
        assertFalse(window.shows("Pinned"))
        window.window.textInput("x")
        window.renderFrame()
        assertTrue(window.shows("No note matches."))
    }

    @Test
    fun aNewNoteIsSavedAMomentAfterTyping() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        assertTrue(window.shows("No notes yet."))
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        // The body has the focus at once: typing writes the note.
        window.window.textInput("Call the plumber")
        window.advance(100)
        assertTrue(store.on(Shelf.Notes).isEmpty())
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        val saved = store.on(Shelf.Notes).values.single()
        assertEquals("Call the plumber", saved.text)
        assertEquals("$now.md", saved.name)
        window.click("note-title")
        window.window.textInput("Flat")
        // Back saves at once, without waiting.
        window.click("note.back")
        assertEquals("# Flat\n\nCall the plumber", store.on(Shelf.Notes).values.single().text)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Flat"))
        assertTrue(window.shows("Call the plumber"))
        assertEquals(NotesScreen.List, model.nav.top)
    }

    @Test
    fun theLineBeingWrittenStaysAboveTheInsertButton() {
        val (window, _) = open(MemoryNoteStore(), SettingsStore.inMemory())
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        // Enough lines that the page scrolls with the caret.
        window.window.textInput((1..40).joinToString("\n") { "Line $it with words up to the right edge" })
        window.advance(100)
        window.renderPng()
        val caret = window.window.imeCursorRect!!
        val fab = window.boundsOf("note.insert")
        assertTrue(caret.y + caret.height <= fab.y, "the caret ($caret) is above the button ($fab)")
    }

    @Test
    fun onItsSideWithTheKeyboardOpenTheButtonsLeaveTheFieldsFree() {
        try {
            SystemAppearance.safeArea = Edges(24f, 48f, 0f, 0f)
            val (window, _) = open(width = 868, height = 411)
            window.renderPng()
            assertTrue(window.find { it.key == "list.new" && it.bounds.height > 0f }.isNotEmpty())
            window.click("note-search")
            SystemAppearance.safeArea = Edges(24f, 48f, 240f, 0f)
            SystemAppearance.keyboardHeight = 240f
            window.renderPng()
            assertFalse(window.find { it.key == "list.new" && it.bounds.height > 0f }.isNotEmpty(), "nothing lies on the search field")
            SystemAppearance.safeArea = Edges(24f, 48f, 0f, 0f)
            SystemAppearance.keyboardHeight = 0f
            window.renderPng()
            window.click("list.new")
            window.advance(Nav.SLIDE_MILLIS.toLong())
            window.window.textInput("Line one\nLine two\nLine three")
            SystemAppearance.safeArea = Edges(24f, 48f, 240f, 0f)
            SystemAppearance.keyboardHeight = 240f
            window.renderPng()
            val insert = window.boundsOf("note.insert")
            assertTrue(window.find { it.key == "note.menu" && it.isVisible }.isEmpty(), "the header makes room for the lines")
            assertTrue(insert.y >= window.boundsOf("note-page").bottom, "the button ($insert) is in the bar")
            window.click("note.insert")
            window.renderPng()
            assertTrue(window.shows("Components"))
        } finally {
            SystemAppearance.safeArea = Edges.Zero
            SystemAppearance.keyboardHeight = 0f
        }
    }

    @Test
    fun aNewNoteLeftEmptyIsNotKept() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.window.textInput("x")
        window.window.keyDown(Keys.Backspace)
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        model.back()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(store.on(Shelf.Notes).isEmpty())
        assertTrue(model.notes.isEmpty())
        assertTrue(window.shows("No notes yet."))
    }

    @Test
    fun enterInAChecklistItemStartsTheNextAndTicksAreSaved() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("note.checklist")
        window.renderFrame()
        // The empty line of the new note became the item, and it has the focus.
        window.window.textInput("Milk")
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        window.window.textInput("Eggs")
        window.renderFrame()
        val draft = model.draft!!
        assertEquals(listOf("Milk", "Eggs"), draft.blocks.map { it.text })
        window.click("tick-${draft.blocks[0].id}")
        // Enter in an empty item ends the list with a line of text.
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        window.window.textInput("Ask Ben")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals("- [x] Milk\n- [ ] Eggs\nAsk Ben", store.on(Shelf.Notes).values.single().text)
        window.click("remove-${model.draft!!.blocks[1].id}")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals("- [x] Milk\nAsk Ben", store.on(Shelf.Notes).values.single().text)
    }

    @Test
    fun whatIsRemovedFromANoteCanBeTakenBack() {
        val store = MemoryNoteStore(listOf(Note("trip.md", "- [x] Tent\n- [x] Map\n- [ ] Rope\n\n| Day | Where |\n| --- | --- |\n| Monday | Lake |", now)))
        val (window, model) = open(store)
        window.click("note-trip.md")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val draft = model.draft!!
        val written = draft.body()
        // A stray tap on the cross of an item.
        window.click("remove-${draft.blocks[2].id}")
        window.renderFrame()
        assertFalse("Rope" in draft.body())
        assertTrue(window.shows("Item removed"))
        window.clickText("Undo")
        window.renderFrame()
        assertEquals(written, draft.body())
        assertFalse(window.shows("Item removed"))
        // Every ticked item at once, and the note is saved as it is again.
        window.click("note.menu")
        window.renderFrame()
        window.clickText("Remove ticked items")
        window.renderFrame()
        assertTrue(window.shows("2 items removed"))
        window.clickText("Undo")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals(written, draft.body())
        assertTrue("- [x] Tent" in store.on(Shelf.Notes).values.single().text)
        // What was written in a table's last row or column.
        val table = draft.blocks.last { Markdown.tableOf(it.text) != null }
        draft.removeTableRow(table.id)
        assertEquals("Row removed", draft.removed)
        draft.undoRemoval()
        draft.removeTableColumn(table.id)
        assertEquals("Column removed", draft.removed)
        draft.undoRemoval()
        assertEquals(written, draft.body())
        // An empty row is nothing to bring back.
        draft.addTableRow(table.id)
        draft.removeTableRow(table.id)
        assertNull(draft.removed)
    }

    @Test
    fun theUndoOfARemovedItemGoesWithTimeAndWithWriting() {
        val (window, model) = open(MemoryNoteStore(listOf(Note("list.md", "- [ ] One\n- [ ] Two\n- [ ] Three", now))))
        window.click("note-list.md")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val draft = model.draft!!
        draft.remove(draft.blocks[0].id)
        assertEquals("Item removed", draft.removed)
        window.advance(NotesModel.UNDO_MILLIS)
        assertNull(draft.removed)
        // An undo after more was written would take that away.
        draft.remove(draft.blocks[0].id)
        draft.edit(draft.blocks[0].id, "Three and a half")
        assertNull(draft.removed)
        draft.undoRemoval()
        assertEquals("- [ ] Three and a half", draft.body())
    }

    @Test
    fun aNoteMovedToTheTrashCanBeTakenBack() {
        val store = MemoryNoteStore(SampleNotes.notes, SampleNotes.trash)
        val settings = SettingsStore.inMemory(mapOf("pinned" to SampleNotes.pinned))
        val (window, model) = open(store, settings)
        window.click("note-door-code.md")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("note.menu")
        window.renderFrame()
        // At once: the trash keeps it, and the line at the foot puts it back.
        window.clickText("Move to trash")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(NotesScreen.List, model.nav.top)
        assertTrue(window.shows("Door code moved to trash"))
        assertFalse("door-code.md" in store.on(Shelf.Notes))
        assertTrue("door-code.md" in store.on(Shelf.Trash))
        assertEquals("shopping.md", settings["pinned"])
        window.clickText("Undo")
        window.renderFrame()
        assertTrue("door-code.md" in store.on(Shelf.Notes))
        assertTrue(model.isPinned("door-code.md"))
        assertEquals(now - 9 * SampleDates.DAY, store.on(Shelf.Notes).getValue("door-code.md").modified)
        // Without the undo, the bar goes after a few seconds.
        model.moveToTrash("ideas.md")
        window.renderFrame()
        assertTrue(window.shows("Note moved to trash"))
        window.advance(NotesModel.UNDO_MILLIS)
        assertNull(model.trashed)
        assertFalse(window.shows("Note moved to trash"))
    }

    @Test
    fun theTrashRestoresDeletesAndEmpties() {
        val store = MemoryNoteStore(SampleNotes.notes, SampleNotes.trash + Note("ancient.md", "# Ancient", now - 31 * SampleDates.DAY))
        val (window, model) = open(store)
        // A note longer than thirty days in the trash is gone when the app starts.
        assertFalse("ancient.md" in store.on(Shelf.Trash))
        window.click("list.trash")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Old list"))
        assertTrue(window.shows("25 days left"))
        window.click("restore-old-list.md")
        window.renderFrame()
        assertTrue("old-list.md" in store.on(Shelf.Notes))
        assertTrue(window.shows("The trash is empty."))
        model.moveToTrash("books.md")
        model.moveToTrash("soup.md")
        window.renderFrame()
        window.click("delete-books.md")
        window.renderFrame()
        window.click("confirm-action")
        window.renderFrame()
        assertFalse("books.md" in store.on(Shelf.Trash))
        window.click("empty-trash")
        window.renderFrame()
        assertTrue(window.shows("Empty the trash?"))
        window.click("confirm-action")
        window.renderFrame()
        assertTrue(store.on(Shelf.Trash).isEmpty())
        assertTrue(window.shows("The trash is empty."))
    }

    @Test
    fun pinsAreKeptInTheSettings() {
        val settings = SettingsStore.inMemory()
        val (window, model) = open(MemoryNoteStore(SampleNotes.notes), settings)
        assertFalse(window.shows("Pinned"))
        window.click("note-soup.md")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("note.pin")
        window.click("note.back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals("soup.md", settings["pinned"])
        assertEquals(listOf("soup.md"), model.pinnedNotes.map { it.name })
        // Another start reads them.
        val again = NotesModel(MemoryNoteStore(SampleNotes.notes), settings, SampleDates())
        assertTrue(again.isPinned("soup.md"))
        again.release()
    }

    @Test
    fun theOpenNoteComesBackAfterAndroidDroppedTheApp() {
        // Issue #28: the screens come back before the notes are read; the note opens once they are.
        // No pins, so that the soup is high enough in the list to be tapped.
        val (window, model) = open(settings = SettingsStore.inMemory())
        window.click("note-soup.md")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        model.present()
        assertTrue(model.nav.top is NotesScreen.Present)
        val saver = model.stateSaver()
        window.dispose()

        val again = NotesModel(MemoryNoteStore(SampleNotes.notes, SampleNotes.trash), SettingsStore.inMemory(), SampleDates(), io = kotlinx.coroutines.Dispatchers.Unconfined)
        val shown = HeadlessWindow(390, 800, clock = VirtualClock()) { NotesView(again, notesThemes(ThemeMode.Light)) }
        host = shown
        saver.saveInto(again.stateSaver())
        assertEquals(listOf<NotesScreen>(NotesScreen.List), again.nav.stack, "not before the notes are read")
        again.start()
        shown.advance(0)
        assertEquals(listOf(NotesScreen.List, NotesScreen.Open("soup.md")), again.nav.stack, "the presentation is left out")
        assertEquals("soup.md", again.draft?.name)

        // Read already: at once.
        val third = NotesModel(MemoryNoteStore(SampleNotes.notes, SampleNotes.trash), SettingsStore.inMemory(), SampleDates(), io = kotlinx.coroutines.Dispatchers.Unconfined)
        third.start()
        shown.advance(0)
        saver.saveInto(third.stateSaver())
        assertEquals(NotesScreen.Open("soup.md"), third.nav.top)
        // A note deleted meanwhile does not come back.
        val fourth = NotesModel(MemoryNoteStore(SampleNotes.notes.filter { it.name != "soup.md" }), SettingsStore.inMemory(), SampleDates(), io = kotlinx.coroutines.Dispatchers.Unconfined)
        fourth.start()
        shown.advance(0)
        saver.saveInto(fourth.stateSaver())
        assertEquals(listOf<NotesScreen>(NotesScreen.List), fourth.nav.stack)
        third.release()
        fourth.release()
    }

    @Test
    fun sharedTextBecomesANoteAndANoteIsSharedAsText() {
        val shared = ArrayList<Pair<String, String>>()
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory(), object : NotesPlatform {
            override val canShare get() = true
            override fun share(subject: String, text: String) { shared += subject to text }
        })
        model.receive("Recipe from Clara", "Lentils, cumin, lemon.")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        // Kept at once, before anything is typed.
        assertEquals("# Recipe from Clara\n\nLentils, cumin, lemon.", store.on(Shelf.Notes).values.single().text)
        assertEquals(listOf<NotesScreen>(NotesScreen.List, NotesScreen.Open("$now.md")), model.nav.stack)
        window.click("note.share")
        assertEquals(listOf("Recipe from Clara" to "Recipe from Clara\n\nLentils, cumin, lemon."), shared)
    }

    @Test
    fun whereNothingTakesANoteNothingOffersToShareIt() {
        val (window, _) = open()
        window.click("note-door-code.md")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.window.find { it.key == "note.pin" }.isNotEmpty())
        assertTrue(window.window.find { it.key == "note.share" }.isEmpty())
    }

    @Test
    fun aWideWindowShowsTwoColumns() {
        // Wider still, the open note is beside the list (SideBySideTest).
        val (window, _) = open(width = 680)
        val a = window.boundsOf("note-trip.md")
        val b = window.boundsOf("note-ideas.md")
        assertEquals(a.y, b.y)
        assertTrue(b.x > a.right)
    }

    // -----------------------------------------------------------------------------------------
    // Markdown, the reading view and the presentation (the ideas of 2026-12-15)
    // -----------------------------------------------------------------------------------------

    @Test
    fun markdownIsReadIntoBlocks() {
        val blocks = Markdown.parse(SampleNotes.TALK.substringAfter("\n\n"))
        val kinds = blocks.map { it::class.simpleName }
        assertEquals(
            listOf("Paragraph", "Heading", "Item", "Item", "Item", "Item", "Quote", "Callout", "Heading", "Table", "Heading", "Item", "Item", "Item",
                "Rule", "Item", "Item", "Item", "Code", "Paragraph"),
            kinds,
        )
        val nested = blocks.filterIsInstance<MdBlock.Item>().first { it.text == "holds water longer" }
        assertEquals(1, nested.depth)
        val callout = blocks.filterIsInstance<MdBlock.Callout>().single()
        assertEquals(MdCallout.Tip, callout.kind)
        assertEquals("", callout.title)
        assertEquals(
            listOf("Start with leaves: they heat the heap up."),
            (callout.blocks.single() as MdBlock.Paragraph).lines,
        )
        val table = blocks.filterIsInstance<MdBlock.Table>().single()
        assertEquals(listOf("Green", "Brown", "Ratio"), table.header)
        assertEquals(listOf(MdAlign.Start, MdAlign.Start, MdAlign.Center), table.align)
        assertEquals(3, table.rows.size)
        val tasks = blocks.filterIsInstance<MdBlock.Item>().filter { it.checked != null }
        assertEquals(listOf(true, false, false), tasks.map { it.checked })
        assertEquals(listOf("1", "2", "3"), blocks.filterIsInstance<MdBlock.Item>().mapNotNull { it.number })
        assertEquals("temperature: 55 °C after a week", blocks.filterIsInstance<MdBlock.Code>().single().text)
        // Lines of a paragraph keep their breaks, as they were typed on the phone.
        assertEquals(listOf("Notes:", ".md reader"), (Markdown.parse("Notes:\n.md reader").single() as MdBlock.Paragraph).lines)
    }

    @Test
    fun inlineMarkdownBecomesSpans() {
        assertEquals(
            listOf(MdSpan("A "), MdSpan("bold", bold = true), MdSpan(" and "), MdSpan("slanted", italic = true), MdSpan(" "), MdSpan("code", code = true)),
            Markdown.inline("A **bold** and *slanted* `code`"),
        )
        assertEquals(listOf(MdSpan("Read "), MdSpan("this", link = "https://a.b"), MdSpan(".")), Markdown.inline("Read [this](https://a.b)."))
        assertEquals(listOf(MdSpan("See "), MdSpan("https://x.org/a", link = "https://x.org/a"), MdSpan(".")), Markdown.inline("See https://x.org/a."))
        assertEquals(listOf(MdSpan("gone", strike = true)), Markdown.inline("~~gone~~"))
        // A highlight: `==` around words, and `a == b` with spaces around it stays text.
        assertEquals(listOf(MdSpan("Key: "), MdSpan("point", highlight = true), MdSpan(".")), Markdown.inline("Key: ==point==."))
        assertEquals(listOf(MdSpan("two "), MdSpan("words", highlight = true), MdSpan(" more")), Markdown.inline("two ==words== more"))
        assertEquals(listOf(MdSpan("2 == 3, a==b")), Markdown.inline("2 == 3, a==b"))
        // What is no mark stays text: snake_case, a lone star, an escaped one. An escaped equals
        // cannot open a highlight: `\==kept\==` reads as `==kept==`, `\=kept\=` as `=kept=`.
        assertEquals("snake_case_name 2 * 3 *not*", Markdown.plain("snake_case_name 2 * 3 \\*not\\*"))
        assertEquals("==kept==", Markdown.plain("\\==kept\\=="))
        assertEquals("=kept=", Markdown.plain("\\=kept\\="))
        assertEquals("Garden plan", Markdown.plain("**Garden** _plan_"))
        // A card shows the highlighted words without their marks.
        assertEquals("Its point: waste", Markdown.plain("Its point: ==waste=="))
    }

    @Test
    fun aCalloutIsAQuoteWithAKnownMarker() {
        val blocks = Markdown.parse("> [!NOTE]\n> Check the gate\n\n> [!warning] Heat\n> at 60 degrees\n\n> [!FOO]\n> stays a quote")
        assertEquals(listOf("Callout", "Callout", "Quote"), blocks.map { it::class.simpleName })
        val note = blocks[0] as MdBlock.Callout
        assertEquals(MdCallout.Note, note.kind)
        assertEquals("", note.title, "the kind's name stands in when the marker's line has no title")
        assertEquals(listOf("Check the gate"), (note.blocks.single() as MdBlock.Paragraph).lines)
        val heat = blocks[1] as MdBlock.Callout
        assertEquals(MdCallout.Warning, heat.kind)
        assertEquals("Heat", heat.title)
        assertEquals(listOf("at 60 degrees"), (heat.blocks.single() as MdBlock.Paragraph).lines)
        // A card in the list shows the callout's text, not its marker.
        assertEquals(listOf("Check the gate"), NoteText.preview("> [!NOTE]\n> Check the gate", 3).map { it.text })
    }

    @Test
    fun checklistItemsKeepTheirBulletWhenTheNoteIsWrittenBack() {
        // Written back, every item became "- [ ]": a tick in the reading view, or an edit
        // anywhere in the note, changed the bullets of all its `*` and `+` items.
        val body = "* [ ] eggs\n+ [x] milk\n- [ ] bread"
        var id = 0
        val blocks = NoteText.blocks(body) { id++ }
        assertEquals(body, NoteText.write(blocks))
        assertEquals("* [x] eggs\n+ [x] milk\n- [ ] bread", NoteText.write(listOf(blocks[0].copy(checked = true)) + blocks.drop(1)))
    }

    @Test
    fun aChecklistItemInAQuoteOrACalloutTicksItsOwnLine() {
        // Shown with a tick that could be tapped, but the tap changed nothing: the quote's mark
        // kept the line from being read as an item, and a callout counted its lines from its
        // marker's line, so the item's line was the one above it.
        val text = "> - [ ] in a quote\n\n> [!TIP]\n> - [ ] first\n> - [x] second"
        val blocks = Markdown.parse(text)
        val quoted = (blocks[0] as MdBlock.Quote).blocks.single() as MdBlock.Item
        assertEquals(0, quoted.line)
        val items = (blocks[1] as MdBlock.Callout).blocks.map { it as MdBlock.Item }
        assertEquals(listOf(3, 4), items.map { it.line })
        assertEquals("> - [x] in a quote", Markdown.toggleItem(text, quoted.line).lines()[0])
        val ticked = Markdown.toggleItem(text, items[0].line).lines()
        assertEquals(listOf("> [!TIP]", "> - [x] first", "> - [x] second"), ticked.subList(2, 5))
        assertEquals("> - [ ] second", Markdown.toggleItem(text, items[1].line).lines()[4])
        // A line that only looks like one in a quote stays as it is.
        assertEquals("> [!TIP]", Markdown.toggleItem(text, 2).lines()[2])
    }

    @Test
    fun aNoteIsCutIntoSlidesAtItsHeadings() {
        val slides = Slides.of("Composting at home", NoteText.split(SampleNotes.TALK).second)
        // The title with its text; then each section; the rule starts the last.
        assertEquals(5, slides.size)
        assertEquals("Composting at home", (slides[0][0] as MdBlock.Heading).text)
        assertTrue(slides[0][1] is MdBlock.Paragraph)
        assertEquals(listOf("Why compost", "Green and brown", "Checklist for the heap"), slides.subList(1, 4).map { (it[0] as MdBlock.Heading).text })
        assertTrue(slides[4].none { it is MdBlock.Rule })
        // A chapter's heading stays with its first section.
        val chapters = Slides.of("", "# Part one\n## First\ntext\n## Second\nmore")
        assertEquals(2, chapters.size)
        assertEquals(listOf("Part one", "First"), chapters[0].filterIsInstance<MdBlock.Heading>().map { it.text })
    }

    @Test
    fun theReadingViewShowsMarkdownAndTicksItems() {
        val store = MemoryNoteStore(SampleNotes.notes)
        val settings = SettingsStore.inMemory()
        val (window, model) = open(store, settings)
        model.open(model.notes.first { it.name == "talk.md" })
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("note.mode")
        window.renderFrame()
        // Formatted: no marks, the table's cells, the link's text, the callout as a card.
        assertTrue(window.shows("Why compost"))
        assertFalse(window.shows("## Why compost"))
        assertFalse(window.shows("[!TIP]"))
        assertTrue(window.shows("Tip"))
        assertTrue(window.shows("Start with leaves"))
        assertTrue(window.shows("Cardboard"))
        assertTrue(window.shows("the "))
        // The highlight is a wash behind its words, and its `==` is gone.
        assertTrue(window.shows("waste"))
        assertFalse(window.shows("==waste=="))
        // The toggle list shows a chevron on the item with children under it.
        val nested = NoteText.split(SampleNotes.TALK).second.split('\n').indexOf("- Better soil for the beds")
        assertTrue(window.find { it.key == "md-tg-$nested" }.isNotEmpty())
        // The choice is remembered for the next note opened.
        assertEquals("true", settings["reading"])
        val line = NoteText.split(SampleNotes.TALK).second.split('\n').indexOf("- [ ] Mix in the `brown` layer each week")
        // The checklist is below the first window of the page.
        window.window.scroll(195f, 400f, 0f, 2000f)
        window.click("md-tick-$line")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertTrue("- [x] Mix in the `brown` layer each week" in store.on(Shelf.Notes).getValue("talk.md").text)
        window.click("note.mode")
        window.renderFrame()
        assertEquals("false", settings["reading"])
        assertTrue(window.find { it.key == "note-title" }.isNotEmpty())
    }

    @Test
    fun theInsertButtonUnfoldsIntoMarkdownAndComponents() {
        val (window, model) = open(MemoryNoteStore(), SettingsStore.inMemory())
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.window.textInput("Menus")
        window.renderFrame()
        window.click("note.insert")
        window.renderFrame()
        window.click("insert-markdown")
        window.renderFrame()
        // Markdown's text, and none of the components.
        assertTrue(window.shows("Heading"))
        assertTrue(window.shows("Numbered list"))
        assertFalse(window.shows("Toggle list"))
        window.clickText("Subheading")
        window.renderFrame()
        assertTrue(model.draft!!.body().contains("### Subheading"))

        window.click("note.insert")
        window.renderFrame()
        window.click("insert-components")
        window.renderFrame()
        assertTrue(window.shows("Toggle list"))
        assertFalse(window.shows("Numbered list"))
        window.clickText("Tip")
        window.renderFrame()
        assertTrue(model.draft!!.body().contains("> [!TIP]"))

        window.click("note.insert")
        window.renderFrame()
        window.click("insert-components")
        window.renderFrame()
        window.clickText("Checklist item")
        window.renderFrame()
        assertTrue(model.draft!!.hasItems)
    }

    @Test
    fun insertAddsMarkdownAfterTheText() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.window.textInput("Prices")
        window.renderFrame()
        window.click("note.insert")
        window.renderFrame()
        window.click("insert-components")
        window.renderFrame()
        window.clickText("Table")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals("Prices\n\n| Column | Column |\n| --- | --- |\n|  |  |", store.on(Shelf.Notes).values.single().text)
        assertTrue(Markdown.parse(model.draft!!.body()).last() is MdBlock.Table)
    }

    @Test
    fun aToggleListFoldsItsChildrenAway() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        // "Components" adds the pattern: an item with a deeper one under it.
        window.click("note.insert")
        window.renderFrame()
        window.click("insert-components")
        window.renderFrame()
        window.clickText("Toggle list")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals("- Toggle\n  - Hidden until it opens", store.on(Shelf.Notes).values.single().text)
        // The reading view folds the deeper item away, and shows it again.
        window.click("note.mode")
        window.renderFrame()
        assertTrue(window.shows("Hidden until it opens"))
        window.click("md-tg-0")
        window.renderFrame()
        assertFalse(window.shows("Hidden until it opens"))
        assertTrue(window.shows("Toggle"))
        window.click("md-tg-0")
        window.renderFrame()
        assertTrue(window.shows("Hidden until it opens"))
    }

    @Test
    fun aCellKeepsWhatIsTypedKeyByKey() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.window.textInput("Prices")
        window.renderFrame()
        window.click("note.insert")
        window.renderFrame()
        window.click("insert-components")
        window.renderFrame()
        window.clickText("Table")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        val table = model.draft!!.blocks.last()
        // A key at a time, with a frame between: the space after "Rye" is not trimmed away
        // while the table is written back and read again under the caret.
        window.click("cell-${table.id}-1-0")
        for (key in "Rye 1.90") {
            window.window.textInput(key.toString())
            window.renderFrame()
        }
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals("Prices\n\n| Column | Column |\n| --- | --- |\n| Rye 1.90 |  |", store.on(Shelf.Notes).values.single().text)
    }

    @Test
    fun aTableInsertedAfterATableStaysATableOfItsOwn() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.window.textInput("Prices")
        window.renderFrame()
        window.click("note.insert")
        window.renderFrame()
        window.click("insert-components")
        window.renderFrame()
        window.clickText("Table")
        window.renderFrame()
        // The first table has the focus: a second one goes after it.
        window.click("note.insert")
        window.renderFrame()
        window.click("insert-components")
        window.renderFrame()
        window.clickText("Table")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        val saved = store.on(Shelf.Notes).values.single().text
        val tables = dev.kpui.examples.apps.notes.markdown.Markdown.parse(saved)
            .count { it is dev.kpui.examples.apps.notes.markdown.MdBlock.Table }
        assertEquals(2, tables, "two tables, read back from: $saved")
    }

    @Test
    fun aTableIsEditedAsAGridOfCells() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.window.textInput("Prices")
        window.renderFrame()
        window.click("note.insert")
        window.renderFrame()
        window.click("insert-components")
        window.renderFrame()
        window.clickText("Table")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        val table = model.draft!!.blocks.last()
        // The snippet shows as cells now, not as the one field of text it was.
        assertTrue(window.find { it.key == "cell-${table.id}-0-0" }.isNotEmpty(), "the header's first cell")
        assertTrue(window.find { it.key == "cell-${table.id}-1-1" }.isNotEmpty(), "the row's last cell")
        assertTrue(window.find { it.key == "block-${table.id}" }.isEmpty())
        // What is typed into a cell is written back as the table's Markdown, and saved.
        window.click("cell-${table.id}-1-0")
        window.window.textInput("Rye 1.90")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals("Prices\n\n| Column | Column |\n| --- | --- |\n| Rye 1.90 |  |", store.on(Shelf.Notes).values.single().text)
        // The keys under the grid grow and shrink it; at least one column stays.
        window.click("table-add-row-${table.id}")
        window.click("table-add-col-${table.id}")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals(
            "Prices\n\n| Column | Column |  |\n| --- | --- | --- |\n| Rye 1.90 |  |  |\n|  |  |  |",
            store.on(Shelf.Notes).values.single().text,
        )
        window.click("table-del-col-${table.id}")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals(
            "Prices\n\n| Column | Column |\n| --- | --- |\n| Rye 1.90 |  |\n|  |  |",
            store.on(Shelf.Notes).values.single().text,
        )
        window.click("table-del-row-${table.id}")
        window.click("table-del-row-${table.id}")
        window.click("table-del-row-${table.id}")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals("Prices\n\n| Column | Column |\n| --- | --- |", store.on(Shelf.Notes).values.single().text)
        // A block that is no longer a table goes back to a field of text, as it was written.
        model.draft!!.edit(table.id, "| a |\nno divider here")
        window.renderFrame()
        assertTrue(window.find { it.key == "block-${table.id}" }.isNotEmpty())
        assertTrue(window.find { it.key.toString().startsWith("cell-") }.isEmpty())
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals("Prices\n\n| a |\nno divider here", store.on(Shelf.Notes).values.single().text)
    }

    @Test
    fun aTableInAStoredNoteOpensAsAGrid() {
        val store = MemoryNoteStore(SampleNotes.notes)
        val (window, model) = open(store)
        model.open(model.notes.first { it.name == "talk.md" })
        window.advance(Nav.SLIDE_MILLIS.toLong())
        // The table is a block of its own among the runs of text, and shows as a grid.
        val table = model.draft!!.blocks.first { Markdown.tableOf(it.text) != null }
        assertEquals(listOf("Green", "Brown", "Ratio"), Markdown.tableOf(table.text)!!.header)
        assertTrue(window.find { it.key == "cell-${table.id}-0-2" }.isNotEmpty(), "the header's last cell")
        assertTrue(window.find { it.key == "cell-${table.id}-1-2" }.isNotEmpty(), "the row's last cell")
        // The text around it stays fields of text, with the Markdown as it is written.
        assertTrue(window.shows("## Green and brown"))
        // Ticking a cell of the header edits it; the reading view shows the new word.
        model.draft!!.editCell(table.id, 0, 0, "Leafy")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertTrue("| Leafy | Brown | Ratio |" in store.on(Shelf.Notes).getValue("talk.md").text)
    }

    @Test
    fun aPresentationTurnsSlidesByTapKeyAndSwipe() {
        val presenting = ArrayList<Boolean>()
        val (window, model) = open(platform = object : NotesPlatform {
            override fun presenting(on: Boolean) { presenting += on }
        })
        model.open(model.notes.first { it.name == "talk.md" })
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("note.menu")
        window.advance(0)
        window.click("present")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(listOf(true), presenting)
        assertTrue(window.shows("1 / 5"))
        // The title is wrapped over two lines, and the test finds text by line.
        assertTrue(window.shows("Composting at"))
        // A tap on the right shows the next slide, one on the left the one before.
        val stage = window.boundsOf("slide")
        window.click(stage.left + stage.width * 0.8f, stage.top + 40f)
        assertTrue(window.shows("2 / 5"))
        assertTrue(window.shows("Why compost"))
        window.click(stage.left + 20f, stage.top + 40f)
        assertTrue(window.shows("1 / 5"))
        window.window.keyDown(Keys.Right)
        window.renderFrame()
        window.window.keyDown(Keys.Space)
        window.renderFrame()
        assertTrue(window.shows("3 / 5"))
        // A swipe to the right goes back.
        val y = stage.top + stage.height / 2
        window.window.mouseDown(stage.left + 60f, y)
        window.window.mouseMove(stage.left + 160f, y)
        window.window.mouseMove(stage.left + 260f, y)
        window.window.mouseUp(stage.left + 260f, y)
        window.renderFrame()
        assertTrue(window.shows("2 / 5"))
        // Past the last slide nothing turns.
        repeat(6) { model.turn(1) }
        window.renderFrame()
        assertTrue(window.shows("5 / 5"))
        window.window.keyDown(Keys.Escape)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(listOf(true, false), presenting)
        assertEquals(NotesScreen.Open("talk.md"), model.nav.top)
    }

    @Test
    fun aNoteKeepsItsColourInTheSettingsAndLosesItWithTheNote() {
        val store = MemoryNoteStore(SampleNotes.notes)
        val settings = SettingsStore.inMemory(mapOf("pinned" to SampleNotes.pinned))
        val (window, model) = open(store, settings)
        window.click("note-shopping.md")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("note.menu")
        window.renderFrame()
        window.click("color-Amber")
        window.renderFrame()
        assertEquals(NoteColor.Amber, model.colorOf("shopping.md"))
        assertEquals("shopping.md\tAmber", settings["colors"])
        // The Markdown file never holds it.
        model.close()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertFalse("Amber" in store.on(Shelf.Notes).getValue("shopping.md").text)
        // Another start reads it again; a line that names no colour is skipped.
        settings.setLines("colors", settings.lines("colors") + "broken" + "soup.md\tMauve")
        val again = NotesModel(MemoryNoteStore(SampleNotes.notes), settings, SampleDates())
        assertEquals(NoteColor.Amber, again.colorOf("shopping.md"))
        assertEquals(NoteColor.None, again.colorOf("soup.md"))
        again.release()
        // Taking the colour off removes its line.
        model.setColor("shopping.md", NoteColor.None)
        assertEquals(emptyList(), settings.lines("colors"))
        // A note in the trash keeps its colour; deleted for good, it loses it.
        model.setColor("soup.md", NoteColor.Blue)
        model.moveToTrash("soup.md")
        assertEquals(NoteColor.Blue, model.colorOf("soup.md"))
        model.deleteForever(model.trash.single { it.name == "soup.md" })
        assertEquals(NoteColor.None, model.colorOf("soup.md"))
        assertEquals(emptyList(), settings.lines("colors"))
    }

    @Test
    fun aNoteThatExpiresInTheTrashLosesItsColour() {
        val store = MemoryNoteStore(SampleNotes.notes, listOf(Note("ancient.md", "# Ancient", now - 31 * SampleDates.DAY)))
        val settings = SettingsStore.inMemory(mapOf("colors" to "ancient.md\tGreen"))
        val (_, model) = open(store, settings)
        assertEquals(NoteColor.None, model.colorOf("ancient.md"))
        assertEquals(emptyList(), settings.lines("colors"))
    }

    @Test
    fun enterInARunOfTextGoesOnWithTheListItsLineHolds() {
        fun edit(text: String, caret: Int = text.length, end: Int = caret) = NoteText.listEnter(text, caret, end)
        // A bullet repeats, a number counts on, a tick starts unticked, the indent stays.
        assertEquals(ListEdit(10, 10, "\n- "), edit("- buy milk"))
        assertEquals(ListEdit(3, 3, "\n* "), edit("* a"))
        assertEquals(ListEdit(8, 8, "\n2. "), edit("1. first"))
        assertEquals(ListEdit(7, 7, "\n3) "), edit("2) next"))
        assertEquals(ListEdit(4, 4, "\n10. "), edit("9. x"))
        assertEquals(ListEdit(10, 10, "\n- [ ] "), edit("- [x] done"))
        assertEquals(ListEdit(8, 8, "\n2. [ ] "), edit("1. [x] a"))
        assertEquals(ListEdit(7, 7, "\n  - "), edit("  - sub"))
        // The entry is the line the caret is on, here the second.
        assertEquals(ListEdit(8, 8, "\n- "), edit("text\n- a"))
        // In the middle of the entry's text, what follows the caret moves into the next entry.
        assertEquals(ListEdit(6, 6, "\n- "), edit("- buy milk", 6))
        assertEquals(ListEdit(2, 2, "\n- "), edit("- buy", 2))
        // A selection is replaced by the break and the marker.
        assertEquals(ListEdit(2, 6, "\n- "), edit("- a\n- b", 2, 6))
        // At a line's start, or inside the marker, the field breaks the line plainly: the entry
        // moves down whole and the line above is left as it was.
        assertNull(edit("- a\n- b", 4))
        assertNull(edit("- a", 0))
        assertNull(edit("- [x] done", 3))
        assertNull(edit("- \n- b", 3))
        // No entry, no edit.
        assertNull(edit("hello"))
        assertNull(edit("hello", 0))
        assertNull(edit(""))
        assertNull(edit("-no space"))
        assertNull(edit("- - -"))
        assertNull(edit("* * *"))
        // Enter on an entry that holds nothing yet ends the list: its marker goes, no break.
        assertEquals(ListEdit(0, 2, ""), edit("- "))
        assertEquals(ListEdit(0, 3, ""), edit("1. "))
        assertEquals(ListEdit(0, 4, ""), edit("  - "))
        assertEquals(ListEdit(0, 6, ""), edit("- [ ] "))
        assertEquals(ListEdit(2, 4, ""), edit("a\n- "))
        assertEquals(ListEdit(0, 2, ""), edit("- \n- b", 2))
    }

    @Test
    fun enterContinuesAListInATextBlockAndAnEmptyEntryLeavesIt() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        // The body's text block has the focus; a list written into it goes on with Enter.
        window.window.textInput("- Milk")
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        window.window.textInput("Eggs")
        window.renderFrame()
        assertEquals(listOf("- Milk\n- Eggs"), model.draft!!.blocks.map { it.text })
        // Enter on the entry still empty leaves the list; the next line is plain text.
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        window.window.textInput("Ask Ben")
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        assertEquals("- Milk\n- Eggs\nAsk Ben", store.on(Shelf.Notes).values.single().text)
    }

    @Test
    fun enterCountsANumberedListOnAndBreaksPlainlyAtALinesStart() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        window.click("list.new")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.window.textInput("1. First")
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        window.window.textInput("Second")
        window.renderFrame()
        assertEquals(listOf("1. First\n2. Second"), model.draft!!.blocks.map { it.text })
        // At the start of the second entry, Enter only moves it down a line.
        window.window.keyDown(Keys.Home)
        window.renderFrame()
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        assertEquals(listOf("1. First\n\n2. Second"), model.draft!!.blocks.map { it.text })
    }

    // A note can come from somebody else, and "[Our plan](file:///...)" shows only "Our plan".
    @Test
    fun aLinkOpensOnlyAWebPageOrAMailAddress() {
        val opened = ArrayList<String>()
        val text = "# Links\n\n[Plan](content://dev.kpui.examples.files/secret) and [Garden](https://garden.example.org/plan)\n"
        val (window, model) = open(
            store = MemoryNoteStore(listOf(Note("links.md", text, now))),
            platform = object : NotesPlatform {
                override fun openLink(url: String) { opened += url }
            },
        )
        model.open(model.notes.single())
        window.advance(Nav.SLIDE_MILLIS.toLong())
        model.readMode(true)
        window.advance(0)
        // The line's first word is the one link, its last word the other.
        val line = window.find { it.text == "Plan and Garden" && it.isVisible }.single().bounds
        window.click(line.left + 8f, line.top + line.height / 2)
        window.advance(0)
        assertEquals(emptyList(), opened, "an address of the phone's own is not opened")
        window.click(line.right - 8f, line.top + line.height / 2)
        window.advance(0)
        assertEquals(listOf("https://garden.example.org/plan"), opened)

        opened.clear()
        val web = listOf("http://example.org", "HTTPS://Example.org/a?b=c#d", "mailto:anna@example.org", "MailTo:anna@example.org?subject=Hi")
        val other = listOf(
            "file:///data/data/dev.kpui.examples.android/files/notes/a.md", "content://sms/inbox", "intent:#Intent;action=android.intent.action.CALL;end",
            "tel:0900123456", "javascript:alert(1)", "market://details?id=x", "geo:0,0?q=x", "kpui://settings", "https:example.org", "https://",
            "mailto:", "example.org", "", " https://example.org", "https://example.org\u0000", "ht\ttps://example.org", "//example.org", ":https://example.org",
        )
        for (url in web) assertTrue(NotesModel.opens(url), url)
        for (url in other) assertFalse(NotesModel.opens(url), url)
        (web + other).forEach(model::openLink)
        assertEquals(web, opened)
    }

    /** A platform whose picker answers with [folder], counting how often it was asked. */
    private class ExportPlatform(val folder: suspend () -> NotesFolder?) : NotesPlatform {
        var asked = 0
        override suspend fun pickExportFolder(): NotesFolder? {
            asked++
            return folder()
        }
    }

    /** A folder that keeps what is written, by name. */
    private class MapFolder(val failAfter: Int = Int.MAX_VALUE) : NotesFolder {
        val files = LinkedHashMap<String, String>()
        override fun write(name: String, text: String) {
            if (files.size == failAfter) throw IOException("No space left")
            files[name] = text
        }
        override fun write(name: String, bytes: ByteArray) = write(name, bytes.decodeToString())
    }

    private fun HeadlessWindow.export() {
        click("list.menu")
        renderFrame()
        click("menu-export")
        renderFrame()
    }

    @Test
    fun exportWritesEveryNoteIntoThePickedFolderOffTheUiThread() {
        val folder = MapFolder()
        // A dispatcher that runs at once but says whether the write went through it.
        var onIo = false
        val io = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                onIo = true
                try { block.run() } finally { onIo = false }
            }
        }
        val writesOnIo = ArrayList<Boolean>()
        val watched = object : NotesFolder {
            override fun write(name: String, text: String) {
                writesOnIo += onIo
                folder.write(name, text)
            }
            override fun write(name: String, bytes: ByteArray) = folder.write(name, bytes)
        }
        val (window, model) = open(platform = ExportPlatform { watched }, io = io)
        window.export()
        // Every note as a Markdown file named after it, the trash not among them, each
        // written on `io`.
        assertEquals(SampleNotes.notes.associate { ExportNames.of(SampleNotes.notes).getValue(it.name) to it.text }, folder.files)
        assertEquals("Pumpkin soup", folder.files["Pumpkin soup.md"]?.lines()?.first()?.removePrefix("# "))
        assertEquals(List(SampleNotes.notes.size) { true }, writesOnIo)
        assertEquals(ExportResult(SampleNotes.notes.size, SampleNotes.notes.size), model.exported)
        assertFalse(model.exporting)
        val message = "${SampleNotes.notes.size} notes exported"
        assertTrue(window.shows(message))
        window.advance(NotesModel.EXPORT_MESSAGE_MILLIS)
        window.renderFrame()
        assertFalse(window.shows(message))
    }

    @Test
    fun aFailingExportSaysSoAndTheAppGoesOn() {
        // The folder fills up after two notes.
        val (window, model) = open(platform = ExportPlatform { MapFolder(failAfter = 2) })
        window.export()
        val total = SampleNotes.notes.size
        assertEquals(ExportResult(2, total, "There is not enough free space. Delete something you no longer need and try again."), model.exported)
        assertTrue(window.shows("Export failed after 2 of $total"))
        assertTrue(window.shows("enough free space."))
        assertFalse(model.exporting)
        // The picker itself failing is reported the same way, and the next export can start.
        val (window2, model2) = open(platform = ExportPlatform { throw IllegalStateException("No picker") })
        window2.export()
        assertEquals(ExportResult(0, total, "Something unexpected went wrong (No picker)."), model2.exported)
        assertFalse(model2.exporting)
        assertTrue(window2.shows("Export failed after 0 of $total"))
        assertTrue(window2.shows("went wrong"))
    }

    @Test
    fun aCancelledExportWritesNothingAndWithoutNotesNoFolderIsAskedFor() {
        val empty = ExportPlatform { null }
        val (window, model) = open(MemoryNoteStore(), SettingsStore.inMemory(), platform = empty)
        window.export()
        assertEquals(0, empty.asked)
        assertTrue(window.shows("No notes to export"))
        window.advance(NotesModel.EXPORT_MESSAGE_MILLIS)
        window.renderFrame()
        assertFalse(window.shows("No notes to export"))
        assertNull(model.exported)
        // With notes the picker comes up, and the user lets it be.
        val cancelled = ExportPlatform { null }
        val (window2, model2) = open(platform = cancelled)
        window2.export()
        assertEquals(1, cancelled.asked)
        assertNull(model2.exported)
        assertFalse(model2.exporting)
    }

    @Test
    fun aSecondExportWaitsForTheFirstAndWhatWasTypedMeanwhileGoesWithIt() {
        val answer = CompletableDeferred<NotesFolder?>()
        val platform = ExportPlatform { answer.await() }
        val (window, model) = open(platform = platform)
        window.export()
        assertTrue(model.exporting)
        // A second tap while the picker is up asks for no second folder.
        model.export()
        assertEquals(1, platform.asked)
        // A note changed while the picker is up goes out as it is then.
        model.open(model.notes.first { it.name == "door-code.md" })
        model.draft!!.edit(model.draft!!.blocks.first().id, "Gate 1234")
        val folder = MapFolder()
        answer.complete(folder)
        window.advance(0)
        assertEquals("# Door code\n\nGate 1234", folder.files["Door code.md"])
        assertFalse(model.exporting)
    }

    @Test
    fun exportNamesAreTheTitlesMadeSafeAndUnique() {
        fun note(name: String, text: String) = Note(name, text, 0L)
        val notes = listOf(
            note("1765022400000.md", "# Pumpkin soup\n\nRoast it first."),
            note("1765022400001.md", "# pumpkin SOUP\n\nThe second one."),
            note("1765022400002.md", "# Pumpkin soup\n\nA third."),
            note("1765022400003.md", "Ideas: a bench? <maybe> a/b \"pond\"|\tmore..."),
            note("1765022400004.md", "- [ ] Milk\n- [x] Eggs"),
            note("1765022400005.md", "# ...\n\n"),
            note("1765022400006.md", "# CON"),
            note("1765022400007.md", "# " + "Wörter ".repeat(30)),
            note("1765022400008.md", "# \uD83C\uDF83 Halloween. "),
            note("old.txt", "Plain text from by hand"),
        )
        val names = ExportNames.of(notes)
        assertEquals(
            listOf(
                "Pumpkin soup.md", "pumpkin SOUP (2).md", "Pumpkin soup (3).md",
                "Ideas a bench maybe a b pond more.md", "Milk.md", "1765022400005.md", "CON_.md",
            ),
            notes.take(7).map { names.getValue(it.name) },
            "case is no difference, a title of marks falls back to the file's own name",
        )
        val long = names.getValue("1765022400007.md")
        assertTrue(long.removeSuffix(".md").encodeToByteArray().size <= ExportNames.MAX_BYTES, long)
        assertTrue(long.startsWith("Wörter Wörter") && long.endsWith("Wörter.md"), "cut at a word: $long")
        assertEquals("\uD83C\uDF83 Halloween.md", names.getValue("1765022400008.md"))
        assertEquals("Plain text from by hand.md", names.getValue("old.txt"), "a .txt note goes out as Markdown")
        // The same notes in another order, or exported again, keep their names.
        assertEquals(names, ExportNames.of(notes.reversed()))
        assertEquals(10, names.values.map { it.lowercase() }.toSet().size)
    }

    @Test
    fun aSingleNoteIsExportedFromItsMenuUnderTheNameItHasAmongAll() {
        val folder = MapFolder()
        val platform = ExportPlatform { folder }
        val (window, model) = open(platform = platform)
        model.open(model.notes.first { it.name == "soup.md" })
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("note.menu")
        window.advance(0)
        window.renderFrame()
        java.io.File("build/notes").mkdirs()
        window.screenshot(java.io.File("build/notes/notes-export-one-menu.png"))
        window.click("note-export")
        window.advance(0)
        window.renderFrame()
        assertEquals(1, platform.asked)
        assertEquals(mapOf("Pumpkin soup.md" to SampleNotes.notes.first { it.name == "soup.md" }.text), folder.files)
        assertEquals(ExportResult(1, 1), model.exported)
        assertTrue(window.shows("1 note exported"), "the message shows over the open note")
        window.screenshot(java.io.File("build/notes/notes-export-one-done.png"))
        // In the reading view too, and a second time into the same file.
        model.readMode(true)
        window.advance(NotesModel.EXPORT_MESSAGE_MILLIS)
        window.click("note.menu")
        window.advance(0)
        window.click("note-export")
        window.advance(0)
        window.renderFrame()
        assertEquals(listOf("Pumpkin soup.md"), folder.files.keys.toList())
        assertTrue(window.shows("1 note exported"))
    }

    /** A provider's folder in memory: documents by id, and what was asked of it. */
    private class FakeTree(names: Map<String, String>) : DocumentTree {
        val documents = names.entries.associate { (name, text) -> "id-$name" to (name to text) }.toMutableMap()
        var listings = 0
        override fun children(): Map<String, String> {
            listings++
            return documents.entries.associate { (id, doc) -> doc.first to id }
        }
        override fun create(name: String): String {
            val id = "new-$name"
            documents[id] = name to ""
            return id
        }
        override fun overwrite(id: String, bytes: ByteArray) {
            val (name, _) = documents.getValue(id)
            documents[id] = name to bytes.decodeToString()
        }
        fun byName(): Map<String, String> = documents.values.groupBy({ it.first }, { it.second }).mapValues { it.value.single() }
    }

    @Test
    fun anExportIntoADocumentTreeWritesOverItsEarlierFilesAndDeletesNothing() {
        val tree = FakeTree(mapOf("soup.md" to "an older, longer soup", "photo.jpg" to "jpeg"))
        val folder = DocumentTreeFolder(tree)
        folder.write("soup.md", "soup")
        folder.write("books.md", "books")
        // The earlier file is written over in place, a new one created once; the folder's
        // other files stay, and its children are read once for the whole export.
        assertEquals(mapOf("soup.md" to "soup", "photo.jpg" to "jpeg", "books.md" to "books"), tree.byName())
        assertEquals("soup", tree.documents.getValue("id-soup.md").second)
        assertEquals(1, tree.listings)
        // Exporting again makes no copies.
        val again = DocumentTreeFolder(tree)
        again.write("soup.md", "soup 2")
        again.write("books.md", "books 2")
        assertEquals(mapOf("soup.md" to "soup 2", "photo.jpg" to "jpeg", "books.md" to "books 2"), tree.byName())
        assertEquals(3, tree.documents.size)
        // The phone's storage does not tell cases apart: "Soup.md" is the file "soup.md".
        DocumentTreeFolder(tree).write("Soup.md", "soup 3")
        assertEquals(3, tree.documents.size)
        assertEquals("soup 3", tree.documents.getValue("id-soup.md").second)
    }

    @Test
    fun theExportFolderKeepsOneLastingGrant() {
        val taken = ArrayList<String>()
        val released = ArrayList<String>()
        val grants = object : FolderGrants {
            override fun take(uri: String) { taken += uri }
            override fun release(uri: String) {
                released += uri
                if (uri == "gone") throw SecurityException("No grant for $uri")
            }
        }
        val settings = SettingsStore.inMemory()
        val memory = ExportFolderMemory(settings, grants)
        assertNull(memory.last)
        memory.picked("tree-a")
        assertEquals(listOf("tree-a"), taken)
        assertEquals("tree-a", memory.last)
        // The same folder again keeps its grant; another one releases the one before.
        memory.picked("tree-a")
        assertEquals(emptyList(), released)
        memory.picked("tree-b")
        assertEquals(listOf("tree-a"), released)
        assertEquals("tree-b", ExportFolderMemory(settings, grants).last)
        // A grant that is gone already does not stop the next export.
        memory.picked("gone")
        memory.picked("tree-c")
        assertEquals(listOf("tree-a", "tree-b", "gone"), released)
        assertEquals("tree-c", memory.last)
    }

    @Test
    fun theFolderStoreKeepsMarkdownFilesAndATrashFolder() = runBlocking {
        val dir = Files.createTempDirectory("kpui-notes").toFile()
        try {
            val store = FolderNoteStore(JavaFolder(dir))
            store.write(Note("a.md", "# A\n\n- [ ] x", now))
            store.write(Note("b.md", "Plain", now - 1000))
            store.move("b.md", Shelf.Notes, Shelf.Trash, now)
            store.flush()
            assertEquals("# A\n\n- [ ] x", dir.resolve("a.md").readText())
            assertTrue(dir.resolve(".trash/b.md").exists())
            assertEquals(listOf(Note("a.md", "# A\n\n- [ ] x", now)), store.load(Shelf.Notes))
            assertEquals(listOf("b.md"), store.load(Shelf.Trash).map { it.name })
            // A file put there by hand is a note too, and no temporary file is left over.
            dir.resolve("by-hand.txt").writeText("Hello")
            assertEquals(setOf("a.md", "by-hand.txt"), store.load(Shelf.Notes).map { it.name }.toSet())
            store.delete("b.md", Shelf.Trash)
            store.flush()
            assertEquals(emptyList(), store.load(Shelf.Trash))
            assertEquals(listOf("a.md", "by-hand.txt"), dir.list()!!.filter { !it.startsWith(".trash") }.sorted())
        } finally {
            dir.deleteRecursively()
        }
    }
}
