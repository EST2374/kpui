package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.isle.AppPixels
import dev.kpui.examples.apps.isle.IslandScene
import dev.kpui.examples.apps.isle.IsleAccent
import dev.kpui.examples.apps.isle.IsleMeshes
import dev.kpui.examples.apps.isle.IsleModel
import dev.kpui.examples.apps.isle.IslePage
import dev.kpui.examples.apps.isle.IsleSeason
import dev.kpui.examples.apps.isle.IsleView
import dev.kpui.examples.apps.isle.IsleWeather
import dev.kpui.examples.apps.isle.SampleKinds
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.SampleCatalog
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The isle launcher, used as a finger would, on a phone-sized window. Pictures in `build/isle/`. */
class IsleTest {
    private val catalog = SampleCatalog()
    private val kept = SettingsStore.inMemory()
    private val stale = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private var now = 10 * 60

    @BeforeTest
    fun watch() {
        Kpui.staleReadCheck = { stale.add(it) }
    }

    @AfterTest
    fun close() {
        host?.dispose()
        Kpui.staleReadCheck = null
        SystemAppearance.motion = MotionPreference.Full
        SystemAppearance.keyboardHeight = 0f
        SystemAppearance.safeArea = Edges.Zero
        assertEquals(emptyList(), stale.map { it.message })
    }

    private fun open(width: Int = 390, height: Int = 800, pixels: AppPixels = AppPixels { _, _ -> null }, from: AppCatalog = catalog): Pair<IsleModel, HeadlessWindow> {
        host?.dispose()
        val clock = LauncherClock { IsleModel.clockText(now) to "Monday, 21 December" }
        val made = VirtualClock()
        Kpui.uiDispatcher = made
        val model = IsleModel(from, clock, { now }, CalendarDate(2026, 12, 21), kept, pixels, SampleKinds)
        val window = HeadlessWindow(width, height, 2f, clock = made) { IsleView(model) }
        host = window
        window.run(1500)
        return model to window
    }

    /**
     * Lets [millis] pass, frame by frame, as a screen would. Only the last frame is put into
     * pixels: nobody looks at the others, and without a GPU the island's thousands of triangles
     * take ten times what the rest of a frame does.
     */
    private fun HeadlessWindow.run(millis: Int) {
        repeat(millis / 25 - 1) {
            advance(25)
            window.draw(width.toFloat(), height.toFloat(), 2f, timeNanos)
        }
        advance(25)
        renderFrame()
    }

    private fun HeadlessWindow.picture(name: String) {
        run(1500)
        screenshot(File("build/isle/$name.png"))
    }

    @Test
    fun theDockOpensAppsAndTheIslandShowsTheTime() {
        val (model, window) = open()
        assertTrue(window.shows("10:00"))
        window.click("dock-${model.dock.first().id}")
        assertEquals(listOf(model.dock.first().id), catalog.launched)
        window.picture("island-morning")
    }

    /** kpui's own status bar takes the colour that the page reports: that of its sky, by day and by night. */
    @Test
    fun theStatusBarHearsTheSkysColour() {
        SystemAppearance.safeArea = Edges(24f, 0f, 48f, 0f)
        val seen = listOf(10 * 60, 23 * 60).map { minute ->
            now = minute
            val (_, window) = open()
            val picture = ImageIO.read(window.renderPng().inputStream())
            val below = picture.getRGB(4, 48)
            val told = window.window.contentColor!!.argb
            for (shift in listOf(0, 8, 16)) {
                val apart = abs((below shr shift and 0xFF) - (told shr shift and 0xFF))
                assertTrue(apart <= 3, "${told.toUInt().toString(16)} over ${below.toUInt().toString(16)}")
            }
            told
        }
        assertNotEquals(seen[0], seen[1])
    }

    /** What the project's site films: the island alone, at the hour the film asks for. */
    @Test
    fun theIslandByItselfHasTheHourOneAsksFor() {
        var minute = 12 * 60
        val made = VirtualClock()
        val window = HeadlessWindow(320, 180, clock = made) {
            IslandScene(catalog.apps(), lower = 1.4f, zoom = 0.7f, IsleSeason.Summer, round = 0f, minute = { minute.toFloat() }, turn = { 0f })
        }
        host = window
        fun sky(): Int {
            window.run(1500)
            val image = javax.imageio.ImageIO.read(window.renderPng().inputStream())
            val corner = image.getRGB(2, 2)
            return (corner shr 16 and 255) + (corner shr 8 and 255) + (corner and 255)
        }
        val noon = sky()
        minute = 60
        val night = sky()
        assertTrue(night < noon / 3, "the sky at noon $noon, at night $night")
        assertFalse(window.shows("Island"), "no bar, no clock")
    }

    @Test
    fun aFilmOfTheIslandEndsWhereItBegan() {
        val window = HeadlessWindow(320, 180, clock = VirtualClock()) {
            IslandScene(catalog.apps(), lower = 1.4f, zoom = 0.7f, IsleSeason.Summer, round = 10f, minute = { 720f }, turn = { 0f })
        }
        host = window
        fun frames(count: Int) = repeat(count) { window.advance(20); window.renderFrame() }
        fun picture() = javax.imageio.ImageIO.read(window.renderPng(maxFrames = 1).inputStream()).getRGB(0, 0, 320, 180, null, 0, 320)
        fun apart(a: IntArray, b: IntArray) = a.indices.count { i -> listOf(0, 8, 16).any { abs((a[i] shr it and 255) - (b[i] shr it and 255)) > 12 } }
        // Until the camera has arrived.
        frames(250)
        val began = picture()
        // Taking the picture moved the clock on by a frame of 16 ms.
        window.advance(4); window.renderFrame()
        frames(249)
        val middle = picture()
        window.advance(4); window.renderFrame()
        frames(249)
        val ended = picture()
        assertTrue(apart(began, middle) > 500, "half way the island looks different: ${apart(began, middle)} pixels")
        assertTrue(apart(began, ended) < 40, "after a round it looks the same: ${apart(began, ended)} pixels")
    }

    @Test
    fun theRingTurnsToTheAppOneAsksFor() {
        val (model, window) = open()
        window.clickText("Apps")
        window.run(1200)
        assertEquals(IslePage.Apps, model.page)
        val first = model.front
        // A flick to the left brings the next ones.
        window.drag("world", -220f, 0f, 200)
        window.run(1200)
        assertNotEquals(first, model.front)
        assertTrue(window.shows(model.frontApp!!.label))
        window.click("front-open")
        assertEquals(model.frontApp!!.id, catalog.launched.last())
        window.picture("apps")
        // The tile itself opens it too.
        catalog.launched.clear()
        window.click(195f, 360f)
        assertEquals(listOf(model.frontApp!!.id), catalog.launched)
    }

    @Test
    fun anAppGoesIntoTheDockAndOutAgain() {
        val (model, window) = open()
        model.show(IslePage.Apps)
        model.bringToFront(model.apps.indexOfFirst { !model.inDock(it) })
        val app = model.frontApp!!
        val before = model.dock
        if (before.size == IsleModel.DOCK) model.toggleDock(before.last())
        window.run(800)
        window.click("front-more")
        window.run(300)
        window.picture("app-menu")
        window.clickText("Add to the dock")
        window.run(300)
        assertTrue(model.inDock(app))
        window.clickText("Undo")
        assertFalse(model.inDock(app))
        // Another start finds the dock as it was left.
        model.toggleDock(app)
        val (again, _) = open()
        assertEquals(model.dock.map { it.id }, again.dock.map { it.id })
    }

    @Test
    fun theSearchFindsAndLaunches() {
        val (model, window) = open()
        model.openSearch()
        window.run(500)
        window.picture("search")
        model.query = "ma"
        window.run(100)
        assertEquals(listOf("Maps", "Mail").sorted(), model.found.map { it.label }.sorted().filter { it.startsWith("Ma") })
        window.clickText("Maps")
        assertFalse(model.search)
        assertEquals("sample.maps", catalog.launched.last())
        model.openSearch()
        model.query = "zzz"
        window.run(500)
        assertTrue(window.shows("No app is called that"))
    }

    @Test
    fun theStudioChangesTheIsland() {
        val (model, window) = open()
        window.clickText("Studio")
        window.run(800)
        window.picture("studio")
        // The whole row of a switch takes the tap, its words too.
        window.clickText("Follow the real clock")
        assertFalse(model.followClock)
        window.clickText("Follow the real clock")
        assertTrue(model.followClock)
        window.drag("studio", 0f, -170f, 300)
        window.run(600)
        window.clickText("Storm")
        assertEquals(IsleWeather.Storm, model.weather)
        window.clickText("Autumn")
        assertEquals(IsleSeason.Autumn, model.season)
        window.picture("studio-storm")
        assertTrue(model.followClock)
        model.minute = 21 * 60
        assertFalse(model.followClock)
        assertTrue(model.night)
        assertEquals(ThemeMode.Dark, model.themes.mode)
        window.picture("studio-night")
        window.run(600)
        // All of it is there on the next start.
        val (again, _) = open()
        assertEquals(21 * 60, again.minute)
        assertEquals(IsleWeather.Storm, again.weather)
        assertEquals(IsleSeason.Autumn, again.season)
    }

    @Test
    fun aDayPassesAndEndsAtTheRealHour() {
        val (model, window) = open()
        model.playDay()
        window.run(2000)
        assertTrue(model.playing)
        assertFalse(model.followClock)
        assertNotEquals(now, model.minute)
        window.run(10_000)
        assertFalse(model.playing)
        assertTrue(model.followClock)
        assertEquals(now, model.minute)
    }

    @Test
    fun theDialogsOpenAndClose() {
        val (model, window) = open()
        model.show(IslePage.Studio)
        model.openTime()
        window.picture("time")
        window.clickText("Done")
        assertFalse(model.timeOpen)
        window.run(400)
        model.openDate()
        window.picture("date")
        model.chooseDay(CalendarDate(2027, 4, 12))
        assertEquals(IsleSeason.Spring, model.season)
        window.run(100)
        window.clickText("Done")
        window.run(400)
        model.openTour()
        window.picture("tour")
        repeat(3) { window.clickText("Next"); window.run(600) }
        window.clickText("Have a look")
        assertFalse(model.tour)
        window.run(400)
        model.accent = IsleAccent.Coral
        model.resetOpen = true
        window.picture("reset")
        window.clickText("Put back")
        assertEquals(IsleAccent.Green, model.accent)
        assertEquals(IsleSeason.Winter, model.season)
    }

    @Test
    fun aFlickUpLeadsToTheSky() {
        val (model, window) = open()
        window.drag("world", 0f, -260f, 180)
        assertEquals(IslePage.Sky, model.page)
        window.run(200)
        window.screenshot(File("build/isle/sky-rising.png"))
        window.run(400)
        window.screenshot(File("build/isle/sky-arriving.png"))
        window.run(3000)
        // Everything has come to rest, and by day the components are dark up there as well.
        assertFalse(window.frameRequested)
        assertEquals(ThemeMode.Dark, model.themes.mode)
        window.picture("sky")
        assertTrue(window.shows("Media"))
        window.drag("sky", -200f, 0f, 200)
        window.run(200)
        window.screenshot(File("build/isle/sky-between.png"))
        window.run(2000)
        assertEquals(1, model.constellation)
        assertFalse(window.frameRequested)
        // A star opens its app, and shines brighter for it.
        val name = model.apps.first { it.label == "Maps" }
        window.clickText("Maps")
        assertEquals(name.id, catalog.launched.last())
        assertEquals(1, model.opened[name.id])
        window.click("whole-sky")
        window.run(2000)
        assertTrue(model.wholeSky)
        window.picture("sky-whole")
        window.click("go-island")
        window.run(2000)
        assertEquals(IslePage.Island, model.page)
        assertFalse(model.wholeSky)
        assertEquals(ThemeMode.Light, model.themes.mode)
        window.picture("sky-left")
        // Another start still knows how often the app was opened.
        val (again, _) = open()
        assertEquals(1, again.opened[name.id])
    }

    @Test
    fun aSearchInTheSkyBringsTheStarsToTheMiddle() {
        val (model, window) = open()
        model.show(IslePage.Sky)
        val maps = model.apps.first { it.label == "Maps" }
        model.constellation = model.groups.indexOfFirst { maps in it.apps }
        window.run(3000)
        // Where a star's name is drawn says where the star is.
        fun nameOf(label: String) = window.find { it.text == label }.single().bounds
        val home = nameOf("Maps")
        window.click("sky-search")
        window.run(600)
        assertTrue(model.search)
        assertTrue(window.shows("What you type flies to the middle"))
        // No sheet with a list: the stars are the list.
        assertTrue(runCatching { window.boundsOf("search-list") }.isFailure)
        window.window.textInput("ma")
        window.run(200)
        window.screenshot(File("build/isle/sky-search-gathering.png"))
        window.run(3000)
        assertFalse(window.frameRequested, "what was found has come to rest")
        window.picture("sky-search")
        assertEquals(listOf("Mail", "Maps"), model.skyHits?.map { it.label })
        assertTrue(window.shows("2 apps · Enter opens Mail"))
        // Mail, the best, is in the middle of the room and larger; Maps has left its place for one above it.
        val best = nameOf("Mail")
        val room = window.boundsOf("sky")
        assertTrue(abs(best.center.x - room.center.x) < 1f, "$best")
        assertTrue(best.height > 1.8f * home.height, "the best one's name is large: $best")
        val other = nameOf("Maps")
        assertNotEquals(home, other)
        assertTrue(other.bottom < best.y - 60f && abs(other.center.x - room.center.x) < 110f, "$other above $best")
        // What one opened more often comes first.
        model.launch(maps)
        window.run(3000)
        assertEquals(listOf("Maps", "Mail"), model.skyHits?.map { it.label })
        assertTrue(window.shows("2 apps · Enter opens Maps"))
        // Enter opens the best, and the search is over.
        window.window.keyDown(Keys.Enter)
        window.run(100)
        assertEquals(listOf(maps.id, maps.id), catalog.launched.takeLast(2))
        assertFalse(model.search)
        window.run(3000)
        assertEquals(home, nameOf("Maps"), "and every star is at home again")
        assertFalse(window.frameRequested)

        // A tap on what was found opens it; back ends the search and stays in the sky.
        window.click("sky-search")
        window.run(300)
        window.window.textInput("cal")
        window.run(3000)
        window.picture("sky-search-three")
        window.clickText("Calendar")
        assertEquals("sample.calendar", catalog.launched.last())
        assertFalse(model.search)
        model.openSearch("zzz")
        window.run(3000)
        assertTrue(window.shows("No app is called that"))
        window.picture("sky-search-nothing")
        window.window.keyDown(Keys.Escape)
        window.run(100)
        assertFalse(model.search)
        assertEquals(IslePage.Sky, model.page, "Escape ends the search, and one stays in the sky")

        // Many hits: the best nine come, the best of them in the middle, each with room for its name.
        model.openSearch("a")
        window.run(3000)
        window.picture("sky-search-many")
        val many = model.found
        assertTrue(many.size > 9)
        assertTrue(window.shows("${many.size} apps · Enter opens ${many[0].label}"))
        val names = many.take(9).map { nameOf(it.label) }
        assertTrue(many.drop(9).none { window.shows(it.label) }, "the others stay dim points")
        for ((i, a) in names.withIndex()) for (b in names.drop(i + 1)) {
            assertTrue(a.right <= b.x || b.right <= a.x || a.bottom <= b.y || b.bottom <= a.y, "$a and $b")
        }
        // With a keyboard up they gather in what it leaves free.
        SystemAppearance.keyboardHeight = 330f
        window.run(3000)
        window.picture("sky-search-keyboard")
        val above = many.filter { window.shows(it.label) }.map { nameOf(it.label) }
        assertTrue(above.size >= 7, "${above.size}")
        assertTrue(above.all { it.bottom < 800f - 330f }, "all above the keyboard: $above")
        assertEquals(many[0].label, many.first { window.shows(it.label) }.label)
    }

    @Test
    fun aHeldFingerOpensTheIslandsMenu() {
        val (model, window) = open()
        window.drag("world", 0f, 0f, 50, holdMillis = 700)
        window.run(400)
        assertTrue(model.menuAt != null)
        window.picture("island-menu")
        model.closeMenu()
        window.run(300)
        assertNull(model.menuAt)
    }

    @Test
    fun aCalmIslandIsDrawnThirtyTimesASecondAndLessOnceLeftAlone() {
        val (model, window) = open()
        // What the 3D scene put where: it differs between two frames in which the sea moved.
        fun drawn(scene: Scene) = scene.ops.filterIsInstance<DrawOp.Triangles>().sumOf { op ->
            var sum = 0.0
            for (i in 0 until op.count * 6) sum += op.xy[i]
            sum
        }
        window.run(4000)
        // Nothing is on its way: the island asks for a later frame, not for the next one.
        var before = drawn(window.renderFrame())
        assertFalse(window.frameRequested, "the calm island waits")
        // On a screen of 120 Hz three frames of four show the island as it was painted.
        fun paintedInASecond(): Int {
            var painted = 0
            repeat(120) {
                window.advance(1000L / 120)
                val now = drawn(window.renderFrame())
                if (now != before) painted++
                before = now
            }
            return painted
        }
        assertTrue(paintedInASecond() in 28..31, "30 frames in a second, not 120")

        // Left alone, as a home screen mostly is, it does with 20, until a finger comes back.
        window.run(17_000)
        assertTrue(paintedInASecond() in 18..21, "20 frames in a second")
        window.drag("world", 40f, 0f, 100)
        window.run(4000)
        assertTrue(paintedInASecond() in 28..31, "30 again after a touch")

        // On the way to another page every frame counts, and afterwards it is calm again.
        model.show(IslePage.Apps)
        window.renderFrame()
        assertTrue(window.frameRequested, "the camera glides")
        window.run(4000)
        window.renderFrame()
        assertFalse(window.frameRequested, "the ring in front of one is calm too")

        // The Studio measures how fast frames come, so there they come as fast as they can.
        model.show(IslePage.Studio)
        window.run(4000)
        window.renderFrame()
        assertTrue(window.frameRequested, "the Studio's meter")
    }

    @Test
    fun withLessMotionNothingAsksForFrames() {
        SystemAppearance.motion = MotionPreference.None
        val (model, window) = open()
        window.run(500)
        assertFalse(window.frameRequested)
        model.show(IslePage.Sky)
        window.run(500)
        assertFalse(window.frameRequested)
        assertTrue(window.shows("Camera"))
    }

    // Icons as a phone's: a white sign on a colour, round, with a transparent rim.
    private val painted = AppPixels { app, side ->
        IntArray(side * side) { i ->
            val x = i % side - side / 2f + 0.5f
            val y = i / side - side / 2f + 0.5f
            val r = kotlin.math.sqrt(x * x + y * y) / side
            val ring = r > 0.18f && r < 0.28f
            if (r > 0.5f) 0 else if (ring) -1 else hsla(app.hue, 0.7f, 0.35f + 0.3f * (i / side) / side).argb
        }
    }

    // The sample apps with those icons as pictures too.
    private val phone = object : AppCatalog by catalog {
        private val apps = catalog.apps().map { app ->
            val side = 168
            val image = BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB)
            image.setRGB(0, 0, side, side, painted.of(app, side)!!, 0, side)
            app.copy(icon = decodeImage(ByteArrayOutputStream().also { javax.imageio.ImageIO.write(image, "png", it) }.toByteArray()))
        }

        override fun apps() = apps
    }

    /** How many triangles there are on the ring's page, and how many different pictures lie on them. */
    private fun ringOf(pixels: AppPixels): Pair<Int, Int> {
        val (model, window) = open(pixels = pixels, from = phone)
        model.show(IslePage.Apps)
        window.run(1500)
        val drawn = window.window.scene.ops.filterIsInstance<DrawOp.Triangles>()
        return drawn.sumOf { it.count } to drawn.flatMap { op -> op.pictures?.pictures?.take(op.count).orEmpty() }.filterNotNull().distinct().size
    }

    @Test
    fun iconsLieOnTheTilesAsTheyAreWhereTheyCanBeDrawn() {
        val (sharp, pictures) = ringOf(painted)
        val (squares, none) = ringOf(object : AppPixels by painted { override val pictures get() = false })
        assertTrue(pictures >= 3, "$pictures pictures")
        assertEquals(0, none, "before Android 10 they are mosaics")
        assertTrue(sharp < squares - 200, "$sharp and $squares triangles")
    }

    @Test
    fun aTwelveHourClockStaysOnOneLine() {
        val model = IsleModel(catalog, LauncherClock { "12:28 PM" to "Friday, December 25" }, { now }, CalendarDate(2026, 12, 25), kept, kinds = SampleKinds)
        val window = HeadlessWindow(360, 780, 2f, clock = VirtualClock().also { Kpui.uiDispatcher = it }) { IsleView(model) }
        host = window
        window.picture("twelve-hours")
        assertTrue(window.shows("12:28") && window.shows("PM"))
        val clock = window.boundsOf("clock")
        assertTrue(clock.height < 110f && clock.width < 340f, "$clock")
    }

    @Test
    fun picturesOfTheIsland() {
        var (model, window) = open(pixels = painted, from = phone)
        model.minute = 19 * 60 + 5; model.season = IsleSeason.Autumn
        window.picture("island-dusk")
        model.minute = 23 * 60; model.season = IsleSeason.Winter; model.weather = IsleWeather.Snow
        window.picture("island-night")
        model.show(IslePage.Apps)
        window.picture("apps-night")
        model.reset()
        model.season = IsleSeason.Spring
        open(1280, 800).let { (m, w) -> model = m; window = w }
        window.picture("wide-island")
        model.show(IslePage.Studio)
        model.labels = true
        window.picture("wide-studio")
        model.show(IslePage.Apps)
        model.labels = false
        model.minute = 18 * 60 + 40
        window.picture("wide-apps")
        model.show(IslePage.Sky)
        window.run(3000)
        window.picture("wide-sky")
    }

    @Test
    fun theIslandIsWalkedWithTheTabKey() {
        val (model, window) = open()
        fun tab(): String {
            window.window.keyDown(Keys.Tab)
            window.renderFrame()
            return window.window.focused?.key.toString()
        }
        val stops = List(16) { tab() }.distinct()
        assertEquals(
            listOf("clock", "date", "summary") + model.dock.map { "dock-${it.id}" } + listOf("go-island", "go-apps", "go-sky", "go-studio"),
            stops,
        )
        // Enter presses what the focus is on.
        while (tab() != "go-sky") { /* on to the sky */ }
        window.window.keyDown(Keys.Enter)
        window.run(600)
        assertEquals(IslePage.Sky, model.page)
        while (tab() != "go-island") { /* and back */ }
        window.window.keyDown(Keys.Enter)
        window.run(600)
        while (tab() != "dock-${model.dock.first().id}") { /* to the dock */ }
        window.window.keyDown(Keys.Enter)
        window.run(600)
        assertEquals(model.dock.first().id, catalog.launched.last())
        // A tap on the bar still leaves the focus where it was.
        window.click("go-island")
        window.run(600)
        assertEquals("dock-${model.dock.first().id}", window.window.focused?.key.toString())
    }

    /** Every corner of [model]: where it is, where it looks, and its colour before the light. */
    private fun corners(model: Model3D): List<Triple<Point3D, Point3D, Color>> {
        val seen = ArrayList<Triple<Point3D, Point3D, Color>>()
        model.recolored { place, normal, color -> seen.add(Triple(place, normal, color)); color }
        return seen
    }

    // White or, in the shade worked into a model, a pale blue; never a tile's or a plank's red and brown.
    private val Color.isSnow: Boolean get() = green > 140 && blue >= red - 10

    @Test
    fun inWinterSnowLiesOnTheRoofAndNotOnTheFire() {
        val m = IsleMeshes
        // The tiles are red; in winter everything of the roof that looks up is snow.
        fun roof(model: Model3D) = corners(model).filter { (place, normal, _) -> place.y > 0.62f && place.y < 1.1f && normal.y > 0.5f }
        assertTrue(roof(m.house).none { it.third.isSnow })
        assertTrue(roof(m.houseSnowy).isNotEmpty())
        assertTrue(roof(m.houseSnowy).all { it.third.isSnow })
        // The bench's seat is white, the stones round the fire and its logs are as in summer.
        fun atTheFire(place: Point3D) = abs(place.x - m.FireAt.x) < 0.32f && abs(place.z - m.FireAt.z) < 0.32f && place.y < 0.15f
        val seat = corners(m.thingsSnowy).filter { (place, normal, _) -> abs(place.y - 0.21f) < 0.005f && normal.y > 0.9f }
        assertTrue(seat.isNotEmpty() && seat.all { it.third.isSnow })
        assertEquals(corners(m.things).filter { atTheFire(it.first) }.map { it.third }, corners(m.thingsSnowy).filter { atTheFire(it.first) }.map { it.third })
        assertTrue(corners(m.windmillSnowy).any { it.first.y > 1.7f && it.third.isSnow })
        assertTrue(corners(m.lighthouseSnowy).any { it.first.y > 2.8f && it.third.isSnow })
    }

    @Test
    fun aGullsPiecesFitWhereTheyAreTurned() {
        val m = IsleMeshes
        // The body looks along x, with the beak in front; a wing begins on its skin.
        val body = corners(m.gullBody).map { it.first }
        assertTrue(body.maxOf { it.x } > 0.1f && body.minOf { it.x } < -0.1f)
        assertEquals(m.GullShoulder.z, body.maxOf { abs(it.z) }, 0.004f)
        for (wing in 0 until 2) {
            val side = if (wing == 0) 1f else -1f
            // An arm goes from the shoulder, at its origin, out to the wrist, where the hand begins.
            val arm = corners(m.gullArms[wing]).map { it.first.z * side }
            assertEquals(0f, arm.min(), 0.001f)
            assertEquals(m.GULL_ARM, arm.max(), 0.001f)
            val hand = corners(m.gullHands[wing]).map { it.first.z * side }
            assertEquals(0f, hand.min(), 0.001f)
            assertTrue(hand.max() > 0.15f)
            // Both sides of a wing are there: the grey one looks up, the white one down.
            assertTrue(corners(m.gullArms[wing]).any { it.second.y > 0.9f } && corners(m.gullArms[wing]).any { it.second.y < -0.9f })
        }
    }

    @Test
    fun theShoreIsACurveTheMeadowHasNoFacetsAndTheSeaBeginsAtTheBeach() {
        val land = Mesh().also { IsleMeshes.land(it, IsleSeason.Summer, IsleSeason.Summer, 1f) }
        val corners = (0 until land.vertexCount).map { land.position(it) }
        // Along the shore, where the beach has reached the sea's level, the line turns a little at each corner.
        val shore = corners.filter { it.y == IsleMeshes.SEA }.sortedBy { atan2(it.x, it.z) }
        assertTrue(shore.size >= 90, "${shore.size} corners along the shore")
        for (i in shore.indices) {
            val a = shore[i]
            val b = shore[(i + 1) % shore.size]
            val c = shore[(i + 2) % shore.size]
            var turn = abs(atan2(c.x - b.x, c.z - b.z) - atan2(b.x - a.x, b.z - a.z)) * 180f / PI.toFloat()
            if (turn > 180f) turn = 360f - turn
            assertTrue(turn < 12f, "the shore turns by $turn degrees at one corner")
        }
        // Triangles of the meadow share their corners, colour and all: it has no facets.
        assertTrue(land.vertexCount < land.triangleCount, "${land.vertexCount} corners for ${land.triangleCount} triangles")
        val flat = (0 until land.vertexCount).filter { land.position(it).y == 0f && land.color(it).green > land.color(it).red }
        assertTrue(flat.map { land.color(it) }.toSet().size > 20, "the meadow's green changes from place to place")

        // The sea that lies still reaches under the land's edge all round, so nothing shows between beach and water.
        val still = Mesh().also { IsleMeshes.farSea(it, 0f) }
        val under = (0 until still.vertexCount).map { still.position(it) }
        assertTrue(under.all { it.y == IsleMeshes.SEA })
        for (at in shore) {
            assertTrue(under.any { hypot(it.x - at.x, it.z - at.z) < 0.05f && hypot(it.x, it.z) > hypot(at.x, at.z) }, "the sea is under the beach at $at")
        }
        // The sea that is built for every frame moves, but not where it meets the beach or the still sea.
        val sea = Mesh().also { IsleMeshes.sea(it, 3f, 0f, 0.12f, 0f) }
        val water = (0 until sea.vertexCount).map { sea.position(it) }
        assertTrue(water.any { abs(it.y - IsleMeshes.SEA) > 0.03f })
        val far = water.maxOf { hypot(it.x, it.z) }
        assertTrue(water.filter { hypot(it.x, it.z) > far - 0.01f }.all { it.y == IsleMeshes.SEA })
        val spokes = water.groupBy { (atan2(it.x, it.z) * 200f).roundToInt() }
        assertTrue(spokes.size >= 48 && spokes.values.all { spoke -> spoke.minBy { hypot(it.x, it.z) }.y == IsleMeshes.SEA })
        assertTrue(under.any { hypot(it.x, it.z) < far - 0.1f && hypot(it.x, it.z) > far - 1f }, "the still sea begins under the moving one")
    }
}
