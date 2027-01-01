package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.Appearance
import dev.kpui.editor.model.IdeSession
import dev.kpui.editor.model.MemoryFs
import dev.kpui.editor.model.TestDisk
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The IDE shell of stage E2 in a window: the tree, the tabs, the divider and the status bar. */
class IdeTest {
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
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun project() = MemoryFs(
        "/work/kpui/build.gradle.kts" to "plugins {\n    kotlin(\"jvm\")\n}\n",
        "/work/kpui/src/main/App.kt" to "fun main() {\n    println(\"Hello\")\n}\n",
        "/work/kpui/src/main/Util.kt" to "fun twice(x: Int) = 2 * x\n",
        "/work/kpui/src/test/AppTest.kt" to "class AppTest\n",
        "/work/kpui/README.md" to "# kpui\n",
    )

    private fun open(ide: IdeView, width: Int = 1000, height: Int = 640, theme: Theme = Theme.light(), scale: Float = 1f): HeadlessWindow {
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        settle(window)
        return window
    }

    // Lets the coroutines run: listing on the UI thread, reading a file on another one.
    private fun settle(window: HeadlessWindow) {
        repeat(8) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(2)
        }
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        settle(this)
    }

    private val ctrl = Modifiers(control = true)

    private fun HeadlessWindow.rowNamed(name: String) = window.find { it.text == name }.single()

    @Test
    fun theTreeUnfoldsAndOpensFilesInTabs() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        assertTrue(window.shows("kpui"), "the header names the project")
        assertTrue(window.shows("No file open"))
        assertEquals(listOf("src", "build.gradle.kts", "README.md"), ide.tree.rows.map { it.entry.name })
        // A double click unfolds a folder and opens a file.
        window.window.click(window.rowNamed("src"))
        window.window.mouseDown(window.rowNamed("src").center.x, window.rowNamed("src").center.y, clickCount = 2)
        window.window.mouseUp(window.rowNamed("src").center.x, window.rowNamed("src").center.y, clickCount = 2)
        settle(window)
        assertTrue(window.shows("main"))
        // The keys walk the tree: down to main, Right unfolds it, Right again to App.kt, Enter opens.
        window.key(Keys.Down)
        assertEquals("/work/kpui/src/main", ide.selected)
        window.key(Keys.Right)
        window.key(Keys.Right)
        assertEquals("/work/kpui/src/main/App.kt", ide.selected)
        window.key(Keys.Enter)
        assertEquals(listOf("/work/kpui/src/main/App.kt"), ide.files.paths)
        assertTrue(window.shows("println(\"Hello\")"))
        assertTrue(window.shows("src/main/App.kt"), "the status bar shows the path in the project")
        assertTrue(window.shows("Ln 1, Col 1 · 4 lines"))
        assertFalse(window.shows("No file open"))
        // Left goes back to the parent folder.
        window.key(Keys.Left)
        assertEquals("/work/kpui/src/main", ide.selected)
    }

    @Test
    fun tabsSwitchCloseAndCycle() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/README.md")
        ide.open("/work/kpui/build.gradle.kts")
        settle(window)
        assertEquals(listOf("README.md", "build.gradle.kts"), ide.files.paths.map { it.substringAfterLast('/') })
        assertTrue(window.shows("kotlin(\"jvm\")"))
        window.click("tab:/work/kpui/README.md")
        settle(window)
        assertTrue(window.shows("# kpui"))
        assertEquals("/work/kpui/README.md", ide.selected, "the tree follows the tab in front")
        window.key(Keys.Tab, ctrl)
        assertEquals("/work/kpui/build.gradle.kts", ide.files.activePath)
        window.key("f4", ctrl)
        assertEquals(listOf("/work/kpui/README.md"), ide.files.paths)
        // The close button of a tab.
        window.click("close")
        settle(window)
        assertNull(ide.files.activePath)
        assertTrue(window.shows("No file open"))
    }

    @Test
    fun aChangedTabShowsADotAndIsSavedWhenItCloses() {
        val fs = project()
        val ide = IdeView(fs, "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/src/main/Util.kt")
        settle(window)
        val editor = ide.editorOf("/work/kpui/src/main/Util.kt")!!
        window.clickText("fun twice(x: Int) = 2 * x")
        window.window.textInput("re")
        settle(window)
        assertTrue(editor.isModified)
        assertTrue(window.window.semantics().find("Util.kt, modified") != null, "the tab says it has changes")
        window.key("f4", ctrl)
        settle(window)
        assertTrue("re" in fs.contents.getValue("/work/kpui/src/main/Util.kt"), "saved on closing: ${fs.contents}")
    }

    @Test
    fun theDividerDragsBetweenItsLimits() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        val divider = window.boundsOf("divider")
        // Right of the tool stripe, which is 36 wide.
        assertEquals(36f + 260f, divider.x, 1f)
        window.window.mouseDown(divider.center.x, 300f)
        window.window.mouseMove(divider.center.x + 60f, 300f)
        window.renderFrame()
        window.window.mouseMove(divider.center.x + 100f, 300f)
        window.window.mouseUp(divider.center.x + 100f, 300f)
        window.renderFrame()
        assertEquals(360f, ide.sidebarWidth, 1f)
        assertEquals(36f + 360f, window.boundsOf("divider").x, 1f)
        window.window.mouseDown(window.boundsOf("divider").center.x, 300f)
        window.window.mouseMove(10f, 300f)
        window.window.mouseUp(10f, 300f)
        window.renderFrame()
        assertEquals(160f, ide.sidebarWidth, "no narrower than its least width")
    }

    @Test
    fun goToFileFindsAFileByAFuzzyNameAndOpensIt() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        window.key("n", Modifiers(control = true, shift = true))
        assertTrue(ide.goToFileOpen)
        for (c in "AT") window.window.textInput(c.toString())
        settle(window)
        assertEquals("src/test/AppTest.kt", ide.fileMatches().first().file.relative)
        assertTrue(window.shows("src/test"), "the folder beside the name")
        window.key(Keys.Enter)
        assertFalse(ide.goToFileOpen)
        assertEquals("/work/kpui/src/test/AppTest.kt", ide.files.activePath)
        assertTrue(window.shows("class AppTest"))
    }

    private fun symbolProject() = MemoryFs(
        "/work/kpui/build.gradle.kts" to "plugins {\n    kotlin(\"jvm\")\n}\n",
        "/work/kpui/src/main/App.kt" to "fun main() {\n    println(\"Hello\")\n}\n",
        "/work/kpui/src/main/KeyboardModel.kt" to "package demo\n\nclass KeyboardModel {\n    var shift = false\n\n    fun down(pointer: Int) {}\n}\n\nenum class KeyKind { Char, Space }\n",
        "/work/kpui/src/main/MapCamera.kt" to "class MapCamera {\n    fun move(by: Int) {}\n}\n\nfun keyboardThemes() = 1\n",
    )

    @Test
    fun goToClassFindsAClassOfTheProjectAndPutsTheCaretOnItsName() {
        val ide = IdeView(symbolProject(), "/work/kpui")
        val window = open(ide)
        window.key("n", ctrl)
        assertTrue(ide.goToSymbolOpen)
        assertTrue(ide.symbolClassesOnly)
        assertTrue(window.shows("Type the name of a class: KM finds KeyboardModel"))
        for (c in "KM") window.window.textInput(c.toString())
        settle(window)
        assertEquals(listOf("KeyboardModel"), ide.symbolMatches().map { it.symbol.name })
        assertTrue(window.shows("src/main/KeyboardModel.kt"), "its file beside the name")
        window.key(Keys.Enter)
        assertFalse(ide.goToSymbolOpen)
        assertEquals("/work/kpui/src/main/KeyboardModel.kt", ide.files.activePath)
        assertTrue(window.shows("Ln 3, Col 7 · 10 lines"), "on the name, after 'class '")
        // Back returns to where the jump came from: no file was open.
        ide.open("/work/kpui/src/main/App.kt")
        settle(window)
        window.key("n", ctrl)
        for (c in "down") window.window.textInput(c.toString())
        settle(window)
        assertTrue(ide.symbolMatches().isEmpty(), "a function is no class")
        assertTrue(window.shows("No matching class"))
    }

    @Test
    fun goToSymbolListsFunctionsWithTheirClassAndReadsOpenFilesAsTheyAre() {
        val ide = IdeView(symbolProject(), "/work/kpui")
        val window = open(ide)
        window.key("n", Modifiers(control = true, alt = true, shift = true))
        assertTrue(ide.goToSymbolOpen)
        assertFalse(ide.symbolClassesOnly)
        for (c in "move") window.window.textInput(c.toString())
        settle(window)
        assertEquals(listOf("move"), ide.symbolMatches().map { it.symbol.name })
        assertTrue(window.shows("in MapCamera"), "the class it is declared in")
        window.clickText("in MapCamera")
        settle(window)
        assertEquals("/work/kpui/src/main/MapCamera.kt", ide.files.activePath)
        assertTrue(window.shows("Ln 2, Col 9 · 6 lines"))

        // A function typed into the open file is found before it is saved.
        val code = ide.activeEditor!!.code
        code.document.select(code.document.rope.length, code.document.rope.length)
        code.typeText("fun zoomTo(level: Int) {}\n")
        settle(window)
        ide.openGoToSymbol()
        ide.searchSymbol("zoomto")
        settle(window)
        assertEquals(listOf("zoomTo"), ide.symbolMatches().map { it.symbol.name })
        // Ctrl+N while it is open narrows the same search to classes.
        ide.searchSymbol("key")
        settle(window)
        assertEquals(listOf("KeyKind", "KeyboardModel", "keyboardThemes"), ide.symbolMatches().map { it.symbol.name }.sorted())
        window.key("n", ctrl)
        assertEquals(listOf("KeyKind", "KeyboardModel"), ide.symbolMatches().map { it.symbol.name })
        window.key(Keys.Escape)
        assertFalse(ide.goToSymbolOpen)
    }

    private fun HeadlessWindow.typed(text: String) {
        for (c in text) window.textInput(c.toString())
        settle(this)
    }

    private fun IdeView.hits(window: HeadlessWindow): List<String> = everywhereHits(window.window).map { hit ->
        when (hit) {
            is EverywhereHit.File -> "file ${hit.match.file.relative}"
            is EverywhereHit.Symbol -> (if (hit.classLike) "class " else "symbol ") + hit.match.symbol.name
            is EverywhereHit.Command -> "action ${hit.action.label}"
        }
    }

    @Test
    fun searchEverywhereFindsClassesFilesSymbolsAndActionsInOnePlace() {
        val ide = IdeView(symbolProject(), "/work/kpui")
        val window = open(ide)
        ide.openSearchEverywhere()
        settle(window)
        assertTrue(ide.everywhereOpen)
        assertEquals(SearchTab.All, ide.everywhereTab)
        for (tab in SearchTab.entries) assertTrue(window.shows(tab.title), tab.title)
        assertTrue(window.shows("Type a name. Tab goes on to classes, files, symbols and actions alone"))
        // One word finds a class, its file, a function and nothing else.
        window.typed("key")
        assertEquals(
            listOf("class KeyKind", "class KeyboardModel", "file src/main/KeyboardModel.kt", "symbol keyboardThemes"),
            ide.hits(window),
        )
        window.typed("b")
        assertEquals(listOf("class KeyboardModel", "file src/main/KeyboardModel.kt", "symbol keyboardThemes"), ide.hits(window))
        for (title in listOf("Classes", "Files", "Symbols")) assertTrue(window.shows(title), title)
        assertTrue(window.shows("src/main/MapCamera.kt"), "where keyboardThemes is")
        // Enter takes the first line: the class, with the caret on its name.
        window.key(Keys.Enter)
        assertFalse(ide.everywhereOpen)
        assertEquals("/work/kpui/src/main/KeyboardModel.kt", ide.files.activePath)
        assertTrue(window.shows("Ln 3, Col 7 · 10 lines"))
        // A command is found by its name and runs on what had the focus.
        ide.open("/work/kpui/src/main/App.kt")
        ide.open("/work/kpui/src/main/KeyboardModel.kt")
        settle(window)
        window.clickText("class KeyboardModel {")
        ide.openSearchEverywhere()
        settle(window)
        window.typed("split r")
        assertEquals(listOf("action Split right"), ide.hits(window))
        assertTrue(window.shows("Actions") && window.shows("Ctrl+\\"))
        window.key(Keys.Enter)
        assertFalse(ide.everywhereOpen)
        assertEquals(2, ide.groups.size, "the editor is split")
    }

    @Test
    fun searchEverywhereHasATabForEachKindAndListsRecentFilesFirst() {
        val ide = IdeView(symbolProject(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/src/main/MapCamera.kt")
        ide.open("/work/kpui/src/main/App.kt")
        settle(window)
        ide.openSearchEverywhere()
        settle(window)
        // Nothing typed: the files opened lately, without the one in front.
        assertTrue(window.shows("Recent files"))
        assertEquals(listOf("file src/main/MapCamera.kt"), ide.hits(window))
        window.typed("m")
        assertTrue(ide.hits(window).size > 3)
        // Tab goes on to Classes, Files, Symbols and Actions; Shift+Tab goes back.
        window.key(Keys.Tab)
        assertEquals(SearchTab.Classes, ide.everywhereTab)
        assertEquals(listOf("class MapCamera", "class KeyboardModel"), ide.hits(window))
        window.key(Keys.Tab)
        assertEquals(SearchTab.Files, ide.everywhereTab)
        assertTrue(ide.hits(window).all { it.startsWith("file ") })
        assertEquals("file src/main/MapCamera.kt", ide.hits(window).first())
        window.key(Keys.Tab)
        assertEquals(SearchTab.Symbols, ide.everywhereTab)
        assertTrue("symbol move" in ide.hits(window) && "symbol main" in ide.hits(window))
        window.key(Keys.Tab)
        assertEquals(SearchTab.Actions, ide.everywhereTab)
        assertTrue(ide.hits(window).all { it.startsWith("action ") })
        window.key(Keys.Tab, Modifiers(shift = true))
        assertEquals(SearchTab.Symbols, ide.everywhereTab)
        // A click on a title shows that tab, and the field keeps the keys.
        window.click("tab:Files")
        settle(window)
        assertEquals(SearchTab.Files, ide.everywhereTab)
        window.typed("a")
        assertEquals("file src/main/MapCamera.kt", ide.hits(window).first(), "typing went on in the field")
        // The arrows move through the lines, Enter opens the one they are on.
        val second = ide.hits(window)[1].removePrefix("file ")
        window.key(Keys.Down)
        window.key(Keys.Down)
        window.key(Keys.Enter)
        assertFalse(ide.everywhereOpen)
        assertEquals("/work/kpui/$second", ide.files.activePath)
        // Asked for again while it is open, as a second double Shift does, it goes on a tab.
        ide.openSearchEverywhere()
        ide.openSearchEverywhere()
        settle(window)
        assertEquals(SearchTab.Classes, ide.everywhereTab)
        window.key(Keys.Escape)
        assertFalse(ide.everywhereOpen)
    }

    @Test
    fun searchEverywhereOpensFromThePaletteAndTheHintOfAnEmptyEditor() {
        val ide = IdeView(symbolProject(), "/work/kpui")
        val window = open(ide)
        assertTrue(window.shows("Search everywhere"))
        assertFalse(window.shows("Double Shift"), "no program listens for it here")
        window.click("hint:SearchEverywhere")
        settle(window)
        assertTrue(ide.everywhereOpen)
        window.key(Keys.Escape)
        window.key("a", Modifiers(control = true, shift = true))
        window.typed("search ev")
        window.key(Keys.Enter)
        assertTrue(ide.everywhereOpen)
        assertFalse(ide.paletteOpen)
        // Another search takes its place.
        window.key("n", Modifiers(control = true, shift = true))
        assertTrue(ide.goToFileOpen)
        assertFalse(ide.everywhereOpen)
    }

    @Test
    fun theCommandPaletteOffersGoToClassAndGoToSymbol() {
        val ide = IdeView(symbolProject(), "/work/kpui")
        val window = open(ide)
        window.key("a", Modifiers(control = true, shift = true))
        for (c in "go to class") window.window.textInput(c.toString())
        settle(window)
        assertTrue(window.shows("Go to class"))
        assertTrue(window.shows("Ctrl+N"))
        window.key(Keys.Enter)
        assertTrue(ide.goToSymbolOpen)
        assertTrue(ide.symbolClassesOnly)
        assertFalse(ide.paletteOpen)
    }

    @Test
    fun theCommandPaletteListsTheIdesCommandsWithTheirKeys() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        window.key("a", Modifiers(control = true, shift = true))
        assertTrue(ide.paletteOpen)
        for (c in "go to file") window.window.textInput(c.toString())
        settle(window)
        assertTrue(window.shows("Go to file"))
        assertTrue(window.shows("Ctrl+Shift+N"))
        window.key(Keys.Escape)
        window.key("a", Modifiers(control = true, shift = true))
        for (c in "split") window.window.textInput(c.toString())
        settle(window)
        assertTrue(window.shows("Split right"))
        window.key(Keys.Escape)
        assertFalse(ide.paletteOpen)
    }

    @Test
    fun recentFilesGoToLineBackForwardAndTheLastEdit() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        val app = "/work/kpui/src/main/App.kt"
        val readme = "/work/kpui/README.md"
        val util = "/work/kpui/src/main/Util.kt"
        ide.open(app)
        ide.open(readme)
        settle(window)
        // Ctrl+E lists the file before first, so Enter goes back to it.
        window.key("e", ctrl)
        assertTrue(ide.recentOpen)
        assertTrue(window.shows("App.kt"))
        assertFalse(window.shows("README.md") && ide.recentMatches().any { it.file.path == readme }, "not the file in front")
        window.key(Keys.Enter)
        assertFalse(ide.recentOpen)
        assertEquals(app, ide.files.activePath)
        // Ctrl+G takes a line and a column, from 1.
        window.key("g", ctrl)
        assertTrue(ide.goToLineOpen)
        // The field opens with the caret's place in it, selected: typing replaces it.
        for (c in "2:5") window.window.textInput(c.toString())
        window.key(Keys.Enter)
        assertFalse(ide.goToLineOpen)
        val code = ide.editorOf(app)!!.code
        assertEquals(17, code.document.primary.head, "line 2, column 5")
        // Back goes to where the caret was before the jump, then to the file before; Forward returns.
        window.key(Keys.Left, Modifiers(control = true, alt = true))
        assertEquals(0, code.document.primary.head)
        window.key(Keys.Left, Modifiers(control = true, alt = true))
        assertEquals(readme, ide.files.activePath)
        window.key(Keys.Right, Modifiers(control = true, alt = true))
        window.key(Keys.Right, Modifiers(control = true, alt = true))
        assertEquals(app, ide.files.activePath)
        assertEquals(17, code.document.primary.head)
        // Ctrl+Shift+Backspace goes to the last change, in another file too.
        ide.open(util)
        settle(window)
        window.clickText("fun twice(x: Int) = 2 * x")
        window.window.textInput("q")
        settle(window)
        val changed = ide.editorOf(util)!!.code.document.primary.head
        ide.open(readme)
        settle(window)
        window.key(Keys.Backspace, Modifiers(control = true, shift = true))
        assertEquals(util, ide.files.activePath)
        assertEquals(changed, ide.editorOf(util)!!.code.document.primary.head)
        // The palette offers all of them.
        window.key("a", Modifiers(control = true, shift = true))
        for (c in "back") window.window.textInput(c.toString())
        settle(window)
        assertTrue(window.shows("Back"))
        assertTrue(window.shows("Ctrl+Alt+←"))
    }

    // Frames, and real time for what runs on other threads, while the clock stands: what waits
    // for time does not happen.
    private fun still(window: HeadlessWindow, until: () -> Boolean = { true }) {
        val end = System.nanoTime() + 5_000_000_000L
        var frames = 0
        do {
            window.renderFrame()
            Thread.sleep(2)
        } while ((frames++ < 6 || !until()) && System.nanoTime() < end)
        window.renderFrame()
    }

    @Test
    fun findInFilesLooksAtOnceWhenItIsAskedForAndWaitsOnlyWhileTyping() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/src/main/App.kt")
        settle(window)
        window.clickText("fun main() {")
        window.key(Keys.Home)
        // Asked for with the word at the caret: the matches come without a wait.
        val asked = clock.nowMillis
        window.window.keyDown("f", Modifiers(control = true, shift = true))
        still(window) { !ide.finding }
        assertEquals(asked, clock.nowMillis)
        assertEquals("fun", ide.findQuery.text)
        assertEquals(listOf("src/main/App.kt", "src/main/Util.kt"), ide.findResult!!.files.map { it.file.relative })
        // A letter typed may be the first of a word: it is looked for once the typing rests.
        window.window.textInput("x")
        still(window)
        assertEquals("x", ide.findQuery.text)
        assertTrue(ide.finding)
        assertEquals(2, ide.findResult!!.files.size, "still the matches of before")
        clock.advance(100)
        still(window) { !ide.finding }
        assertEquals(listOf("src/main/Util.kt"), ide.findResult!!.files.map { it.file.relative })
        // Enter says that the word is whole: looked for now.
        window.window.textInput("q")
        still(window)
        assertTrue(ide.finding)
        val entered = clock.nowMillis
        window.window.keyDown(Keys.Enter)
        still(window) { !ide.finding }
        assertEquals(entered, clock.nowMillis)
        assertEquals("xq", ide.findQuery.text)
        assertEquals(0, ide.findResult!!.count)
        assertTrue(window.shows("Nothing found"))
        // A switch of the search is asked for, not typed.
        ide.findInFiles(ide.findQuery.copy(text = "TWICE", matchCase = true))
        still(window) { !ide.finding }
        assertEquals(entered, clock.nowMillis)
        assertEquals(0, ide.findResult!!.count)
        ide.findInFiles(ide.findQuery.copy(matchCase = false))
        still(window) { !ide.finding }
        assertEquals(1, ide.findResult!!.count)
    }

    @Test
    fun theFilesOfTheProjectAreListedBeforeTheFirstSearchAsksForThem() {
        val fs = project()
        val ide = IdeView(fs, "/work/kpui")
        val window = open(ide)
        assertTrue(ide.index.files.isEmpty(), "not while the project opens")
        repeat(6) { settle(window) }
        assertEquals(
            listOf("README.md", "build.gradle.kts", "src/main/App.kt", "src/main/Util.kt", "src/test/AppTest.kt"),
            ide.index.files.map { it.relative }.sorted(),
        )
        val listed = fs.listings
        ide.findInFiles(dev.kpui.editor.model.SearchQuery("twice"))
        still(window) { !ide.finding }
        assertEquals(listOf("src/main/Util.kt"), ide.findResult!!.files.map { it.file.relative })
        assertEquals(listed, fs.listings, "the search had the list already")
        // A file that comes later, in a folder the tree shows, is found as well: the list is
        // made anew, again before the next search asks.
        fs.contents["/work/kpui/More.kt"] = "fun thrice(x: Int) = twice(x) + x\n"
        fs.changed("/work/kpui/More.kt")
        repeat(7) { settle(window) }
        assertTrue("More.kt" in ide.index.files.map { it.relative })
        val again = fs.listings
        ide.findInFiles(dev.kpui.editor.model.SearchQuery("thrice"))
        still(window) { !ide.finding }
        assertEquals(listOf("More.kt"), ide.findResult!!.files.map { it.file.relative })
        assertEquals(again, fs.listings)
    }

    @Test
    fun findInFilesListsTheMatchesAndOpensOne() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/src/main/App.kt")
        settle(window)
        window.clickText("fun main() {")
        window.key(Keys.Home)
        // Ctrl+Shift+F takes the word at the caret.
        window.key("f", Modifiers(control = true, shift = true))
        assertEquals(BottomTool.Find, ide.bottomTool)
        assertEquals("fun", ide.findQuery.text)
        // Typing in its field looks for something else: the word is selected.
        for (c in "funcs") {
            window.window.textInput("$c")
            settle(window)
        }
        repeat(4) { settle(window) }
        assertEquals("funcs", ide.findQuery.text)
        assertTrue(window.shows("Nothing found"))
        // Asked for from its field it takes the word again and selects it again.
        window.key("f", Modifiers(control = true, shift = true))
        settle(window)
        window.window.textInput("f")
        settle(window)
        assertEquals("f", ide.findQuery.text)
        window.window.textInput("un")
        repeat(4) { settle(window) }
        assertEquals("fun", ide.findQuery.text)
        assertEquals(listOf("src/main/App.kt", "src/main/Util.kt"), ide.findResult!!.files.map { it.file.relative })
        assertTrue(window.shows("2 matches in 2 files"))
        assertTrue(window.shows("twice(x: Int) = 2 * x"), "the line of a match")
        // Down goes from the field into the matches; the field had kept Backspace above.
        window.key(Keys.Down)
        assertEquals("findResults", window.window.focused?.key)
        // A match opens its file with the match selected.
        window.clickText("fun twice(x: Int) = 2 * x")
        window.key(Keys.Enter)
        assertEquals("/work/kpui/src/main/Util.kt", ide.files.activePath)
        val doc = ide.editorOf("/work/kpui/src/main/Util.kt")!!.code.document
        assertEquals("fun", doc.textOf(doc.primary))
        // The focus went with it into the code, as in IntelliJ: typing replaces the match,
        // and Ctrl+Alt+Left is Back, where the list's Left would fold its row.
        settle(window)
        val code = ide.editorOf("/work/kpui/src/main/Util.kt")!!.code
        assertTrue(code.focus.isFocused, "Enter on a match puts the focus into its file")
        window.key(Keys.Left, Modifiers(control = true, alt = true))
        settle(window)
        assertEquals("/work/kpui/src/main/App.kt", ide.files.activePath, "Back returns from it")
        assertTrue(ide.editorOf("/work/kpui/src/main/App.kt")!!.code.focus.isFocused, "the focus went back with it")
        // Asked for again, Find in Files has the focus in its field again, from the code.
        window.key("f", Modifiers(control = true, shift = true))
        settle(window)
        window.window.textInput("c")
        repeat(4) { settle(window) }
        assertEquals("c", ide.findQuery.text, "typed into the field in place of the word, not into the code")
    }

    @Test
    fun replaceInFilesChangesOpenFilesInTheirEditorsAndOthersOnDisk() {
        val fs = project()
        val ide = IdeView(fs, "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/src/main/App.kt")
        settle(window)
        window.clickText("fun main() {")
        window.key(Keys.Home)
        window.key("r", Modifiers(control = true, shift = true))
        assertTrue(ide.replacing)
        assertEquals("fun", ide.findQuery.text)
        repeat(4) { settle(window) }
        window.click("replaceInFiles")
        for (c in "func") window.window.textInput(c.toString())
        settle(window)
        assertEquals("func", ide.replaceWith)
        assertTrue(window.shows("→ func"), "the list shows what each match becomes")
        window.click("replaceAll")
        repeat(6) { settle(window) }
        assertTrue(window.shows("Replaced 2 matches in 2 files"))
        // It looks again: "fun" is still in "func".
        assertEquals(2, ide.findResult!!.count)
        // The open file changed in its editor, unsaved, and undo takes it back; the other on disk.
        val doc = ide.editorOf("/work/kpui/src/main/App.kt")!!.code.document
        assertEquals("func main() {\n    println(\"Hello\")\n}\n", doc.rope.toString())
        assertEquals("fun main() {\n    println(\"Hello\")\n}\n", fs.contents["/work/kpui/src/main/App.kt"])
        assertEquals("func twice(x: Int) = 2 * x\n", fs.contents["/work/kpui/src/main/Util.kt"])
        doc.undo()
        assertEquals("fun main() {\n    println(\"Hello\")\n}\n", doc.rope.toString())
    }

    @Test
    fun thePaletteRunsTheLineCommandsOnTheFileInFront() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/src/main/Util.kt")
        settle(window)
        window.clickText("fun twice(x: Int) = 2 * x")
        window.key("a", Modifiers(control = true, shift = true))
        for (c in "duplicate") window.window.textInput(c.toString())
        settle(window)
        assertTrue(window.shows("Duplicate line or selection"))
        assertTrue(window.shows("Ctrl+D"))
        window.key(Keys.Enter)
        settle(window)
        val text = ide.editorOf("/work/kpui/src/main/Util.kt")!!.code.document.rope.toString()
        assertEquals(2, Regex("fun twice").findAll(text).count(), text)
    }

    @Test
    fun theProjectToolHidesAndTheFontGrowsInEveryFile() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/README.md")
        settle(window)
        window.key("1", Modifiers(alt = true))
        assertFalse(ide.projectToolOpen)
        assertFalse(window.shows("build.gradle.kts"), "the tree is gone")
        window.click("Project (Alt+1)")
        settle(window)
        assertTrue(ide.projectToolOpen)
        // Alt+Shift+Period, as in IntelliJ: Ctrl+Plus folds.
        window.key(".", Modifiers(alt = true, shift = true))
        window.key(".", Modifiers(alt = true, shift = true))
        assertEquals(15f, ide.editorOf("/work/kpui/README.md")!!.code.fontSize)
        ide.open("/work/kpui/build.gradle.kts")
        settle(window)
        assertEquals(15f, ide.editorOf("/work/kpui/build.gradle.kts")!!.code.fontSize, "a file opened later too")
    }

    @Test
    fun theToolStripeShowsSignsNotLetters() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        val scene = window.renderFrame()
        val signs = scene.ops.filterIsInstance<DrawOp.Vector>()
        for (name in listOf("Project (Alt+1)", "Problems (Alt+6)", "Settings (Ctrl+Alt+S)")) {
            val button = window.boundsOf(name)
            assertTrue(button.x < 36f, "$name is in the stripe")
            assertTrue(window.find { it.text != null && !it.bounds.intersect(button).isEmpty }.isEmpty(), "$name shows no letter")
            assertEquals(1, signs.count { button.contains(Point(it.x + 1f, it.y + 1f)) }, "$name has one sign")
            assertTrue(window.window.semantics().find(name) != null, "$name is still what a screen reader hears")
        }
        // No two tools share a sign.
        val inStripe = signs.filter { it.x < 36f && it.y > 40f }
        assertEquals(inStripe.size, inStripe.map { it.path }.toSet().size)
    }

    @Test
    fun lineNumbersAndCommentsCanBeRead() {
        fun luminance(color: Color): Double {
            fun part(c: Int) = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
            return 0.2126 * part(color.red) + 0.7152 * part(color.green) + 0.0722 * part(color.blue)
        }
        fun contrast(a: Color, b: Color): Double {
            val (dark, light) = listOf(luminance(a), luminance(b)).sorted()
            return (light + 0.05) / (dark + 0.05)
        }
        for (theme in listOf(Theme.light(), Theme.dark())) {
            val colors = CodeColors.forTheme(theme)
            val page = theme.palette.window
            // The line the caret is on has a wash over the page.
            val wash = colors.currentLine
            val line = page.mix(wash.withAlpha(1f), wash.alpha / 255f)
            val name = if (theme.isDark) "dark" else "light"
            for ((what, color) in listOf("line numbers" to colors.gutter, "comments" to colors.comment)) {
                assertTrue(contrast(color, page) >= 4.5, "$what on the page, $name: ${contrast(color, page)}")
                assertTrue(contrast(color, line) >= 4.5, "$what on the caret's line, $name: ${contrast(color, line)}")
                assertTrue(contrast(color, theme.palette.surface) >= 4.5, "$what on a popup, $name")
            }
            // The numbers stay quieter than the code beside them.
            assertTrue(contrast(colors.gutter, page) < contrast(colors.comment, page))
        }
    }

    @Test
    fun theSettingsChangeTheLookAndTheTabSize() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/README.md")
        settle(window)
        window.click("Settings (Ctrl+Alt+S)")
        settle(window)
        assertTrue(ide.settingsOpen)
        window.clickText("Dark")
        settle(window)
        assertEquals(Appearance.Dark, ide.settings.appearance)
        window.click("Tab size more")
        settle(window)
        assertEquals(5, ide.editorOf("/work/kpui/README.md")!!.code.tabSize)
        assertTrue(window.shows("5 spaces"))
        window.clickText("Done")
        settle(window)
        assertFalse(ide.settingsOpen)
    }

    @Test
    fun theChosenLookIsThatOfASystemThatHasIt() {
        // On a phone nothing around the view knows of the choice.
        fun picture(width: Int, height: Int, around: Theme, look: Appearance): ByteArray {
            val ide = IdeView(project(), "/work/kpui")
            ide.changeSettings(ide.settings.copy(appearance = look))
            val window = open(ide, width, height, around)
            ide.open("/work/kpui/README.md")
            settle(window)
            return window.renderPng().also { window.dispose() }
        }
        for ((width, height) in listOf(1000 to 640, 360 to 780)) {
            val dark = picture(width, height, Theme.dark(), Appearance.System)
            val light = picture(width, height, Theme.light(), Appearance.System)
            assertFalse(dark.contentEquals(light))
            assertTrue(picture(width, height, Theme.light(), Appearance.Dark).contentEquals(dark), "dark at $width")
            assertTrue(picture(width, height, Theme.dark(), Appearance.Light).contentEquals(light), "light at $width")
        }
    }

    @Test
    fun theEditorSplitsIntoTwoGroupsAndBack() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/README.md")
        ide.open("/work/kpui/build.gradle.kts")
        settle(window)
        window.key("\\", ctrl)
        assertEquals(2, ide.groups.size)
        assertEquals(listOf("/work/kpui/README.md"), ide.groups[0].paths)
        assertEquals(listOf("/work/kpui/build.gradle.kts"), ide.groups[1].paths)
        assertTrue(window.shows("# kpui") && window.shows("kotlin(\"jvm\")"), "both files show")
        // A file opens in the group that was pressed last.
        window.window.mouseDown(window.boundsOf("group0").center.x, window.boundsOf("group0").center.y)
        window.window.mouseUp(window.boundsOf("group0").center.x, window.boundsOf("group0").center.y)
        settle(window)
        assertEquals(0, ide.activeGroup)
        ide.open("/work/kpui/src/main/Util.kt")
        assertEquals(listOf("/work/kpui/README.md", "/work/kpui/src/main/Util.kt"), ide.groups[0].paths)
        // Opening a file of the other group goes there.
        ide.open("/work/kpui/build.gradle.kts")
        assertEquals(1, ide.activeGroup)
        ide.unsplit()
        settle(window)
        assertEquals(1, ide.groups.size)
        assertEquals("/work/kpui/build.gradle.kts", ide.files.activePath)
    }

    @Test
    fun aFileAddedOnDiskShowsInTheTree() {
        val fs = project()
        val ide = IdeView(fs, "/work/kpui")
        val window = open(ide)
        fs.contents["/work/kpui/LICENSE"] = ""
        fs.changed("/work/kpui/LICENSE")
        settle(window)
        assertTrue(window.shows("LICENSE"))
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("ide-light" to Theme.light(), "ide-dark" to Theme.dark(), "ide-split" to Theme.light(), "ide-go-to-file" to Theme.dark(), "ide-go-to-symbol" to Theme.light(), "ide-go-to-class" to Theme.dark(), "ide-recent-files" to Theme.light(), "ide-go-to-line" to Theme.dark(), "ide-find-in-files" to Theme.dark(), "ide-replace-in-files" to Theme.light(), "ide-search-everywhere" to Theme.light(), "ide-search-everywhere-dark" to Theme.dark(), "ide-search-everywhere-actions" to Theme.light())) {
            val ide = IdeView(if (name.startsWith("ide-go-to-symbol") || name == "ide-go-to-class" || name.startsWith("ide-search")) symbolProject() else project(), "/work/kpui")
            val window = open(ide, 1100, 700, theme, scale = 2f)
            ide.toggle("/work/kpui/src")
            settle(window)
            ide.toggle("/work/kpui/src/main")
            settle(window)
            ide.open("/work/kpui/build.gradle.kts")
            ide.open("/work/kpui/src/main/App.kt")
            ide.select("/work/kpui/src/main/App.kt")
            settle(window)
            if (name == "ide-split") {
                ide.splitRight()
                settle(window)
            }
            if (name == "ide-go-to-file") {
                ide.openGoToFile()
                settle(window)
                ide.searchFile("apt")
                settle(window)
            }
            if (name.startsWith("ide-search-everywhere")) {
                ide.openSearchEverywhere(if (name.endsWith("actions")) SearchTab.Actions else SearchTab.All)
                settle(window)
                window.typed(if (name.endsWith("actions")) "go" else "ke")
            }
            if (name == "ide-go-to-symbol" || name == "ide-go-to-class") {
                ide.openGoToSymbol(classes = name == "ide-go-to-class")
                settle(window)
                ide.searchSymbol(if (name == "ide-go-to-class") "k" else "mo")
                settle(window)
            }
            if (name == "ide-recent-files") {
                ide.open("/work/kpui/README.md")
                ide.open("/work/kpui/src/main/App.kt")
                ide.openRecent()
                settle(window)
            }
            if (name == "ide-find-in-files") {
                ide.findInFiles(dev.kpui.editor.model.SearchQuery("main"))
                ide.bottomTool = BottomTool.Find
                repeat(4) { settle(window) }
            }
            if (name == "ide-replace-in-files") {
                ide.openReplaceInFiles()
                ide.findInFiles(dev.kpui.editor.model.SearchQuery("fun"))
                ide.replaceWith = "private fun"
                repeat(4) { settle(window) }
            }
            if (name == "ide-go-to-line") {
                ide.openGoToLine()
                settle(window)
            }
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        assertTrue(File(out, "ide-dark.png").length() > 0)
    }

    // A phone: the size of a Galaxy S24's screen in logical pixels, and its fingers.
    private var time = 0L

    private fun HeadlessWindow.after(millis: Long) {
        repeat((millis / 16).toInt().coerceAtLeast(1)) {
            time += 16
            advance(16)
            renderFrame()
            Thread.sleep(1)
        }
    }

    private fun HeadlessWindow.tap(point: Point) {
        window.touchDown(0, point.x, point.y, time)
        after(50)
        window.touchUp(0, point.x, point.y, time)
        after(400)
    }

    private fun HeadlessWindow.tap(key: Any) = tap(boundsOf(key).center)

    private fun HeadlessWindow.tapText(text: String) = tap(window.find { it.text == text }.first().bounds.center)

    private fun phone(ide: IdeView, theme: Theme = Theme.light(), scale: Float = 1f): HeadlessWindow {
        val window = open(ide, 412, 892, theme, scale)
        window.after(100)
        return window
    }

    @Test
    fun onAPhoneOneFileFillsTheScreenAndTheProjectIsInADrawer() {
        val ide = IdeView(project(), "/work/kpui")
        val window = phone(ide)
        assertTrue(window.find { it.id?.key == "Project" }.isNotEmpty(), "a bar instead of the IDE's stripes")
        assertTrue(window.find { it.id?.key == "Project (Alt+1)" }.isEmpty(), "no tool windows")
        assertTrue(window.shows("No file open"))
        // The bar's button opens the project; one tap unfolds a folder and opens a file.
        window.tap("Project")
        assertTrue(ide.drawerOpen)
        assertEquals(0f, window.boundsOf("projectDrawer").x)
        window.tapText("src")
        window.tapText("main")
        window.tapText("App.kt")
        assertFalse(ide.drawerOpen, "opening a file closes the drawer")
        assertEquals("/work/kpui/src/main/App.kt", ide.files.activePath)
        assertTrue(window.shows("App.kt"), "the bar names the file")
        assertTrue(window.find { it.id?.key == "tab:/work/kpui/src/main/App.kt" }.isEmpty(), "no tabs on a phone")
        assertFalse(window.shows("UTF-8"), "no status bar")
        // A swipe from the left edge opens the drawer again; a drag to the left closes it.
        window.window.touchDown(0, 4f, 400f, time)
        window.after(16)
        window.window.touchMove(0, 40f, 402f, time)
        window.after(16)
        window.window.touchMove(0, 120f, 404f, time)
        window.after(16)
        window.window.touchUp(0, 120f, 404f, time)
        window.after(400)
        assertTrue(ide.drawerOpen)
        val drawer = window.boundsOf("projectDrawer")
        window.window.touchDown(0, drawer.right - 20f, 600f, time)
        window.after(16)
        window.window.touchMove(0, drawer.right - 80f, 600f, time)
        window.after(16)
        window.window.touchMove(0, drawer.right - 200f, 600f, time)
        window.after(16)
        window.window.touchUp(0, drawer.right - 200f, 600f, time)
        window.after(400)
        assertFalse(ide.drawerOpen)
    }

    @Test
    fun onAPhoneALongPressRenamesAndDeletesFiles() {
        val out = File("build/editor").apply { mkdirs() }
        val disk = TestDisk("/work/kpui/README.md" to "# kpui\n", "/work/kpui/src/App.kt" to "fun main() {}\n")
        val ide = IdeView(disk, "/work/kpui")
        val window = phone(ide, scale = 2f)
        window.tap("Project")
        fun hold(text: String) {
            val at = window.find { it.text == text }.first().bounds.center
            window.window.touchDown(0, at.x, at.y, time)
            window.after(800)
            window.window.touchUp(0, at.x, at.y, time)
            window.after(400)
        }
        hold("README.md")
        assertEquals(null, ide.files.activePath, "held, not tapped")
        assertTrue(ide.drawerOpen, "the tree stays")
        assertTrue(window.shows("Rename…") && window.shows("Delete…"))
        window.screenshot(File(out, "ide-phone-tree-menu.png"))
        window.tapText("Rename…")
        assertEquals(IdeView.FilePrompt.Rename, ide.filePrompt)
        window.screenshot(File(out, "ide-phone-rename.png"))
        window.window.textInput("Notes.md")
        window.window.keyDown(Keys.Enter)
        window.after(400)
        assertEquals(setOf("/work/kpui/Notes.md", "/work/kpui/src/App.kt"), disk.contents.keys.toSet())
        hold("Notes.md")
        window.tapText("Delete…")
        window.screenshot(File(out, "ide-phone-delete.png"))
        window.tap("deleteConfirm")
        window.after(400)
        assertEquals(listOf("/work/kpui/Notes.md"), disk.deleted)
        assertFalse(window.shows("Notes.md"))
    }

    @Test
    fun onAPhoneTheOpenFilesSwitchInASheet() {
        val ide = IdeView(project(), "/work/kpui")
        val window = phone(ide)
        ide.open("/work/kpui/build.gradle.kts")
        ide.open("/work/kpui/README.md")
        ide.open("/work/kpui/src/main/App.kt")
        window.after(100)
        window.tap("switch")
        assertTrue(ide.switcherOpen)
        assertTrue(window.shows("build.gradle.kts") && window.shows("README.md"))
        assertTrue(window.shows("src/main"), "a file's folder is shown under its name")
        // Its cross closes a file and leaves the sheet open; a tap on another brings it to the front.
        window.tap("close:/work/kpui/README.md")
        assertEquals(listOf("/work/kpui/build.gradle.kts", "/work/kpui/src/main/App.kt"), ide.files.paths)
        assertTrue(ide.switcherOpen)
        window.tap("open:/work/kpui/build.gradle.kts")
        assertFalse(ide.switcherOpen)
        assertEquals("/work/kpui/build.gradle.kts", ide.files.activePath)
    }

    @Test
    fun onAPhoneTheSettingsAreASheetAndThePaletteHasNoSplits() {
        val ide = IdeView(project(), "/work/kpui")
        val window = phone(ide)
        ide.open("/work/kpui/src/main/App.kt")
        window.after(100)
        window.tap("Project")
        window.tapText("Settings")
        assertTrue(ide.settingsOpen)
        assertFalse(ide.drawerOpen)
        val sheet = window.boundsOf("settings")
        assertEquals(412f, sheet.width, "a sheet as wide as the phone")
        assertEquals(892f, sheet.bottom, 1f)
        window.tap("Font size more")
        assertEquals(14f, ide.settings.fontSize)
        window.window.keyDown(Keys.Escape)
        window.after(400)
        assertFalse(ide.settingsOpen)
        // The command palette fills the phone and offers no split, which a phone does not have.
        window.tap("Commands")
        assertTrue(ide.paletteOpen)
        assertTrue(window.shows("Go to file"))
        assertFalse(window.shows("Split right"))
        val box = window.find { it.id?.key == "box" }.single().bounds
        assertEquals(892f - 16f, box.height, 1f, "the palette fills the phone: $box")
    }

    @Test
    fun theOpenFilesAndTheirCaretsComeBackAfterARestartAndChangesAreSaved() {
        val fs = project()
        val ide = IdeView(fs, "/work/kpui")
        val window = phone(ide)
        ide.open("/work/kpui/src/main/App.kt")
        ide.open("/work/kpui/README.md")
        ide.open("/work/kpui/src/main/Util.kt")
        window.after(100)
        ide.editorOf("/work/kpui/src/main/App.kt")!!.code.document.setCaret(20)
        ide.activate(0)
        val editor = ide.editorOf("/work/kpui/src/main/Util.kt")!!
        editor.code.document.setCaret(0)
        editor.code.document.type("// ")
        window.after(100)
        // What the Android editor does when it goes to the background.
        ide.saveBeforeLeaving()
        window.after(100)
        assertEquals("// fun twice(x: Int) = 2 * x\n", fs.contents.getValue("/work/kpui/src/main/Util.kt"))
        val session = ide.session()
        val histories = IdeSession.decodeHistories(IdeSession.encodeHistories(ide.histories()))
        assertEquals(setOf("/work/kpui/src/main/Util.kt"), histories.keys)
        assertEquals(listOf("/work/kpui/src/main/App.kt", "/work/kpui/README.md", "/work/kpui/src/main/Util.kt"), session.files)
        assertEquals("/work/kpui/src/main/App.kt", session.front)
        assertEquals(IdeSession.Caret(1, 7), session.carets["/work/kpui/src/main/App.kt"])
        window.dispose()
        host = null
        // The process was killed: a new view opens them again.
        val again = IdeView(fs, "/work/kpui")
        val window2 = phone(again)
        again.restore(IdeSession.decode(session.encode())!!, histories)
        window2.after(200)
        // Undo goes on where it stopped, though the process was gone.
        val util = again.editorOf("/work/kpui/src/main/Util.kt")!!.code.document
        assertTrue(util.canUndo)
        util.undo()
        assertEquals("fun twice(x: Int) = 2 * x\n", util.rope.toString())
        assertEquals(session.files, again.files.paths)
        assertEquals("/work/kpui/src/main/App.kt", again.files.activePath)
        assertEquals(20, again.editorOf("/work/kpui/src/main/App.kt")!!.code.document.primary.head)
        assertTrue(window2.shows("App.kt"))
    }

    @Test
    fun underAStatusBarTheCodeStartsRightBelowTheBar() {
        // On a phone the IDE's surface keeps clear of the status bar; the editor inside must not do it again.
        SystemAppearance.safeArea = Edges(40f, 0f, 30f, 0f)
        try {
            val ide = IdeView(project(), "/work/kpui")
            val window = phone(ide)
            ide.open("/work/kpui/src/main/App.kt")
            window.after(100)
            val bar = window.boundsOf("Project")
            assertEquals(40f + 4f, bar.y, "the bar sits below the status bar")
            val code = window.boundsOf("code")
            assertTrue(code.y < bar.bottom + 8f, "the code follows the bar: $code under $bar")
        } finally {
            SystemAppearance.safeArea = Edges.Zero
        }
    }

    @Test
    fun phonePictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf(
            "phone-light" to Theme.light(), "phone-dark" to Theme.dark(), "phone-drawer" to Theme.light(),
            "phone-switcher" to Theme.dark(), "phone-go-to-file" to Theme.light(),
        )) {
            val ide = IdeView(project(), "/work/kpui")
            val window = phone(ide, theme, scale = 2f)
            ide.toggle("/work/kpui/src")
            window.after(50)
            ide.toggle("/work/kpui/src/main")
            window.after(50)
            ide.open("/work/kpui/build.gradle.kts")
            ide.open("/work/kpui/src/main/App.kt")
            window.after(100)
            when (name) {
                "phone-drawer" -> window.tap("Project")
                "phone-switcher" -> window.tap("switch")
                "phone-go-to-file" -> {
                    window.tap("Go to file")
                    ide.searchFile("apt")
                    window.after(100)
                }
            }
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        assertTrue(File(out, "phone-dark.png").length() > 0)
    }
}
