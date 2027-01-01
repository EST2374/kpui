package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.PageSide
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokens
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** CSV and TSV files as tables beside their text. */
class TableUiTest {
    private val root = Files.createTempDirectory("kpui-editor-tables").toFile()
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        root.deleteRecursively()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun window(theme: Theme = Theme.light(), scale: Float = 1f, width: Int = 1300, height: Int = 800): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(NioProjectFs, root.invariantSeparatorsPath)
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        pass(window)
        return ide to window
    }

    private fun pass(window: HeadlessWindow, millis: Long = 1) {
        clock.advance(millis)
        repeat(5) {
            window.renderFrame()
            clock.advance(1)
            Thread.sleep(3)
        }
        window.renderFrame()
    }

    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            pass(window, 50)
        }
    }

    private fun put(name: String, text: String): String = File(root, name).apply { parentFile.mkdirs(); writeText(text) }.invariantSeparatorsPath

    private fun open(ide: IdeView, window: HeadlessWindow, path: String): EditorView {
        ide.open(path)
        until(window, path) { ide.activeEditor?.path == path && ide.activeEditor?.loading == false && ide.activeEditor?.grid.let { it == null || it.table != null } }
        pass(window)
        return ide.activeEditor!!
    }

    private fun EditorView.text() = code.document.rope.toString()

    private fun EditorView.selected() = code.document.textOf(code.document.primary)

    // The values of a column as they stand under each other in the table.
    private fun HeadlessWindow.column(vararg values: String): List<String> =
        find("tableRows") { it.text in values && it.isVisible }.sortedBy { it.bounds.y }.map { it.text!! }

    private val trees = """
        |name;kind;height;planted
        |Oak;leaf;21,5;1987
        |spruce;needle;30;2001
        |Birch;leaf;9;2015
        |"Lime; small";leaf;;1987
        |
    """.trimMargin()

    @Test
    fun aFileOfValuesIsATableBesideItsText() {
        val (ide, window) = window()
        val editor = open(ide, window, put("trees.csv", trees))
        val table = assertNotNull(editor.grid?.table)
        assertEquals(';', table.delimiter)
        assertEquals(PageSide.Both, editor.side)
        assertTrue(window.boundsOf("table").x > window.boundsOf("code").x + 200f)
        // The header names the columns; a value in quotes is shown without them.
        for (shown in listOf("name", "planted", "spruce", "Lime; small", "21,5")) assertTrue(window.find("table") { it.text == shown }.isNotEmpty(), shown)
        // Numbers stand at the right of their column, words at the left.
        val nine = window.find("tableRows") { it.text == "9" }.single().bounds
        val thirty = window.find("tableRows") { it.text == "30" }.single().bounds
        assertEquals(thirty.right, nine.right, 1f)
        assertEquals(window.find("tableRows") { it.text == "Oak" }.single().bounds.x, window.find("tableRows") { it.text == "Birch" }.single().bounds.x, 0.5f)
        // The third button says what the file is shown as.
        assertTrue(window.shows("Table") && !window.shows("Picture"))
        window.click("side:Page")
        pass(window)
        assertTrue(window.find { it.key == "code" }.isEmpty())
        assertTrue(window.find("table") { it.text == "spruce" }.isNotEmpty())
        window.click("side:Text")
        pass(window)
        assertTrue(window.find { it.key == "table" }.isEmpty())
        // Other files have no table.
        assertNull(open(ide, window, put("a.txt", "a,b\n1,2\n")).grid)
        assertEquals('\t', assertNotNull(open(ide, window, put("b.tsv", "a\tb\n1\t2\n")).grid?.table).delimiter)
    }

    @Test
    fun aClickOnAColumnsNameSortsByIt() {
        val (ide, window) = window()
        val editor = open(ide, window, put("trees.csv", trees))
        val names = arrayOf("Oak", "spruce", "Birch", "Lime; small")
        assertEquals(listOf("Oak", "spruce", "Birch", "Lime; small"), window.column(*names))
        window.click("column:2")
        pass(window)
        // As numbers, the row without one last.
        assertEquals(listOf("Birch", "Oak", "spruce", "Lime; small"), window.column(*names))
        assertTrue(window.find("table") { it.text == "▲" }.isNotEmpty())
        window.click("column:2")
        pass(window)
        assertEquals(listOf("spruce", "Oak", "Birch", "Lime; small"), window.column(*names))
        assertTrue(window.find("table") { it.text == "▼" }.isNotEmpty())
        // The rows keep the numbers they have in the file.
        assertEquals(listOf("2", "1", "3", "4"), window.find("tableRows") { it.isVisible && it.bounds.x < window.boundsOf("column:0").x }.sortedBy { it.bounds.y }.map { it.text!! })
        window.click("column:0")
        pass(window)
        assertEquals(listOf("Birch", "Lime; small", "Oak", "spruce"), window.column(*names))
        // What is typed is sorted in as well.
        editor.code.focus.focus()
        editor.code.document.setCaret(editor.text().length)
        window.window.textInput("Ash;leaf;12;2020\n")
        until(window, "the new row") { window.find("tableRows") { it.text == "Ash" }.isNotEmpty() }
        assertEquals(listOf("Ash", "Birch", "Lime; small", "Oak", "spruce"), window.column(*names, "Ash"))
        // The third click puts the rows back as the file has them.
        window.click("column:0")
        pass(window)
        window.click("column:0")
        pass(window)
        assertEquals(-1, editor.grid!!.sortedBy)
        assertEquals(listOf("Oak", "spruce", "Birch", "Lime; small", "Ash"), window.column(*names, "Ash"))
    }

    @Test
    fun aValueThatIsChosenIsSelectedInTheText() {
        val (ide, window) = window()
        val editor = open(ide, window, put("trees.csv", trees))
        val grid = editor.grid!!
        window.clickText("needle", within = "tableRows")
        pass(window)
        assertEquals("needle", editor.selected())
        assertEquals(2 to 1, grid.chosenRow to grid.chosenColumn)
        assertTrue(grid.focus.isFocused)
        // The arrow keys go on from there, and a value in quotes is selected with them.
        window.window.keyDown("down")
        window.window.keyDown("down")
        window.window.keyDown("left")
        pass(window)
        assertEquals("\"Lime; small\"", editor.selected())
        window.window.keyDown("c", Modifiers(control = true))
        assertEquals("Lime; small", window.window.clipboardText)
        // Past the last row there is none, above the first one the header.
        window.window.keyDown("down")
        window.window.keyDown("home", Modifiers(control = true))
        window.window.keyDown("up")
        pass(window)
        assertEquals("name", editor.selected())
        window.window.keyDown("end")
        pass(window)
        assertEquals("planted", editor.selected())
        // A value the row does not have is the end of its row.
        window.window.keyDown("end", Modifiers(control = true))
        window.window.keyDown("left")
        pass(window)
        assertEquals("", editor.selected())
        assertEquals(editor.text().indexOf(";;") + 1, editor.code.document.primary.head)
        // Enter goes to the text there.
        window.window.keyDown("enter")
        pass(window)
        assertTrue(editor.code.focus.isFocused)
        window.window.textInput("4")
        until(window, "the value typed") { window.find("tableRows") { it.text == "4" }.isNotEmpty() }
        assertTrue(editor.text().contains("leaf;4;1987"))
    }

    @Test
    fun theTableFollowsTheText() {
        val (ide, window) = window()
        val editor = open(ide, window, put("long.csv", "n,word\n" + (1..400).joinToString("") { "$it,word $it\n" }))
        assertTrue(window.find("tableRows") { it.text == "word 1" }.isNotEmpty())
        editor.code.scroll.scrollToY(editor.code.lineHeight * 300)
        until(window, "row 300") { window.find("tableRows") { it.text == "word 300" && it.isVisible }.isNotEmpty() }
        // The header stays where it is.
        assertTrue(window.find("table") { it.text == "word" && it.isVisible }.isNotEmpty())
        // Somebody jumps to a line: its value is marked.
        editor.revealOffset(editor.text().indexOf("word 37\n"))
        until(window, "row 37") { window.find("tableRows") { it.text == "word 37" && it.isVisible }.isNotEmpty() }
        assertEquals(37 to 1, editor.grid!!.chosenRow to editor.grid!!.chosenColumn)
    }

    @Test
    fun eachColumnOfTheTextHasItsColour() {
        val (ide, window) = window()
        val editor = open(ide, window, put("trees.csv", trees))
        val tokens = Tokens()
        editor.code.tokenizer.tokenize("Oak;leaf;21,5;1987", 0, tokens)
        assertEquals(listOf(TokenKind.Identifier, TokenKind.Punctuation, TokenKind.Keyword, TokenKind.Punctuation, TokenKind.String, TokenKind.Punctuation, TokenKind.Type), (0 until tokens.count).map { tokens.kind(it) })
    }

    @Test
    fun aWideAndALongTable() {
        val (ide, window) = window()
        val wide = (1..80).joinToString(",") { "c$it" } + "\n" + (1..80).joinToString(",") { "$it" } + "\n"
        val editor = open(ide, window, put("wide.csv", wide))
        assertEquals(80, editor.grid!!.table!!.columnCount)
        // The keys go to the last column that is shown; behind it stands how many are not.
        window.clickText("c1", within = "table")
        window.window.keyDown("end")
        pass(window)
        assertEquals("c60", editor.selected())
        assertTrue(window.find("table") { it.text == "and 20 more" && it.isVisible }.isNotEmpty())
        window.window.keyDown("home")
        pass(window)
        assertTrue(window.find("table") { it.text == "c1" && it.isVisible }.isNotEmpty())
        // A table without values says so, and one row alone is a row.
        open(ide, window, put("empty.csv", ""))
        assertTrue(window.shows("No values yet"))
        val one = open(ide, window, put("one.csv", "just,one\n"))
        assertEquals(1, one.grid!!.table!!.bodyCount)
        assertTrue(window.find("table") { it.text == "Column 2" }.isNotEmpty())
    }

    @Test
    fun pictures() {
        val dir = File("build/editor").apply { mkdirs() }
        val dark = Theme.dark()
        val cities = "city,country,people,area km²,founded,note\n" +
            "Wien,Austria,2028289,414.9,-500,\"Capital, on the Danube\"\n" +
            "Graz,Austria,303270,127.6,1128,\n" +
            "Linz,Austria,212538,95.99,799,\"Steel and \"\"Linzer Torte\"\"\"\n" +
            "Salzburg,Austria,157659,65.65,696,Mozart\n" +
            "Innsbruck,Austria,132499,104.9,1180,\n" +
            "München,Germany,1512491,310.7,1158,\n" +
            "Zürich,Switzerland,443037,87.88,-15,\"Two lines\nin one value\"\n" +
            "Ljubljana,Slovenia,297575,163.8,1144,\n" +
            "Bratislava,Slovakia,478040,367.6,907,\n" +
            "Praha,Czechia,1384732,496.2,870,\n"
        for (theme in listOf(Theme.light(), dark)) {
            val name = if (theme === dark) "dark" else "light"
            val (ide, window) = window(theme, scale = 2f)
            val editor = open(ide, window, put("cities.csv", cities))
            pass(window, 300)
            File(dir, "table-both-$name.png").writeBytes(window.renderPng())
            window.click("column:2")
            pass(window)
            window.click("column:2")
            pass(window)
            window.clickText("Graz", within = "tableRows")
            pass(window, 300)
            File(dir, "table-sorted-$name.png").writeBytes(window.renderPng())
            editor.grid!!.sortBy(2)
            window.click("side:Page")
            pass(window, 300)
            File(dir, "table-alone-$name.png").writeBytes(window.renderPng())
            window.dispose()
            File(root, "cities.csv").delete()
        }
        host = null
        // A phone has room for one of them.
        val (ide, window) = window(Theme.light(), scale = 3f, width = 390, height = 780)
        ide.changeSettings(ide.settings.copy(pageSide = PageSide.Page))
        open(ide, window, put("cities.csv", cities))
        pass(window, 300)
        File(dir, "table-phone.png").writeBytes(window.renderPng())
    }
}
