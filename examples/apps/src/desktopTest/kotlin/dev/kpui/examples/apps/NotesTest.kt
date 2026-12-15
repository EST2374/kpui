package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.Note
import dev.kpui.examples.apps.notes.NoteText
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesPlatform
import dev.kpui.examples.apps.notes.NotesScreen
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.SampleNotes
import dev.kpui.examples.apps.notes.notesThemes
import dev.kpui.examples.apps.notes.Shelf
import kotlinx.coroutines.runBlocking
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
    ): Pair<HeadlessWindow, NotesModel> {
        val model = NotesModel(store, settings, SampleDates(), platform)
        val window = HeadlessWindow(width, 800, clock = VirtualClock()) { NotesView(model, notesThemes(ThemeMode.Light)) }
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
        assertTrue(window.shows("No notes yet. Tap + to write one."))
        window.click("new-note")
        window.advance(NAV_SLIDE_MILLIS.toLong())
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
        window.click("note-back")
        assertEquals("# Flat\n\nCall the plumber", store.on(Shelf.Notes).values.single().text)
        window.advance(NAV_SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Flat"))
        assertTrue(window.shows("Call the plumber"))
        assertEquals(NotesScreen.List, model.nav.top)
    }

    @Test
    fun aNewNoteLeftEmptyIsNotKept() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        window.click("new-note")
        window.advance(NAV_SLIDE_MILLIS.toLong())
        window.window.textInput("x")
        window.window.keyDown(Keys.Backspace)
        window.advance(NotesModel.SAVE_DELAY_MILLIS)
        model.back()
        window.advance(NAV_SLIDE_MILLIS.toLong())
        assertTrue(store.on(Shelf.Notes).isEmpty())
        assertTrue(model.notes.isEmpty())
        assertTrue(window.shows("No notes yet. Tap + to write one."))
    }

    @Test
    fun enterInAChecklistItemStartsTheNextAndTicksAreSaved() {
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory())
        window.click("new-note")
        window.advance(NAV_SLIDE_MILLIS.toLong())
        window.click("add-item")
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
    fun aNoteMovedToTheTrashCanBeTakenBack() {
        val store = MemoryNoteStore(SampleNotes.notes, SampleNotes.trash)
        val settings = SettingsStore.inMemory(mapOf("pinned" to SampleNotes.pinned))
        val (window, model) = open(store, settings)
        window.click("note-door-code.md")
        window.advance(NAV_SLIDE_MILLIS.toLong())
        window.click("note-menu")
        window.renderFrame()
        window.clickText("Move to trash")
        window.advance(NAV_SLIDE_MILLIS.toLong())
        assertEquals(NotesScreen.List, model.nav.top)
        assertTrue(window.shows("Door code moved to trash"))
        assertFalse("door-code.md" in store.on(Shelf.Notes))
        assertTrue("door-code.md" in store.on(Shelf.Trash))
        assertEquals("shopping.md", settings["pinned"])
        window.click("undo")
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
        window.click("open-trash")
        window.advance(NAV_SLIDE_MILLIS.toLong())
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
        assertFalse("books.md" in store.on(Shelf.Trash))
        window.click("empty-trash")
        window.renderFrame()
        assertTrue(window.shows("Empty the trash?"))
        window.click("confirm-empty")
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
        window.advance(NAV_SLIDE_MILLIS.toLong())
        window.click("pin")
        window.click("note-back")
        window.advance(NAV_SLIDE_MILLIS.toLong())
        assertEquals("soup.md", settings["pinned"])
        assertEquals(listOf("soup.md"), model.pinnedNotes.map { it.name })
        // Another start reads them.
        val again = NotesModel(MemoryNoteStore(SampleNotes.notes), settings, SampleDates())
        assertTrue(again.isPinned("soup.md"))
        again.release()
    }

    @Test
    fun sharedTextBecomesANoteAndANoteIsSharedAsText() {
        val shared = ArrayList<Pair<String, String>>()
        val store = MemoryNoteStore()
        val (window, model) = open(store, SettingsStore.inMemory(), object : NotesPlatform {
            override fun share(subject: String, text: String) { shared += subject to text }
        })
        model.receive("Recipe from Clara", "Lentils, cumin, lemon.")
        window.advance(NAV_SLIDE_MILLIS.toLong())
        // Kept at once, before anything is typed.
        assertEquals("# Recipe from Clara\n\nLentils, cumin, lemon.", store.on(Shelf.Notes).values.single().text)
        assertEquals(listOf<NotesScreen>(NotesScreen.List, NotesScreen.Open("$now.md")), model.nav.stack)
        window.click("share")
        assertEquals(listOf("Recipe from Clara" to "Recipe from Clara\n\nLentils, cumin, lemon."), shared)
    }

    @Test
    fun aWideWindowShowsTwoColumns() {
        val (window, _) = open(width = 900)
        val a = window.boundsOf("note-trip.md")
        val b = window.boundsOf("note-ideas.md")
        assertEquals(a.y, b.y)
        assertTrue(b.x > a.right)
    }

    @Test
    fun theFolderStoreKeepsMarkdownFilesAndATrashFolder() = runBlocking {
        val dir = Files.createTempDirectory("kpui-notes").toFile()
        try {
            val store = FolderNoteStore(dir)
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
