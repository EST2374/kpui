package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.Note
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesPlatform
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.notesThemes
import dev.kpui.examples.apps.notes.Shelf
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** W3 of APPS-ROADMAP.md: a long title shows from its start, on as many lines as it needs. */
class NotesTitleTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private val title = "Packing list for the long weekend in Salzburg and the Salzkammergut"

    private fun open(store: MemoryNoteStore): Pair<HeadlessWindow, NotesModel> {
        val model = NotesModel(store, SettingsStore.inMemory(), SampleDates(), object : NotesPlatform {}, kotlinx.coroutines.Dispatchers.Unconfined)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { NotesView(model, notesThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.advance(0)
        model.open(model.notes.single())
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        return window to model
    }

    @Test
    fun aLongTitleShowsFromItsStart() {
        val (window, _) = open(MemoryNoteStore(listOf(Note("trip.md", "# $title\n\nPassport", SampleDates.DEC_6_2026_NOON))))
        // Every word of it is on the page: its start, which a one-line field scrolled away, and its end.
        val lines = window.window.find { it.isVisible && it.text != null && title.contains(it.text!!.trim()) && it.text!!.isNotBlank() }
        assertTrue(lines.size >= 2, "on more than one line: ${lines.map { it.text }}")
        assertEquals(title, lines.sortedBy { it.bounds.y }.joinToString(" ") { it.text!!.trim() })
        val field = window.window.find { it.key == "note-title" }.single().bounds
        assertTrue(field.x <= lines.minOf { it.bounds.x }, "nothing scrolled out to the left")
    }

    @Test
    fun enterInTheTitleGoesOnToTheText() {
        val store = MemoryNoteStore(listOf(Note("trip.md", "# Trip\n\nPassport", SampleDates.DEC_6_2026_NOON)))
        val (window, model) = open(store)
        window.click("note-title")
        window.window.textInput(" north")
        window.window.keyDown(Keys.Enter)
        window.window.textInput("Tickets ")
        window.click("note-back")
        // The title stays one line; the words after Enter went into the text below it.
        val saved = store.on(Shelf.Notes).values.single().text
        assertTrue(saved.startsWith("# Trip north\n\n"), saved)
        assertTrue("Tickets" in saved.substringAfter("\n\n"), saved)
        assertEquals("Trip north", model.notes.single().title)
    }
}
