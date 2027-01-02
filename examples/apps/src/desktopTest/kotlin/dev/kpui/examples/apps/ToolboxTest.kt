package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.toolbox.ToolboxApp
import dev.kpui.examples.apps.toolbox.ToolboxApps
import dev.kpui.examples.apps.toolbox.ToolboxGroup
import dev.kpui.examples.apps.toolbox.ToolboxHost
import dev.kpui.examples.apps.toolbox.ToolboxModel
import dev.kpui.examples.apps.toolbox.ToolboxView
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The toolbox: every example app on one page, found by typing, started with a click. */
class ToolboxTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    /** The ids of the apps the toolbox asked its host to open, oldest first. */
    private val started = ArrayList<String>()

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

    /** A host that opens one window per app, as the desktop does. */
    private fun model(): ToolboxModel {
        lateinit var model: ToolboxModel
        model = ToolboxModel({ app ->
            started += app.id
            if (!model.isRunning(app)) model.opened(app.id)
        })
        return model
    }

    private fun window(model: ToolboxModel, width: Int = 780, height: Int = 680): HeadlessWindow =
        HeadlessWindow(width, height, clock = VirtualClock()) { ToolboxView(model, themes = kpuiThemes(ThemeMode.Light)) }.also {
            host = it
            it.renderPng()
        }

    @Test
    fun everyAppHasItsOwnIdAndIsShown() {
        val ids = ToolboxApps.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        val model = model()
        val window = window(model, height = 1400)
        for (app in ToolboxApps.all) assertTrue(window.shows(app.name), app.name)
        assertTrue(window.shows("Apps"))
        assertTrue(window.shows("Tools"))
        assertTrue(window.shows("${ToolboxApps.all.size} apps and tools"))
    }

    @Test
    fun aLineAboutAnAppThatDoesNotFitEndsInAnEllipsis() {
        val app = ToolboxApps.all.first()
        fun drawn(about: String): List<Byte> {
            host?.dispose()
            val model = ToolboxModel({ }, listOf(ToolboxApp(app.id, app.name, about, app.group, app.icon)))
            return window(model, width = 300, height = 300).renderPng().asList()
        }
        // Broken by hand, so that the words of each line are known: the tile has room for two.
        val cut = drawn("Steps, screen time\nand water\nof a made-up day")
        assertFalse(cut == drawn("Steps, screen time\nand water"), "a line that was cut looks like one that was not")
    }

    @Test
    fun aClickStartsTheAppAndMarksItOpen() {
        val model = model()
        val window = window(model)
        window.clickText("Calculator")
        assertEquals(listOf("calculator"), started)
        assertTrue(model.isRunning(model.apps.first { it.id == "calculator" }))
        window.renderPng()
        assertTrue(window.shows("${ToolboxApps.all.size} apps and tools, 1 open"))
        // Its window was closed again.
        model.closed("calculator")
        window.renderPng()
        assertFalse(model.isRunning(model.apps.first { it.id == "calculator" }))
        assertTrue(window.shows("${ToolboxApps.all.size} apps and tools"))
    }

    @Test
    fun aPageOpenedAgainShowsWhatIsStillOpen() {
        val model = model()
        val first = window(model)
        first.clickText("Calculator")
        first.clickText("Notes")
        first.window.textInput("zzz")
        first.renderPng()
        // The page's window is closed; the apps run on, and one of them is closed meanwhile.
        first.dispose()
        model.closed("notes")
        model.reset()
        val second = window(model)
        assertEquals("", model.query)
        assertTrue(second.shows("${ToolboxApps.all.size} apps and tools, 1 open"))
        // The dot takes no input, so it is found by what a screen reader hears of its tile.
        val labels = second.window.semantics().nodes.mapNotNull { it.label }
        assertTrue(labels.any { it.startsWith("Calculator, open.") }, "the open app is marked: $labels")
        assertTrue(labels.any { it.startsWith("Notes.") }, "the closed one is not: $labels")
        // A click on it asks the host again, which brings its window to the front.
        second.clickText("Calculator")
        assertEquals(listOf("calculator", "notes", "calculator"), started)
        assertTrue(second.shows("${ToolboxApps.all.size} apps and tools, 1 open"))
    }

    @Test
    fun typingFindsAppsByNameAboutAndKeywords() {
        val model = model()
        model.query = "ca"
        // Names that start with what was typed come first; "Phone" has "calls" among its words,
        // the installer "cable" in what it is about. The weather's "forecast" and the logs'
        // "logcat" only hold the letters.
        assertEquals(listOf("camera", "calculator", "calendar", "phone", "installer"), model.shown.map { it.id })
        model.query = "SQLite"
        assertEquals(listOf("database"), model.shown.map { it.id })
        // Every word typed must be found, in any order.
        model.query = "phone set"
        assertEquals(listOf("settings"), model.shown.map { it.id })
        model.query = "  "
        assertEquals(model.apps, model.shown)
        model.query = "ide"
        assertEquals(listOf("editor"), model.shown(ToolboxGroup.Tools).map { it.id })
        assertEquals(emptyList(), model.shown(ToolboxGroup.Apps))
    }

    @Test
    fun enterInTheSearchStartsTheFirstAppFound() {
        val model = model()
        val window = window(model)
        // The search field has the focus from the start: typing needs no click.
        window.window.textInput("weath")
        window.renderPng()
        assertEquals("weath", model.query)
        assertTrue(window.shows("Weather"))
        assertFalse(window.shows("Calculator"))
        assertFalse(window.shows("Tools"), "a section without a hit has no heading")
        window.window.keyDown(Keys.Enter)
        assertEquals(listOf("weather"), started)
    }

    @Test
    fun aSearchWithoutHitsSaysSoAndEscapeClearsIt() {
        val model = model()
        val window = window(model)
        window.window.textInput("zzz")
        window.renderPng()
        assertTrue(window.shows("No app matches."))
        window.window.keyDown(Keys.Enter)
        assertEquals(emptyList(), started)
        window.window.keyDown(Keys.Escape)
        window.renderPng()
        assertEquals("", model.query)
        assertTrue(window.shows("Chat"))
    }

    @Test
    fun aStartThatFailsIsSaidAndGoesWithOk() {
        val model = ToolboxModel({ app: ToolboxApp -> error("no window for ${app.id}") })
        val window = window(model)
        window.clickText("Maps")
        window.renderPng()
        assertEquals("Maps did not start. Something unexpected went wrong (no window for maps).", model.failure)
        assertTrue(window.shows("Maps did not start. Something unexpected went wrong (no window for maps)."))
        assertFalse(model.isRunning(model.apps.first { it.id == "maps" }))
        window.clickText("OK")
        window.renderPng()
        assertNull(model.failure)
    }

    @Test
    fun aNarrowWindowHasOneColumnAndAWideOneMore() {
        val model = model()
        val window = window(model, width = 360)
        val chat = window.boundsOf("chat")
        val messages = window.boundsOf("messages")
        assertEquals(chat.x, messages.x)
        assertTrue(messages.y > chat.y)
        // The name keeps its line: the search field is below it, as wide as the page.
        assertTrue(window.shows("kpui Toolbox"))
        val search = window.boundsOf("search")
        assertEquals(chat.width, search.width)
        val name = window.find { it.text == "kpui Toolbox" }.single().bounds
        assertTrue(name.y >= 16f, "the name is on the page: $name")
        assertTrue(search.y >= name.y + 44f, "the field is clear of the name and the line under it: $search")
        window.resize(1100, 680)
        window.renderPng()
        // 1100 wide: four tiles of one width in a row, the fifth below the first.
        val row = listOf("chat", "messages", "phone", "photos", "camera").map { window.boundsOf(it) }
        assertEquals(row[0].y, row[3].y)
        assertEquals(row[0].width, row[3].width)
        assertEquals(row[0].x, row[4].x)
        assertTrue(row[4].y > row[0].y)
    }

    @Test
    fun aTileIsAButtonTheKeyboardReaches() {
        val model = model()
        val window = window(model)
        // Tab leaves the search field for the first tile; Enter presses it.
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Enter)
        assertEquals(listOf("chat"), started)
    }
}
