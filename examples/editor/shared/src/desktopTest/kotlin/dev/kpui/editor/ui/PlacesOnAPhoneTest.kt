package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.TestDisk
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a tool window under the editors lists, on a phone: over the whole screen, a tap opens a place, and Back returns. */
class PlacesOnAPhoneTest {
    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val root = "/work/zoo"
    private val animal = "$root/src/Animal.kt"
    private val cats = "$root/src/Cats.kt"
    private val many = "$root/src/Many.kt"
    private val clock = VirtualClock()
    private val disk = TestDisk(
        animal to "package zoo\n\nabstract class Animal(val name: String) {\n    fun feed(grams: Int) = println(name + grams)\n}\n",
        cats to "package zoo\n\nopen class Cat(name: String) : Animal(name)\n\nclass Lion : Cat(\"Lion\") {\n    val prey: Animal? = null\n}\n",
        many to "package zoo\n\n" + (1..60).joinToString("") { "fun day$it(cat: Cat) = cat.feed($it)\n" },
        "$root/notes.txt" to "Water\n",
    )
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
    }

    private fun open(path: String = animal, theme: Theme = Theme.light(), scale: Float = 1f): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(disk, root)
        val window = HeadlessWindow(412, 892, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        window.renderFrame()
        ide.open(path)
        until(window, "the file") { ide.activeEditor?.loading == false }
        return ide to window
    }

    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            Thread.sleep(5)
            clock.advance(50)
            window.renderFrame()
        }
        window.renderFrame()
    }

    private fun HeadlessWindow.save(name: String) {
        renderFrame()
        screenshot(File(File("build/editor").apply { mkdirs() }, "$name.png"))
    }

    private fun caretOn(ide: IdeView, piece: String): CodeView {
        val code = ide.activeEditor!!.code
        code.document.setCaret(code.document.rope.toString().indexOf(piece) + 1)
        return code
    }

    // Later than any touch that the window made up itself.
    private var touchedAt = 1_000_000L

    private fun HeadlessWindow.tapText(text: String) {
        val at = find { it.text == text }.last().bounds
        touchedAt += 2_000
        window.touchDown(0, at.x + 5f, at.y + at.height / 2, touchedAt)
        window.touchUp(0, at.x + 5f, at.y + at.height / 2, touchedAt + 60)
        renderFrame()
    }

    @Test
    fun usagesFromTheToolbarAndBackToThem() {
        val (ide, window) = open()
        val word = window.find { it.text?.contains("feed(") == true }.first()
        val advance = word.bounds.width / word.text!!.length
        window.longPress(Point(word.bounds.x + advance * (word.text!!.indexOf("feed") + 1.5f), word.bounds.y + word.bounds.height / 2))
        window.settle()
        window.clickText("Find usages")
        until(window, "the usages") { ide.bottomTool == BottomTool.Usages }
        assertTrue(window.shows("Usages of feed") && window.shows("61 usages in 2 files"))
        assertFalse(window.shows("Commands"), "they have the whole screen")
        // Far down, where a tap opens one and Back shows the list where it was.
        val list = window.boundsOf("tree")
        repeat(8) { window.window.scroll(list.x + 50f, list.y + 200f, 0f, 120f) }
        window.settle()
        assertFalse(window.shows("Many.kt"), "it is scrolled")
        val row = window.find { it.text == "fun day30(cat: Cat) = cat.feed(30)" }.single().bounds
        window.tapText("fun day30(cat: Cat) = cat.feed(30)")
        until(window, "the file") { ide.files.activePath == many && ide.activeEditor?.loading == false }
        assertNull(ide.bottomTool)
        val doc = ide.activeEditor!!.code.document
        until(window, "the place") { doc.rope.lineOf(doc.primary.head) == 31 }
        assertEquals("feed", doc.textOf(doc.primary))
        window.settle()
        assertFalse(ide.activeEditor!!.isFocused, "the keyboard would cover what is to be read")
        assertTrue(window.window.back())
        window.renderFrame()
        window.renderFrame()
        assertEquals(BottomTool.Usages, ide.bottomTool)
        assertEquals(row, window.find { it.text == "fun day30(cat: Cat) = cat.feed(30)" }.single().bounds)
        assertTrue(window.window.back())
        window.renderFrame()
        assertNull(ide.bottomTool)
        assertFalse(window.window.back(), "then Back is the system's")
    }

    @Test
    fun backForgetsTheListOnceAnotherFileIsOpened() {
        val (ide, window) = open()
        caretOn(ide, "feed").findUsages()
        until(window, "the usages") { ide.bottomTool == BottomTool.Usages }
        window.tapText("fun day1(cat: Cat) = cat.feed(1)")
        until(window, "the file") { ide.files.activePath == many && ide.activeEditor?.loading == false }
        ide.open(cats)
        until(window, "the other file") { ide.activeEditor?.loading == false }
        assertFalse(window.window.back())
    }

    @Test
    fun typesUnfoldAndLeadToTheirFiles() {
        val (ide, window) = open(cats)
        caretOn(ide, "Animal?")
        window.window.dispatch(ShowTypeHierarchy)
        until(window, "the types") { ide.hierarchy?.top?.calls?.isNotEmpty() == true }
        assertTrue(window.shows("Types around Animal") && window.shows("1 subtype"))
        window.tapText("Cat")
        until(window, "what is below") { ide.hierarchy!!.rows().any { it.item.name == "Lion" } }
        window.clickText("Cats.kt:5")
        until(window, "the place") { ide.bottomTool == null && ide.activeEditor!!.code.document.let { it.rope.lineOf(it.primary.head) } == 4 }
        until(window, "the keys after a mouse's click") { ide.activeEditor!!.isFocused }
        assertTrue(window.window.back())
        window.renderFrame()
        assertEquals(BottomTool.Hierarchy, ide.bottomTool)
    }

    @Test
    fun onlyWhatCanBeAskedIsOffered() {
        val (ide, window) = open()
        for (action in listOf(FindUsages, GoToImplementation, ShowTypeHierarchy)) assertTrue(window.window.isActionAvailable(action), action.label)
        for (action in listOf(ShowCallHierarchy, GoToType, ToggleProblems)) assertFalse(window.window.isActionAvailable(action), action.label)
        ide.open("$root/notes.txt")
        until(window, "the notes") { ide.activeEditor?.loading == false }
        assertTrue(window.window.isActionAvailable(FindUsages))
        assertFalse(window.window.isActionAvailable(ShowTypeHierarchy))
    }

    @Test
    fun looksRight() {
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (ide, window) = open(theme = theme, scale = 2f)
            val word = window.find { it.text?.contains("feed(") == true }.first()
            val advance = word.bounds.width / word.text!!.length
            window.longPress(Point(word.bounds.x + advance * (word.text!!.indexOf("feed") + 1.5f), word.bounds.y + word.bounds.height / 2))
            window.settle()
            window.save("places-phone-toolbar-$name")
            window.clickText("Find usages")
            until(window, "the usages") { ide.bottomTool == BottomTool.Usages }
            window.settle()
            window.save("places-phone-usages-$name")
            ide.bottomTool = null
            window.renderFrame()
            caretOn(ide, "Animal").showTypeHierarchy()
            until(window, "the types") { ide.hierarchy?.top?.calls?.isNotEmpty() == true }
            window.settle()
            window.save("places-phone-types-$name")
            window.dispose()
        }
    }
}
