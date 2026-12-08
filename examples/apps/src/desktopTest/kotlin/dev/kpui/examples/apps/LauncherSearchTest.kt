package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.Calculator
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.SearchResult
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** H10: the drawer's search ranks apps and finds calculations, settings pages and the web. */
class LauncherSearchTest {
    private val catalog = SampleCatalog()
    private val store = MemoryStore()
    private lateinit var host: HeadlessWindow
    private lateinit var model: LauncherModel
    private val window: Window get() = host.window

    @BeforeTest
    fun open() {
        model = newModel()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        model.openDrawer()
        settle()
    }

    @AfterTest
    fun close() = host.dispose()

    private fun newModel() = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)

    private fun settle() {
        host.advance(600)
        host.renderPng()
    }

    private fun labels() = model.visibleApps.map { it.label }

    @Test
    fun calculatorAnswersArithmeticOnly() {
        assertEquals(7.0, Calculator.evaluate("1 + 2 * 3"))
        assertEquals(9.0, Calculator.evaluate("(1+2)*3"))
        assertEquals(2.5, Calculator.evaluate("5 ÷ 2"))
        assertEquals(1.5, Calculator.evaluate("1,2 + 0,3"))
        assertEquals(1024.0, Calculator.evaluate("2^10"))
        assertEquals(12.0, Calculator.evaluate("80 * 15%"))
        assertEquals(-4.0, Calculator.evaluate("-2*2"))
        // Not calculations: a number alone, words, something unfinished, a division by zero.
        assertNull(Calculator.evaluate("2024"))
        assertNull(Calculator.evaluate("-5"))
        assertNull(Calculator.evaluate("mail"))
        assertNull(Calculator.evaluate("3 +"))
        assertNull(Calculator.evaluate("(1+2"))
        assertNull(Calculator.evaluate("1/0"))
        assertEquals("7", Calculator.format(7.0))
        assertEquals("0.3333333333", Calculator.format(1.0 / 3))
        assertEquals("0.3", Calculator.format(0.1 + 0.2))
    }

    @Test
    fun appsStartingWithTheQueryComeFirstThenTheOftenOpened() {
        model.search("c")
        // Calculator, Calendar, Camera, Clock, Contacts start with it; Music, Podcasts and
        // others only contain it.
        assertEquals(listOf("Calculator", "Calendar", "Camera", "Clock", "Contacts"), labels().take(5))
        assertTrue("Music" in labels())

        repeat(2) { model.open(model.visibleApps.first { it.label == "Contacts" }) }
        model.open(model.visibleApps.first { it.label == "Music" })
        model.search("c")
        assertEquals(listOf("Contacts", "Calculator"), labels().take(2))
        // Opened more often than the others that only contain "c", but after every prefix match.
        assertEquals("Music", labels()[5])
    }

    @Test
    fun launchCountsSurviveANewModel() {
        model.open(model.apps.first { it.label == "Weather" })
        assertEquals(1, LauncherLayout.parse(store.load())?.launches?.get("sample.weather"))
        model = newModel()
        assertEquals(mapOf("sample.weather" to 1), model.launches)
        // A layout from before the counts reads without them.
        assertEquals(emptyMap(), LauncherLayout.parse("kpui-launcher 2\ndock a b\n")?.launches)
    }

    @Test
    fun resultsComeInOrderCalculationSettingsWeb() {
        model.search("3*4")
        assertEquals(listOf(SearchResult.Calculation("12"), SearchResult.Web("3*4")), model.searchResults)
        model.search("bright")
        assertEquals(
            listOf("Settings:display", "Web"),
            model.searchResults.map { if (it is SearchResult.Settings) "Settings:${it.page.id}" else it::class.simpleName },
        )
        model.search("")
        assertEquals(emptyList(), model.searchResults)
    }

    @Test
    fun tappingAResultOpensItAndEnterFallsBackToTheWeb() {
        model.search("wifi")
        settle()
        assertTrue(window.shows("Wi-Fi"))
        assertTrue(window.shows("Search the web for “wifi”"))
        val wifi = window.boundsOf("result-0")
        window.mouseDown(wifi.x + 20f, wifi.y + wifi.height / 2)
        window.mouseUp(wifi.x + 20f, wifi.y + wifi.height / 2)
        assertEquals("settings:wifi", catalog.launched.last())

        // No app matches: Enter does what the first result does.
        model.search("kpui framework")
        model.launchFirstMatch()
        assertEquals("web:kpui framework", catalog.launched.last())

        // An app matches: Enter opens it.
        model.search("wea")
        model.launchFirstMatch()
        assertEquals("sample.weather", catalog.launched.last())
    }
}
