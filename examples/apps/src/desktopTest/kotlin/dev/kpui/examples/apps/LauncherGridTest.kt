package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.HomeGrid
import dev.kpui.examples.apps.launcher.IconSize
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.SampleWidgets
import dev.kpui.examples.apps.launcher.WidgetSpot
import dev.kpui.examples.apps.launcher.regrid
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The grid of the home pages: what moves when it changes, and how a page of it looks. */
class LauncherGridTest {
    private val catalog = SampleCatalog()
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
    }

    private fun model(store: MemoryStore) = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)

    private fun open(model: LauncherModel, width: Int, height: Int): Window {
        host?.dispose()
        return HeadlessWindow(width, height, 2f, clock = VirtualClock()) { LauncherView(model) }.also { host = it; it.renderPng() }.window
    }

    private fun picture(name: String) =
        File("build/launcher-grid").apply { mkdirs() }.resolve("$name.png").writeBytes(host!!.renderPng())

    private fun cells(grid: HomeGrid, vararg at: Pair<Int, String>): List<String?> {
        val byCell = at.toMap()
        return List(grid.size) { byCell[it] }
    }

    /** A page full of apps called `[name]0`, `[name]1`, ... */
    private fun full(grid: HomeGrid, name: String): List<String?> = List(grid.size) { "$name$it" }

    @Test
    fun aLargerGridKeepsRowsAndColumnsAndGoingBackFindsThemAgain() {
        val small = HomeGrid.FourByFive
        val large = HomeGrid.FiveBySix
        val pages = listOf(cells(small, 8 to "a", 11 to "b", 19 to "c"), cells(small, 2 to "d"), cells(small))
        val widgets = linkedMapOf("clock" to WidgetSpot(0, 0), "weather" to WidgetSpot(1, 2, 2, col = 2, cols = 2))

        val grown = regrid(pages, widgets, small, large)
        assertEquals(listOf(cells(large, 10 to "a", 13 to "b", 23 to "c"), cells(large, 2 to "d"), cells(large)), grown.pages, "an empty page stays")
        assertEquals(WidgetSpot(0, 0, cols = 5), grown.widgets["clock"], "as wide as the page")
        assertEquals(widgets["weather"], grown.widgets["weather"])

        val back = regrid(grown.pages, grown.widgets, large, small)
        assertEquals(pages, back.pages)
        assertEquals<Map<String, WidgetSpot>>(widgets, back.widgets)
        assertEquals(widgets.keys.toList(), back.widgets.keys.toList())
    }

    @Test
    fun aSmallerGridLosesNothing() {
        val large = HomeGrid.FiveBySix
        for (small in HomeGrid.entries) {
            val pages = listOf(full(large, "a"), full(large, "b"), cells(large, 29 to "c"))
            val shrunk = regrid(pages, emptyMap(), large, small)
            assertTrue(shrunk.pages.all { it.size == small.size })
            assertEquals(pages.flatten().filterNotNull().sorted(), shrunk.pages.flatten().filterNotNull().sorted(), small.label)
            // What stays on a page keeps its cell where the page has one like it.
            assertEquals("a0", shrunk.pages[0][0])
            assertEquals("a5", shrunk.pages[0][small.columns])
        }
    }

    @Test
    fun anAppWithoutItsCellTakesTheNextFreeOneOfItsPage() {
        val from = HomeGrid.FiveByFive
        val to = HomeGrid.FourByFive
        val shrunk = regrid(listOf(cells(from, 3 to "stays", 4 to "moves", 24 to "last")), emptyMap(), from, to)
        assertEquals(listOf(cells(to, 3 to "stays", 4 to "moves", 19 to "last")), shrunk.pages)
    }

    @Test
    fun widgetsThatNoLongerFitTakeAnotherPage() {
        val from = HomeGrid.FourBySix
        val to = HomeGrid.FourByFive
        val widgets = linkedMapOf(
            "top" to WidgetSpot(0, 0), "middle" to WidgetSpot(0, 2), "low" to WidgetSpot(0, 4),
            "tall" to WidgetSpot(1, 0, 6), "narrow" to WidgetSpot(2, 4, 2, col = 2, cols = 2),
        )
        val shrunk = regrid(List(3) { cells(from) }, widgets, from, to)
        assertEquals(WidgetSpot(0, 0), shrunk.widgets["top"])
        assertEquals(WidgetSpot(0, 2), shrunk.widgets["middle"])
        assertEquals(WidgetSpot(1, 0, 5), shrunk.widgets["tall"], "as high as a page is")
        assertEquals(WidgetSpot(2, 3, 2, col = 2, cols = 2), shrunk.widgets["narrow"], "one row up")
        assertEquals(WidgetSpot(2, 1), shrunk.widgets["low"], "the next page with room")
        assertEquals(3, shrunk.pages.size)

        val alone = regrid(listOf(cells(from)), widgets.filterKeys { it in setOf("top", "middle", "low") }, from, to)
        assertEquals(2, alone.pages.size, "a page of its own when none has room")
        assertEquals(WidgetSpot(1, 0), alone.widgets["low"])
    }

    @Test
    fun theSettingChangesTheHomeScreenAndIsKept() {
        val store = MemoryStore()
        val model = model(store)
        val apps = model.pages.flatten().filterNotNull()
        val window = open(model, 390, 800)
        model.startEditing()
        model.openSettings()
        host!!.renderPng()
        picture("settings")
        val choice = assertNotNull(window.semantics().find("5 columns, 6 rows"), "a screen reader hears more than 5×6")
        assertEquals(false, choice.selected)
        window.click("grid-5x6")
        host!!.renderPng()
        assertEquals(true, window.semantics().find("5 columns, 6 rows")!!.selected)
        assertEquals(HomeGrid.FiveBySix, model.grid)
        assertEquals(30, model.pages[0].size)
        assertEquals(apps, model.pages.flatten().filterNotNull())
        assertEquals(WidgetSpot(0, 0, cols = 5), model.clockSpot)

        val again = model(store)
        assertEquals(HomeGrid.FiveBySix, again.grid)
        assertEquals(model.pages, again.pages)
        assertEquals(model.widgets, again.widgets)
        assertEquals(HomeGrid.FiveBySix, LauncherLayout.parse(store.load())!!.grid)
    }

    @Test
    fun aWidgetAsWideAsAPageSpansFiveColumnsToo() {
        val model = model(MemoryStore())
        model.changeSettings { it.copy(grid = HomeGrid.FiveBySix) }
        model.openWidgetPicker()
        for (provider in SampleWidgets().providers()) {
            val before = model.widgets.keys
            model.pickWidget(provider)
            val spot = model.widgets.getValue((model.widgets.keys - before).single())
            assertEquals(if (provider.cols == LauncherModel.COLUMNS) 5 else provider.cols, spot.cols, provider.label)
            assertEquals(provider.rows, spot.rows)
        }
    }

    @Test
    fun aPageStandsInTheMiddleOfALargerGridUntilSomethingTakesTheNewRoom() {
        val names = catalog.apps().map { it.id }
        val rows = names.drop(5).take(8)
        // Two full rows at the foot of a 4×5 page, a clock on top, a narrow widget beside nothing.
        val store = MemoryStore("kpui-launcher 3\ndock ${names.take(5).joinToString(" ")}\npage ${"- ".repeat(12)}${rows.joinToString(" ")}\nwidgets clock:0:0\n")
        val model = model(store)
        val window = open(model, 390, 800)
        fun middle(ids: List<String>) = ids.map { window.boundsOf(it).center.x }.average().toFloat()
        assertEquals(195f, middle(rows), 0.5f)
        val before = window.boundsOf(rows[0]).center.x

        model.changeSettings { it.copy(grid = HomeGrid.FiveBySix) }
        host!!.renderPng()
        picture("centred-5x6")
        assertEquals(195f, middle(rows.take(4)), 0.5f, "half the new column on either side")
        assertEquals(195f, middle(rows.drop(4)), 0.5f)
        assertTrue(window.boundsOf(rows[0]).center.x > before, "the icons moved together")
        assertEquals(390f, window.boundsOf("clock").width, 40f, "as wide as the page")
        val cell = window.boundsOf("cell-0-10")
        val last = window.boundsOf("cell-0-29")
        assertEquals(cell.width / 2f, last.width, 0.5f, "the last column gives up half")
        assertEquals(cell.height / 2f, last.height, 0.5f, "and so does the last row")

        // The cells show where they are while the page is arranged, and the page is centred after.
        model.startEditing()
        host!!.renderPng()
        picture("centred-editing")
        assertEquals(window.boundsOf("cell-0-10").width, window.boundsOf("cell-0-14").width, 0.5f)
        assertTrue(middle(rows.take(4)) < 190f)
        model.stopEditing()
        host!!.renderPng()
        assertEquals(195f, middle(rows.take(4)), 0.5f)

        // An app in the last column takes the room, and with it the page stands on its cells.
        drag(window, rows[0], "cell-0-14")
        model.stopEditing()
        host!!.renderPng()
        assertEquals(rows[0], model.pages[0][14])
        assertEquals(window.boundsOf("cell-0-10").width, window.boundsOf("cell-0-14").width, 0.5f)

        model.changeSettings { it.copy(grid = HomeGrid.FourByFive) }
        host!!.renderPng()
        assertEquals(before + 390f / 4, window.boundsOf(rows[1]).center.x, 0.5f, "back in its old place")
    }

    /** A finger rests on [id], is lifted with it to the cell [to] and lets go there. */
    private fun drag(window: Window, id: String, to: String) {
        val now = { host!!.timeNanos / 1_000_000L }
        val from = window.boundsOf(id).center
        window.touchDown(0, from.x, from.y, now())
        repeat(8) {
            host!!.advance(100)
            host!!.renderFrame()
        }
        window.touchMove(0, from.x + 15f, from.y + 15f, now())
        host!!.renderPng()
        val at = window.boundsOf(to).center
        window.touchMove(0, at.x, at.y, now())
        host!!.renderPng()
        window.touchUp(0, at.x, at.y, now())
        host!!.renderPng()
    }

    @Test
    fun appsAndWidgetsLandInTheColumnsAndRowsTheUsualGridDoesNotHave() {
        val model = model(MemoryStore())
        model.changeSettings { it.copy(grid = HomeGrid.FiveBySix) }
        val window = open(model, 390, 800)
        drag(window, "sample.maps", "cell-0-29")
        assertEquals("sample.maps", model.pages[0][29], "the last cell of the page")
        drag(window, "clock", "cell-0-27")
        assertEquals(WidgetSpot(0, 4, cols = 5), model.clockSpot, "the last two rows")
        assertTrue(model.pages[0].drop(20).all { it == null }, "the app made room")
        assertTrue("sample.maps" in model.pages[0])

        // On its side the page stands in two halves of five columns each.
        host!!.resize(800, 390)
        host!!.renderPng()
        picture("on-its-side")
        assertTrue(window.boundsOf("cell-0-15").x > window.boundsOf("cell-0-14").x, "the fourth row begins the second half")
    }

    @Test
    fun longNamesBesideEachOtherKeepApart() {
        val model = model(MemoryStore("kpui-launcher 3\ndock sample.phone\npage folder:1 folder:2\nwidgets\nset grid 5x6\n" +
            "folder folder:1 n:Entertainment%20and%20more sample.maps sample.notes\nfolder folder:2 n:Entertainment%20and%20less sample.mail sample.music\n"))
        val window = open(model, 360, 780)
        picture("long-names")
        val (first, second) = window.find { it.text?.startsWith("Ent") == true }.map { it.bounds }.sortedBy { it.x }
        assertTrue(second.x - first.right >= 4f, "$first $second")
    }

    @Test
    fun iconsKeepApartInEveryGridOnSmallAndLargePhones() {
        val sizes = listOf(360 to 640, 360 to 780, 412 to 915, 780 to 360, 640 to 360)
        for (grid in HomeGrid.entries) for ((width, height) in sizes) for (icons in IconSize.entries) {
            val ids = catalog.apps().map { it.id }
            // No clock: apps in every cell there are apps for.
            val text = "kpui-launcher 3\ndock ${ids.take(5).joinToString(" ")}\npage ${ids.drop(5).take(grid.size).joinToString(" ")}\n" +
                "widgets\nset grid ${grid.key}\nset icon-size ${icons.name.lowercase()}\n"
            val model = model(MemoryStore(text))
            val window = open(model, width, height)
            val name = "${grid.key}-${width}x$height-${icons.name.lowercase()}"
            if (icons != IconSize.Small) picture(name)
            for ((i, id) in model.pages[0].withIndex()) {
                val cell = window.boundsOf("cell-0-$i")
                val icon = window.boundsOf(id ?: continue)
                assertTrue(icon.y >= cell.y - 0.5f && icon.bottom <= cell.bottom + 0.5f, "$name: $id $icon in $cell")
                assertTrue(icon.x >= cell.x - 0.5f && icon.right <= cell.right + 0.5f, "$name: $id $icon in $cell")
            }
        }
    }
}
