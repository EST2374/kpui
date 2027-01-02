package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.notes.NoteColor
import dev.kpui.examples.apps.notes.NotesContract
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesPlatform
import dev.kpui.examples.apps.notes.NotesScreen
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.notesManifests
import dev.kpui.examples.apps.notes.notesSkins
import dev.kpui.examples.apps.notes.notesThemes
import dev.kpui.skin.*
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The notes in their skins (docs/SKINS.md): the list and an open note do the same in each. */
class NotesSkinTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        SystemAppearance.safeArea = Edges.Zero
        SystemAppearance.keyboardHeight = 0f
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun SkinHost.choose(name: String) = choose(skins.first { it.name == name })

    private class Opened(val window: HeadlessWindow, val model: NotesModel, val skins: SkinHost)

    private fun open(width: Int = 390, height: Int = 800, skin: String = "kpui", mode: ThemeMode = ThemeMode.Light): Opened {
        host?.dispose()
        // A phone's, which hands notes to other apps.
        val model = NotesModel(platform = object : NotesPlatform {
            override val canShare get() = true
        })
        val skins = notesSkins().apply { choose(skin) }
        val window = HeadlessWindow(width, height, clock = VirtualClock()) { NotesView(model, notesThemes(mode), skins = skins) }
        host = window
        model.start()
        window.settle()
        return Opened(window, model, skins)
    }

    private fun HeadlessWindow.type(text: String) = text.forEach { window.textInput(it.toString()) }

    private fun HeadlessWindow.has(id: String) = find { it.key == id && it.isVisible && it.bounds.height > 0f }.isNotEmpty()

    @Test
    fun everySkinThatComesAlongIsClean() {
        for (text in notesManifests) {
            val check = SkinValidator(NotesContract).check(text)
            assertEquals(emptyList(), check.issues, check.skin.name)
        }
        assertEquals(emptyList(), SkinValidator(NotesContract).check(NotesContract.defaultSkin).issues)
    }

    @Test
    fun theDocumentNamesAllThereIsToUse() {
        val document = java.io.File("../../docs/SKINS.md").readText()
        for (name in NotesContract.roles + NotesContract.screens.map { it.id } + NotesContract.slots.map { it.id }) {
            assertTrue("`$name`" in document, "the document says nothing of $name")
        }
    }

    @Test
    fun everySkinHasEveryButtonAndTheyDoTheSame() {
        for (skin in notesSkins().skins) {
            val (window, model) = open(skin = skin.name).let { it.window to it.model }
            val name = skin.name
            for (id in listOf("list.trash", "list.menu", "list.new", "feedback", "note-search")) assertTrue(window.has(id), "$id in $name")
            window.click("feedback")
            window.settle()
            // "Bug" at 14 px between its edges, whatever size the skin gives the signs of its bar.
            assertTrue(window.boundsOf("feedback-bug").width < 64f, "the form is written as large as the signs in $name")
            window.click("feedback-cancel")
            window.settle()
            window.click("note-search")
            window.type("salz")
            window.settle()
            assertEquals("salz", model.query, name)
            window.click("note-trip.md")
            window.settle()
            assertEquals(NotesScreen.Open("trip.md"), model.nav.top, name)
            for (id in listOf("note.back", "note.mode", "note.pin", "note.share", "note.menu", "note.insert", "note.checklist")) assertTrue(window.has(id), "$id in $name")
            val blocks = model.draft!!.blocks.size
            window.click("note.checklist")
            window.settle()
            assertEquals(blocks + 1, model.draft!!.blocks.size, name)
            window.click("note.insert")
            window.settle()
            window.click("insert-components")
            window.settle()
            window.clickText("Table")
            window.settle()
            assertTrue(model.draft!!.blocks.any { it.text.startsWith("| Column") }, name)
            window.click("note.pin")
            window.click("note.mode")
            window.settle()
            assertTrue(model.isPinned("trip.md") && model.draft!!.reading, name)
            window.click("note.mode")
            window.settle()
            assertFalse(model.draft!!.reading, name)
            window.click("note.menu")
            window.settle()
            window.click("color-${NoteColor.Blue.name}")
            window.settle()
            assertEquals(NoteColor.Blue, model.colorOf("trip.md"), name)
            window.click("note.back")
            window.settle()
            assertEquals(NotesScreen.List, model.nav.top, name)
        }
    }

    @Test
    fun aNoteGoesOnInAnotherSkin() {
        val (window, model, skins) = open().let { Triple(it.window, it.model, it.skins) }
        window.click("list.new")
        window.settle()
        window.click("note-title")
        window.type("Half a ti")
        for (name in listOf("Index", "Dock", "Paper", "kpui")) {
            skins.choose(name)
            window.settle()
            // The caret is where it was, without a click.
            window.type("t")
            window.settle()
        }
        assertEquals("Half a titttt", model.draft!!.title)
    }

    @Test
    fun theLookIsChosenFromTheMenuAndKept() {
        val opened = open()
        opened.window.click("list.menu")
        opened.window.settle()
        opened.window.click("menu-look")
        opened.window.settle()
        opened.window.click("skin-dev.kpui.dock")
        opened.window.settle()
        assertEquals("Dock", opened.skins.current.name)
    }

    /** What lies over the page is clear of the status bar, and the page is not: it runs on behind it. */
    @Test
    fun theListRunsOnBehindTheStatusBarAndUnderTheDock() {
        SystemAppearance.safeArea = Edges(30f, 0f, 20f, 0f)
        for (name in listOf("kpui", "Dock")) {
            val window = open(skin = name).window
            val list = window.boundsOf("notes-list")
            assertEquals(0f, list.y, 0.5f, name)
            assertEquals(780f, list.bottom, 0.5f, name)
            assertTrue(window.boundsOf("note-search").y >= 30f, name)
            val first = window.find { (it.key as? String)?.startsWith("note-") == true && it.key != "note-search" && it.isVisible }.minBy { it.bounds.y }
            assertTrue(first.bounds.y >= if (name == "Dock") 102f else 142f, "$name: nothing lies under the top before it is scrolled there")
        }
        // Without a page under it, a skin begins below the status bar.
        assertEquals(94f, open(skin = "Paper").window.boundsOf("notes-list").y, 0.5f)
    }

    /** On a phone on its side with the keyboard open a skin shows what is typed in, and no more. */
    @Test
    fun theKeyboardOfAPhoneOnItsSideLeavesTheFieldAndTheNotes() {
        for (skin in notesSkins().skins) {
            val window = open(800, 360, skin = skin.name).window
            window.click("note-search")
            window.type("s")
            SystemAppearance.safeArea = Edges(0f, 0f, 220f, 0f)
            SystemAppearance.keyboardHeight = 220f
            window.settle()
            window.type("a")
            window.settle()
            val field = window.boundsOf("note-search")
            assertTrue(field.y >= 0f && field.bottom <= 140f, skin.name)
            assertFalse(window.has("list.trash"), skin.name)
            SystemAppearance.safeArea = Edges.Zero
            SystemAppearance.keyboardHeight = 0f
            window.settle()
            assertTrue(window.has("list.trash"), skin.name)
        }
    }

    @Test
    fun besideAnOpenNoteTheListIsWhereItWas() {
        for (skin in notesSkins().skins) {
            val (window, model) = open(1000, 700, skin = skin.name).let { it.window to it.model }
            window.click("note-trip.md")
            window.settle()
            assertFalse(window.has("note.back"), skin.name)
            assertTrue(window.boundsOf("notes-list").right <= window.boundsOf("note-page").x, skin.name)
            window.click("list.new")
            window.settle()
            assertNotEquals<Any?>(NotesScreen.Open("trip.md"), model.nav.top)
        }
    }
}
