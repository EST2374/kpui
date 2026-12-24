package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.launcher.Calculator
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.SearchEngine
import dev.kpui.examples.apps.launcher.SearchResult
import dev.kpui.examples.apps.launcher.rankApps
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
    fun aQueryOfTwoWordsThatStartsALabelRanksItFirst() {
        fun app(label: String) = LauncherApp(label.lowercase().replace(' ', '.'), label, 0f)
        val apps = listOf(app("Old Play Music"), app("Play Music"), app("Play Store"))
        // The app opened most would come first if "play m" started no label.
        val launches = mapOf("old.play.music" to 9)
        assertEquals(listOf("Play Music", "Old Play Music"), rankApps(apps, "play m", launches).map { it.label })
        assertEquals(listOf("Old Play Music", "Play Music", "Play Store"), rankApps(apps, "play", launches).map { it.label })
    }

    @Test
    fun calculatorAnswersArithmeticOnly() {
        fun calc(text: String) = Calculator.evaluate(text)?.let(Calculator::format)
        assertEquals("7", calc("1 + 2 * 3"))
        assertEquals("9", calc("(1+2)*3"))
        assertEquals("2.5", calc("5 ÷ 2"))
        assertEquals("1.5", calc("1,2 + 0,3"))
        assertEquals("1024", calc("2^10"))
        assertEquals("12", calc("80 * 15%"))
        assertEquals("-4", calc("-2*2"))
        // Exact decimals, and no grouping: the answer can be typed again.
        assertEquals("0.3", calc("0.1 + 0.2"))
        assertEquals("0.333333333333", calc("1/3"))
        assertEquals("1000000", calc("1000*1000"))
        // Not calculations: a number alone, words, something unfinished, a division by zero.
        assertNull(Calculator.evaluate("2024"))
        assertNull(Calculator.evaluate("-5"))
        assertNull(Calculator.evaluate("mail"))
        assertNull(Calculator.evaluate("3 +"))
        assertNull(Calculator.evaluate("(1+2"))
        assertNull(Calculator.evaluate("1/0"))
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
        assertTrue(window.shows("Search Startpage for “wifi”"))
        val wifi = window.boundsOf("result-0")
        window.mouseDown(wifi.x + 20f, wifi.y + wifi.height / 2)
        window.mouseUp(wifi.x + 20f, wifi.y + wifi.height / 2)
        assertEquals("settings:wifi", catalog.launched.last())

        // No app matches: Enter does what the first result does.
        model.search("kpui framework")
        model.launchFirstMatch()
        assertEquals("web:https://www.startpage.com/do/search?q=kpui%20framework", catalog.launched.last())

        // An app matches: Enter opens it.
        model.search("wea")
        model.launchFirstMatch()
        assertEquals("sample.weather", catalog.launched.last())
    }

    @Test
    fun aQueryKeepsItsSignsInTheAddress() {
        assertEquals("https://www.qwant.com/?q=q%26a%20%2B%20caf%C3%A9%3F%20%E2%82%AC%20a-b_c.d~e", SearchEngine.Qwant.address("q&a + café? € a-b_c.d~e"))
        assertNull(SearchEngine.Phone.address("wifi"))
    }

    @Test
    fun theSettingsSayWhoGetsASearchOfTheWeb() {
        model.closeDrawer()
        model.openSettings()
        settle()
        host.scrollSettingsTo("search-engine")
        assertTrue(window.shows("Startpage"))
        window.click("search-engine")
        settle()
        window.clickText("Ecosia")
        settle()
        assertEquals(SearchEngine.Ecosia, model.settings.searchEngine)
        assertTrue(model.settingsOpen)

        // Back closes the list alone, then the settings.
        window.click("search-engine")
        settle()
        assertTrue(window.shows("DuckDuckGo"))
        window.back()
        settle()
        assertTrue(!window.shows("DuckDuckGo") && model.settingsOpen)
        window.back()
        settle()
        assertTrue(!model.settingsOpen)

        model.openDrawer()
        model.search("kpui")
        settle()
        assertTrue(window.shows("Search Ecosia for “kpui”"))
        model.launchFirstMatch()
        assertEquals("web:https://www.ecosia.org/search?q=kpui", catalog.launched.last())
        // The choice is kept.
        assertEquals(SearchEngine.Ecosia, newModel().settings.searchEngine)

        // Opening the result closes the drawer a moment later.
        settle()

        // The phone's own choice is no page the launcher could name.
        model.changeSettings { it.copy(searchEngine = SearchEngine.Phone) }
        model.openDrawer()
        model.search("kpui")
        settle()
        assertTrue(window.shows("Search the web for “kpui”"))
        model.launchFirstMatch()
        assertEquals("web:kpui", catalog.launched.last())
    }

    /** A launcher with the sample contacts, whose asker grants them once asked when [askFirst]. */
    private fun withContacts(askFirst: Boolean): Pair<LauncherModel, ArrayList<Boolean>> {
        val asked = ArrayList<Boolean>()
        var granted = !askFirst
        val asker = object : PlatformAsker {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <A> ask(request: PlatformRequest<A>): A {
                val permissions = (request as PermissionRequest).permissions
                asked.add(request.ask)
                if (request.ask) granted = true
                val state = if (granted) PermissionState.Granted else PermissionState.Denied
                return PermissionAnswer(permissions.associateWith { state }) as A
            }
            override suspend fun openSettings() {}
        }
        host.dispose()
        val m = LauncherModel(catalog, LauncherClock { "09:41" to "" }, store = store, contactSource = SampleContacts(), asker = asker)
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(m) }
        model = m
        m.checkContactsAccess()
        m.openDrawer()
        settle()
        return m to asked
    }

    @Test
    fun allowedContactsAreFoundByNameAndOpened() {
        val (m, asked) = withContacts(askFirst = false)
        m.search("anna")
        settle()
        assertEquals(listOf("Anna Berg"), m.searchResults.filterIsInstance<SearchResult.Person>().map { it.contact.name })
        assertTrue(window.shows("Anna Berg"))
        m.open(m.searchResults.first { it is SearchResult.Person })
        assertEquals("contact:1", catalog.launched.last())
        // Only looked, never asked.
        assertTrue(asked.none { it })
    }

    @Test
    fun withoutAccessARowAsksAndOnlyOnATap() {
        val (m, asked) = withContacts(askFirst = true)
        m.search("anna")
        settle()
        assertEquals(SearchResult.AllowContacts, m.searchResults.first())
        assertTrue(asked.none { it })
        // Digits are no name: no row for them.
        m.search("3*4")
        assertTrue(SearchResult.AllowContacts !in m.searchResults)

        m.search("anna")
        m.open(SearchResult.AllowContacts)
        settle()
        assertTrue(asked.any { it })
        assertEquals("Anna Berg", (m.searchResults.first() as SearchResult.Person).contact.name)
    }
}
