package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.BarGround
import dev.kpui.examples.apps.launcher.ClockAlign
import dev.kpui.examples.apps.launcher.ClockSize
import dev.kpui.examples.apps.launcher.LauncherFolder
import dev.kpui.examples.apps.launcher.LauncherSettings
import dev.kpui.examples.apps.launcher.HomeText
import dev.kpui.examples.apps.launcher.IconSize
import dev.kpui.examples.apps.launcher.BadgeStyle
import dev.kpui.examples.apps.launcher.SearchBarPlace
import dev.kpui.examples.apps.launcher.StatusBarSigns
import dev.kpui.examples.apps.launcher.WidgetSpot
import dev.kpui.examples.apps.launcher.DragSource
import dev.kpui.examples.apps.launcher.DrawerOrder
import dev.kpui.examples.apps.launcher.DropSlot
import dev.kpui.examples.apps.launcher.HomeCell
import dev.kpui.examples.apps.launcher.IconShape
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.settings.settingsThemes
import dev.kpui.examples.apps.launcher.LauncherWidgets
import dev.kpui.examples.apps.launcher.SampleWidgets
import dev.kpui.examples.apps.launcher.WidgetInfo
import dev.kpui.examples.apps.launcher.WidgetProvider
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.WallpaperTone
import dev.kpui.examples.apps.launcher.Removal
import dev.kpui.examples.apps.launcher.PostedNotification
import dev.kpui.examples.apps.launcher.PinRequest
import dev.kpui.examples.apps.launcher.PinRequestView
import dev.kpui.examples.apps.launcher.countBadges
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Drives the launcher on a phone-sized [HeadlessWindow] the way a finger would: long presses,
 * double taps and the drags after them go through the window's touch input, as Android's
 * touches do, and wait on the simulated clock; swipes also come as a touch's mouse events.
 */
class LauncherTest {
    private val catalog = SampleCatalog()
    private lateinit var host: HeadlessWindow
    private lateinit var model: LauncherModel
    private val window: Window get() = host.window
    private val staleReads = ArrayList<StaleRead>()

    @BeforeTest
    fun open() {
        Kpui.staleReadCheck = { staleReads.add(it) }
        // The model starts no coroutine (nothing here calls startClock), and the view's long
        // press starts its own once the window has installed its clock.
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" })
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
    }

    @Test
    fun aTwelveHourClockStaysOnOneLine() {
        for ((name, time) in listOf("english" to "12:28 PM", "korean" to "오후 12:28")) {
            host.dispose()
            model = LauncherModel(catalog, LauncherClock { time to "Wednesday, December 2" })
            model.changeSettings { it.copy(clockSize = ClockSize.Large) }
            host = HeadlessWindow(360, 780, clock = VirtualClock()) { LauncherView(model) }
            java.io.File("build/launcher").mkdirs()
            java.io.File("build/launcher/twelve-hours-$name.png").writeBytes(host.renderPng())
            assertTrue(window.shows("12:28"))
            val clock = host.boundsOf("time")
            // One line of the large size, in whichever font: two would be twice as high.
            assertTrue(clock.height < 160f && clock.width < 340f, "$clock")
        }
    }

    @AfterTest
    fun close() {
        host.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    /** Opens the drawer and lets it glide in, so that only the drawer is shown. */
    private fun openDrawer() {
        model.openDrawer()
        settle()
    }

    /** Lets what glides (the drawer, the pages) arrive, and draws the frame after. */
    private fun settle() {
        host.advance(600)
        host.renderPng()
    }

    // A finger on the window's touch input, timed by the simulated clock: the window tells taps,
    // long presses, double taps, drags and scrolls apart as on a phone.
    private val nowMillis: Long get() = host.timeNanos / 1_000_000L
    private fun fingerDown(x: Float, y: Float, sharedWith: Any? = null) = window.touchDown(0, x, y, nowMillis, sharedWith)
    private fun fingerMove(x: Float, y: Float) = window.touchMove(0, x, y, nowMillis)
    private fun fingerUp(x: Float, y: Float) = window.touchUp(0, x, y, nowMillis)

    /** Keeps the finger still until the long press: the window checks for it before a frame. */
    private fun holdFinger() {
        host.advance(600)
        host.renderPng()
    }

    /** A finger's tap, a moment after the last one. */
    private fun tap(x: Float, y: Float) {
        host.advance(50)
        fingerDown(x, y)
        fingerUp(x, y)
    }

    private fun centerOf(id: String): Point {
        val b = window.boundsOf(id)
        return Point(b.x + b.width / 2, b.y + b.height / 2)
    }

    @Test
    fun theMadeUpAppsHaveSignsAndColoursOfTheirOwn() {
        val apps = catalog.apps()
        assertTrue(apps.all { it.sign != null }, "each has a sign")
        assertEquals(apps.size, apps.map { it.sign }.toSet().size, "no two share one")

        // What stands side by side or one above the other is far apart in colour.
        val shown = apps.mapNotNull { app -> window.find { it.key == app.id }.firstOrNull()?.let { app to it.bounds } }
        assertTrue(shown.size >= 12, "the home screen and the dock: ${shown.size}")
        fun apart(a: Float, b: Float) = kotlin.math.abs(a - b).let { minOf(it, 360f - it) }
        for ((a, at) in shown) for ((b, other) in shown) {
            if (a === b) continue
            val beside = kotlin.math.abs(at.y - other.y) < 4f && kotlin.math.abs(at.x - other.x) < at.width * 1.5f
            val above = kotlin.math.abs(at.x - other.x) < 4f && kotlin.math.abs(at.y - other.y) < at.height * 1.5f
            if (beside || above) assertTrue(apart(a.hue, b.hue) >= 30f, "${a.label} and ${b.label} are neighbours")
        }

        // The tiles show the signs: no initial is left on one, and each has its drawing.
        val ops = host.renderFrame().ops
        val drawn = ops.filterIsInstance<DrawOp.Vector>().filter { it.stroke != null }
        for ((app, at) in shown) {
            assertTrue(window.find { it.text == app.label.take(1) && !it.bounds.intersect(at).isEmpty }.isEmpty(), "${app.label} shows a letter")
            assertTrue(drawn.any { at.contains(Point(it.x + 1f, it.y + 1f)) }, "${app.label} has no sign")
        }

        // A white sign stands 3:1 against the brightest of its tile, the yellow and green ones too.
        // The sign is in the middle half, so the ring around it is the tile alone.
        val picture = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(host.renderPng()))
        val scale = picture.width / 390f
        val quads = ops.filterIsInstance<DrawOp.Quad>()
        fun tileOf(at: Rect) = quads.first { it.fill != null && it.bounds.width == it.bounds.height && it.bounds.width > 40f && at.contains(it.bounds.center) }.bounds
        fun luminance(argb: Int): Double {
            fun channel(shift: Int) = ((argb shr shift and 0xFF) / 255.0).let { if (it <= 0.04045) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }
        for ((app, at) in shown) {
            val tile = tileOf(at)
            var brightest = 0.0
            for (step in 0 until 40) {
                // Along the tile's diagonal from its bright corner, outside the sign and inside the round corner.
                val along = 0.16f + 0.08f * step / 40f
                val x = ((tile.x + tile.width * along) * scale).toInt()
                val y = ((tile.bottom - tile.height * along) * scale).toInt()
                brightest = maxOf(brightest, luminance(picture.getRGB(x, y)))
            }
            val contrast = 1.05 / (brightest + 0.05)
            assertTrue(contrast >= 3.0, "${app.label}'s sign on its tile: $contrast")
        }

        // A tile takes a little of the drop: its top right corner is half as round as the others.
        val mail = shown.first { it.first.label == "Mail" }.second
        fun tile() = host.renderFrame().ops.filterIsInstance<DrawOp.Quad>().first { it.fill != null && it.bounds.width == it.bounds.height && it.bounds.width > 40f && mail.contains(it.bounds.center) }
        val cut = tile().radii
        assertEquals(cut.topLeft, cut.bottomRight)
        assertEquals(cut.topLeft / 2f, cut.topRight, 0.01f)
        // A shape the user picked stays as picked.
        model.changeSettings { it.copy(iconShape = IconShape.Round) }
        val round = tile().radii
        assertEquals(round.topLeft, round.topRight)
    }

    @Test
    fun aPinnedShortcutGoesOnTheFirstFreeCellAndStarts() {
        val store = MemoryStore()
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        val firstFree = model.pages[0].withIndex().first { (i, id) -> id == null && i >= LauncherModel.WIDGET_ROWS * LauncherModel.COLUMNS }.index

        // Chrome's "Add to home screen", said yes to: the launcher hears of it when it comes back.
        val pin = catalog.pin("Plant quiz")
        model.refreshPins()
        host.renderPng()
        assertEquals(pin.id, model.pages[0][firstFree])
        assertTrue(model.isOnHome(pin))
        assertTrue(window.boundsOf(pin.id).width > 0f)
        assertTrue(model.visibleApps.none { model.isPin(it.id) }, "a shortcut is no app of the drawer")

        window.click(pin.id)
        assertEquals(listOf(pin.id), catalog.launched)

        // Asking again places nothing twice, and a new launcher finds it where it was.
        model.refreshPins()
        assertEquals(1, model.pages.sumOf { page -> page.count { it == pin.id } })
        val again = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)
        assertEquals(pin.id, again.pages[0][firstFree])
    }

    @Test
    fun aPinMovesLikeAnAppAndTakingItOffUnpinsIt() {
        val pin = catalog.pin("Plant quiz")
        model.refreshPins()
        // Into the dock, where room was made: still pinned.
        model.toggleDock(model.dock.last())
        model.toggleDock(pin)
        assertTrue(model.isInDock(pin))
        assertTrue(model.isOnHome(pin), "the dock holds a copy, the page keeps its own")
        assertEquals(emptyList(), catalog.unpinned)
        // Out of the dock again: the page still has it, and it stays pinned.
        model.toggleDock(pin)
        assertFalse(model.isInDock(pin))
        assertTrue(model.isOnHome(pin))
        assertEquals(emptyList(), catalog.unpinned)

        // The edit mode's minus asks first, and says that only the shortcut goes.
        model.startEditing()
        model.askRemoval(Removal.App(pin.id, pin.label))
        host.renderPng()
        assertTrue(window.boundsOf("removal-confirm").width > 0f)
        window.click("removal-confirm")
        host.renderPng()
        assertFalse(model.isOnHome(pin))
        assertEquals(listOf(pin.id), catalog.unpinned)
        // It does not come back.
        model.refreshPins()
        assertFalse(model.isOnHome(pin))
    }

    @Test
    fun aPinItsAppRemovedLeavesTheHomeScreen() {
        val pin = catalog.pin("Plant quiz")
        model.refreshPins()
        model.toggleDock(pin)
        catalog.pinned.clear()
        model.refresh()
        assertFalse(model.isInDock(pin))
        assertFalse(model.isOnHome(pin))
        // The platform dropped it itself: nothing to tell it.
        assertEquals(emptyList(), catalog.unpinned)
    }

    @Test
    fun pinsStayWhileThePlatformDoesNotSayWhichThereAre() {
        val store = MemoryStore()
        val clock = LauncherClock { "09:41" to "Wednesday, 2 December" }
        val first = LauncherModel(catalog, clock, store = store)
        val pin = catalog.pin("Plant quiz")
        first.refreshPins()
        val cell = first.pages[0].indexOf(pin.id)
        assertTrue(cell >= 0)

        // Opened while another app is the home app: Android tells it nothing about pins.
        catalog.pinsKnown = false
        val second = LauncherModel(catalog, clock, store = store)
        second.refreshPins()
        assertEquals(pin.id, second.pages[0][cell])
        second.addToHome(catalog.apps().first { !second.isOnHome(it) && !second.isInDock(it) })
        assertEquals(pin.id, LauncherModel(catalog, clock, store = store).pages[0][cell], "saved with the rest")
        assertEquals(emptyList(), catalog.unpinned)
    }

    @Test
    fun thePinRequestAnswersOnce() {
        val request = PinRequest(LauncherApp("pin:new", "Plant quiz", 120f), "Chrome")
        val presses: List<Pair<(Window) -> Unit, Boolean>> = listOf(
            { w: Window -> w.clickText("Add"); Unit } to true,
            { w: Window -> w.clickText("Cancel"); Unit } to false,
            // Beside the card, as on Android's dialogs.
            { w: Window -> w.mouseDown(10f, 10f); w.mouseUp(10f, 10f); Unit } to false,
            { w: Window -> w.back(); Unit } to false,
        )
        for ((press, expected) in presses) {
            val answers = ArrayList<Boolean>()
            val dialog = HeadlessWindow(390, 800, clock = VirtualClock()) { PinRequestView(request) { answers.add(it) } }
            dialog.renderPng()
            assertTrue(dialog.window.shows("From Chrome"))
            press(dialog.window)
            dialog.renderPng()
            dialog.window.clickText("Add")
            assertEquals(listOf(expected), answers)
            dialog.dispose()
        }
    }

    @Test
    fun aSwipeUpOpensTheDrawerAndBackClosesIt() {
        assertTrue(window.shows("09:41"))
        fingerDown(195f, 500f)
        fingerMove(195f, 470f)
        host.renderPng()
        assertFalse(model.drawerOpen, "30 px is not a swipe yet")
        assertTrue(window.shows("09:41"), "the home screen fades only as the finger goes on")
        fingerMove(195f, 340f)
        host.renderPng()
        assertTrue(window.shows("Search apps"), "the drawer follows the finger")
        assertFalse(window.shows("09:41"), "and the home screen is gone under it")
        fingerMove(195f, 330f)
        fingerUp(195f, 330f)
        settle()
        assertTrue(model.drawerOpen)
        assertTrue(window.shows("Search apps"))
        assertFalse(window.shows("09:41"), "once it is open, the home screen goes")

        assertTrue(window.back())
        host.renderPng()
        assertFalse(model.drawerOpen)
        // renderPng plays the glide to its end; the drawer is still there, but nothing of it shows.
        assertTrue(model.drawerMoving, "it glides out")
        assertFalse(window.shows("Search apps"), "and an invisible drawer is not drawn")
        settle()
        assertTrue(window.shows("09:41"))
        assertFalse(window.shows("Search apps"))
    }

    @Test
    fun aDrawerOnItsWayOutTakesNoTaps() {
        fun keys() = window.find { it.key is String && it.isVisible }.map { it.key!! }
        val home = keys()
        openDrawer()
        val onlyInDrawer = keys().first { it !in home }
        val inDrawer = window.boundsOf("sample.browser")
        assertTrue(window.back())
        host.advance(50)
        assertTrue(host.shows("Search apps"), "it still fades")
        val error = assertFailsWith<NoSuchElementException> { host.click(onlyInDrawer) }
        assertTrue("inert" in error.message!!, error.message)
        // A tap where an app still shows opens nothing.
        host.click(inDrawer.center.x, inDrawer.center.y)
        assertEquals(emptyList<String>(), catalog.launched)
    }

    @OptIn(InternalKpuiApi::class)
    @Test
    fun pullingAndOpeningTheDrawerBuildNoAppsAgain() {
        val rendered = ArrayList<Int>()
        window.onFrameStats = { rendered.add(it.viewsRendered) }
        fingerDown(195f, 500f)
        fingerMove(195f, 400f)
        host.renderPng()
        fingerMove(195f, 300f)
        host.renderPng()
        fingerUp(195f, 300f)
        settle()
        assertTrue(model.drawerOpen)
        assertTrue(window.shows("Search apps"))
        // Only the launcher's root, which moves the home screen and the drawer: their contents
        // are views of their own whose data did not change.
        assertTrue(rendered.all { it <= 1 }, "views rendered per frame: $rendered")

        rendered.clear()
        model.search("ma")
        host.renderPng()
        assertTrue(rendered.max() > 1, "a search renders the drawer's apps: $rendered")
    }

    @Test
    fun aSwipeDownOnTheHomeScreenPullsDownTheNotifications() {
        fingerDown(195f, 300f)
        fingerMove(195f, 330f)
        assertEquals(emptyList<String>(), catalog.launched, "30 px is no swipe yet")
        fingerMove(195f, 400f)
        fingerMove(195f, 500f)
        fingerUp(195f, 500f)
        host.renderPng()
        assertEquals(listOf("notifications"), catalog.launched, "once per swipe")
        assertFalse(model.drawerOpen)

        // Not in the edit mode, where a finger moves apps around.
        model.startEditing()
        host.renderPng()
        fingerDown(195f, 300f)
        fingerMove(195f, 450f)
        fingerUp(195f, 450f)
        host.renderPng()
        assertEquals(listOf("notifications"), catalog.launched)
    }

    @Test
    fun aShortPullLetsTheDrawerGlideBack() {
        fingerDown(195f, 500f)
        fingerMove(195f, 460f)
        fingerMove(195f, 440f)
        fingerUp(195f, 440f)
        host.renderPng()
        assertFalse(model.drawerOpen)
        settle()
        assertFalse(window.shows("Search apps"))
    }

    @Test
    fun aPullThatTheSystemTakesAwayLetsTheDrawerGlideBack() {
        // Half the way up, then Android cancels the touch (a widget under the finger kept it):
        // the home screen stayed half faded until the drawer was opened once.
        fingerDown(195f, 500f)
        fingerMove(195f, 440f)
        fingerMove(195f, 330f)
        host.renderPng()
        assertTrue(window.shows("Search apps"), "the drawer follows the finger")
        window.touchCancel()
        settle()
        assertFalse(model.drawerOpen)
        assertFalse(window.shows("Search apps"))
        assertTrue(window.shows("09:41"))
        assertEquals(emptyList(), catalog.launched)
    }

    /** The window's simulated time in milliseconds, which a finger's touches carry. */
    private val now: Long get() = host.timeNanos / 1_000_000L

    /**
     * A finger that goes [dy] from [x], [y] in [steps] steps of [stepMillis] each and lifts
     * with the last, or stops there and lifts [pause] ms later.
     */
    private fun flick(x: Float, y: Float, dy: Float, steps: Int = 4, stepMillis: Long = 10, pause: Long = 0) {
        val t = now
        window.touchDown(0, x, y, t)
        val moves = if (pause > 0) steps else steps - 1
        for (k in 1..moves) window.touchMove(0, x, y + dy * k / steps, t + stepMillis * k)
        window.touchUp(0, x, y + dy, t + stepMillis * steps + pause)
    }

    @Test
    fun aShortFastFlickUpOpensTheDrawerAndASlowOneDoesNot() {
        // 40 px, an eighth of the pull: by distance this is too short.
        flick(195f, 500f, -40f, pause = 300)
        settle()
        assertFalse(model.drawerOpen, "held still before lifting, it falls back")

        flick(195f, 500f, -40f)
        assertTrue(model.drawerOpen, "a flick of 1000 px a second opens it")
        settle()
        assertTrue(window.shows("Search apps"))
        assertFalse(window.shows("09:41"))

        // A flick of 4000 px a second: the drawer goes on as fast, twelve times its way a second.
        assertTrue(window.back())
        settle()
        flick(195f, 500f, -60f, steps = 3, stepMillis = 5)
        assertTrue(model.drawerOpen)
        assertTrue(model.drawerSpeed > 8f, "speed: ${model.drawerSpeed}")
        settle()
        assertFalse(model.drawerMoving, "it has arrived by then")
    }

    @Test
    fun theDrawerGoesOnAsFastAsTheFingerThatLetItGo() {
        // Pulled 160 of the 320 or so pixels at 625 a second, 5 a frame.
        fun shift() = window.boundsOf("search").y - 12f
        host.renderFrame()
        fingerDown(195f, 600f)
        for (step in 1..32) {
            host.advance(8)
            fingerMove(195f, 600f - step * 5f)
            host.renderFrame()
        }
        val pulled = shift()
        fingerUp(195f, 440f)
        assertTrue(model.drawerOpen)
        val steps = ArrayList<Float>()
        var last = pulled
        repeat(60) {
            host.advance(8)
            host.renderFrame()
            steps.add(last - shift())
            last = shift()
        }
        // The drawer slides 72 px over the pull, a little more than one of them a frame. A glide
        // of a fixed 240 ms stood still for a frame and then began three times as fast.
        val finger = 5f * 72f / (host.height * 0.4f)
        assertTrue(steps[0] in finger * 0.8f..finger * 2.2f, "from $finger a frame: $steps")
        assertTrue(steps.all { it >= 0f }, "it never swings back: $steps")
        assertEquals(0f, shift(), 0.1f)
    }

    @Test
    fun aDrawerOpenedByATapForgetsTheLastFingersSpeed() {
        flick(195f, 500f, -60f, steps = 3, stepMillis = 5)
        settle()
        assertTrue(window.back())
        settle()
        assertEquals(0f, model.drawerSpeed)
        openDrawer()
        assertEquals(0f, model.drawerSpeed)
    }

    @Test
    fun aShortFastFlickDownClosesTheDrawer() {
        openDrawer()
        val start = centerOf("sample.maps")
        flick(start.x, start.y, 40f)
        settle()
        assertFalse(model.drawerOpen)
        assertTrue(window.shows("09:41"))
        assertNull(model.menu)
        assertEquals(emptyList(), catalog.launched)
    }

    @Test
    fun theDrawerSettlesTheWayTheFingerFlicks() {
        // Up past the turn, then back down fast: it falls closed although it came far enough.
        val t = now
        window.touchDown(0, 195f, 500f, t)
        window.touchMove(0, 195f, 440f, t + 40)
        window.touchMove(0, 195f, 380f, t + 80)
        host.renderPng()
        window.touchMove(0, 195f, 390f, t + 200)
        window.touchMove(0, 195f, 400f, t + 210)
        window.touchMove(0, 195f, 410f, t + 220)
        window.touchUp(0, 195f, 420f, t + 230)
        assertFalse(model.drawerOpen)
        settle()
        assertFalse(window.shows("Search apps"))

        // A finger that rested before it lifted gives it no speed.
        flick(195f, 500f, -200f, steps = 10, pause = 300)
        assertTrue(model.drawerOpen, "far enough, by distance")
        assertEquals(0f, model.drawerSpeed, 0.001f)
        settle()
        assertFalse(model.drawerMoving)
    }

    @Test
    fun aSwipeDownClosesTheDrawer() {
        openDrawer()
        // Starting on an app, as a finger would: the press must not become a launch or a menu.
        val start = centerOf("sample.maps")
        fingerDown(start.x, start.y)
        fingerMove(start.x, start.y + 40f)
        host.renderPng()
        assertTrue(model.drawerOpen, "40 px is not a swipe yet")
        fingerMove(start.x, start.y + 120f)
        fingerUp(start.x, start.y + 120f)
        settle()
        assertFalse(model.drawerOpen)
        assertTrue(window.shows("09:41"))
        assertNull(model.menu)
        assertEquals(emptyList(), catalog.launched)
    }

    @Test
    fun theDrawerShowsItsAppsOnPagesThatASwipeTurns() {
        // Four rows of four: the 24 sample apps take two pages.
        host.resize(390, 500)
        openDrawer()
        assertEquals(0, model.drawerPage)
        assertTrue(window.shows("Browser"))
        assertFalse(window.shows("Terminal"), "Terminal is on the second page")
        assertTrue(window.boundsOf("drawer-dot-1").width > 0f)

        fingerDown(300f, 250f)
        fingerMove(260f, 250f)
        fingerMove(100f, 250f)
        fingerUp(100f, 250f)
        settle()
        assertEquals(1, model.drawerPage)
        assertTrue(window.shows("Terminal"))
        assertFalse(window.shows("Browser"))
        assertTrue(model.drawerOpen)
        assertEquals(emptyList(), catalog.launched)

        // A swipe up does nothing; a search starts at the first page.
        fingerDown(195f, 400f)
        fingerMove(195f, 150f)
        fingerUp(195f, 150f)
        settle()
        assertTrue(model.drawerOpen)
        model.search("t")
        assertEquals(0, model.drawerPage)
    }

    @Test
    fun aSwipeTurnsTheDrawerFromThePageShownWhenTheWindowGrewAndLeftFewerPages() {
        // Two rows of four: the 24 sample apps take three pages.
        host.resize(390, 300)
        openDrawer()
        model.showDrawerPage(2)
        settle()
        assertTrue(window.shows("Terminal"))
        // Four rows: two pages, and the drawer shows the last, which is the second now.
        host.resize(390, 500)
        settle()
        assertTrue(window.shows("Terminal"))
        assertFalse(window.shows("Browser"))

        fingerDown(100f, 250f)
        fingerMove(140f, 250f)
        fingerMove(300f, 250f)
        fingerUp(300f, 250f)
        settle()
        assertTrue(window.shows("Browser"), "one swipe back shows the first page")
        assertEquals(0, model.drawerPage)

        // Moving an app about the drawer at the screen's side turns from the page shown too.
        model.changeSettings { it.copy(drawerOrder = DrawerOrder.Custom) }
        model.showDrawerPage(5)
        settle()
        val weather = model.apps.first { it.label == "Weather" }
        model.startDrag(weather, DragSource.Drawer, Point(200f, 200f))
        model.dragToDrawerPage(-1, 2)
        assertEquals(0, model.drawerPage)
        model.cancelDrag()
    }

    @Test
    fun theTimeOpensTheClockAndTheDateTheCalendar() {
        window.clickText("09:41")
        window.clickText("Wednesday, 2 December")
        assertEquals(listOf("clock", "calendar"), catalog.launched)

        // Beside the time is wallpaper: a tap there opens nothing.
        val time = window.boundsOf("time")
        window.mouseDown(time.x + time.width + 40f, time.y + 10f)
        window.mouseUp(time.x + time.width + 40f, time.y + 10f)
        assertEquals(2, catalog.launched.size)
    }

    @Test
    fun aSwipeUpThatStartsOnTheClockOpensOnlyTheDrawer() {
        val time = centerOf("time")
        fingerDown(time.x, time.y)
        fingerMove(time.x, time.y - 100f)
        fingerUp(time.x, time.y - 100f)
        host.renderPng()
        assertTrue(model.drawerOpen)
        assertEquals(emptyList(), catalog.launched)
    }

    @Test
    fun aTapLaunchesTheAppAndTheLauncherComesBackHome() {
        window.clickText("All apps")
        settle()
        window.click("sample.maps")
        host.renderPng()
        assertEquals(listOf("sample.maps"), catalog.launched)
        assertTrue(model.drawerOpen, "the drawer stays until the app covers it, or the home screen would flash")
        settle()
        assertFalse(model.drawerOpen, "with nothing covering it, it closes after a moment")
    }

    @Test
    fun leavingTheLauncherBringsItBackAsItWasLeftOutOfTheEditMode() {
        model.addPage()
        model.startEditing()
        model.showPage(1)
        model.leave()
        host.renderPng()
        assertEquals(1, model.page, "the page an app was started from")
        assertFalse(model.editing)
        val dock = window.boundsOf("dock-slot-0").x
        settle()
        assertEquals(dock, window.boundsOf("dock-slot-0").x, "at once, with nothing gliding")

        // From the drawer: back in the drawer, at its page, at once; the home button then goes home.
        openDrawer()
        model.showDrawerPage(1)
        model.leave()
        host.renderPng()
        settle()
        assertTrue(model.drawerOpen, "the drawer an app was started from is still open")
        assertEquals(1, model.drawerPage)
        model.goHome()
        settle()
        assertFalse(model.drawerOpen)
        assertEquals(0, model.page)
        // Opened again, the drawer shows the page it showed last.
        openDrawer()
        assertEquals(1, model.drawerPage)

        // A search ends with leaving, and so does its page.
        model.search("ma")
        model.leave()
        assertEquals("", model.query)
        assertEquals(0, model.drawerPage)
    }

    @Test
    fun theSearchFiltersAndEnterLaunchesTheFirstMatch() {
        openDrawer()
        window.clickText("Search apps")
        window.textInput("cal")
        host.renderPng()
        assertTrue(window.shows("Calculator"))
        assertTrue(window.shows("Calendar"))
        assertFalse(window.shows("Maps"))
        window.keyDown(Keys.Enter)
        assertEquals(listOf("sample.calculator"), catalog.launched)
        settle()
        assertEquals("", model.query, "the drawer forgets the search when it closes")
    }

    @Test
    fun aLongPressOpensTheMenuWithoutLaunchingAndPinsTheAppToTheDock() {
        // The dock starts full, so make room first.
        model.toggleDock(model.dock.last())
        openDrawer()
        val maps = centerOf("sample.maps")
        fingerDown(maps.x, maps.y)
        holdFinger()
        fingerUp(maps.x, maps.y)
        host.renderPng()
        assertTrue(window.shows("Add to dock"))
        assertEquals(emptyList(), catalog.launched)

        window.clickText("Add to dock")
        host.renderPng()
        assertNull(model.menu)
        assertEquals(
            listOf("sample.phone", "sample.messages", "sample.browser", "sample.camera", "sample.maps"),
            model.dockIds,
        )
    }

    @Test
    fun theBarsFollowTheWallpaperOnTheHomeScreenAndStayLightOverTheDrawer() {
        assertEquals(true, window.contentIsDark, "a dark wallpaper wants light icons")

        model.wallpaperTone = WallpaperTone.Light
        host.renderPng()
        assertEquals(false, window.contentIsDark, "a light one dark icons")
        assertTrue(window.shows("09:41"))

        // The drawer darkens the wallpaper, whatever it is.
        openDrawer()
        assertEquals(true, window.contentIsDark)
        model.closeDrawer()
        host.renderPng()
        assertEquals(false, window.contentIsDark)

        // Dark text on a light wallpaper needs no shadow.
        assertTrue(window.scene.ops.none { it is DrawOp.GlyphShadow })

        // A wallpaper that does not say gets light text and icons, with a shadow under the
        // text instead of a shade over the wallpaper.
        model.wallpaperTone = WallpaperTone.Unknown
        host.renderPng()
        assertEquals(true, window.contentIsDark)
        assertTrue(window.scene.ops.any { it is DrawOp.GlyphShadow })
    }

    @Test
    fun eachBarFollowsItsOwnPartOfTheWallpaper() {
        // A dark picture as a whole, with a white sky.
        model.wallpaperTone = WallpaperTone.Dark
        model.behindStatusBar = BarGround.Light
        model.behindButtons = BarGround.Dark
        assertTrue(model.darkSigns)
        assertFalse(model.darkButtons)
        host.renderPng()
        assertEquals(false, window.contentIsDark)

        // And the other way round.
        model.wallpaperTone = WallpaperTone.Light
        model.behindStatusBar = BarGround.Dark
        model.behindButtons = BarGround.Light
        assertFalse(model.darkSigns)
        assertTrue(model.darkButtons)

        // The drawer darkens both.
        model.openDrawer()
        assertFalse(model.darkSigns || model.darkButtons)
    }

    @Test
    fun theTextsColourIsTheUsersWhereTheWallpaperSaysNothing() {
        // Samsung's live wallpapers report no colours: white text, also on a light pink one.
        model.wallpaperTone = WallpaperTone.Unknown
        host.renderPng()
        assertEquals(true, window.contentIsDark)

        model.startEditing()
        model.openSettings()
        settle()
        host.scrollSettingsTo("home-text-dark")
        window.click("home-text-dark")
        model.closeSettings()
        model.stopEditing()
        settle()
        assertEquals(WallpaperTone.Bright, model.homeTone)
        assertEquals(false, window.contentIsDark, "the signs follow while nothing else is known about the bar")
        assertEquals(HomeText.Dark, LauncherSettings.of(model.settings.toMap()).homeText)

        // A wallpaper that is known to be light keeps its plain dark text.
        model.wallpaperTone = WallpaperTone.Light
        assertEquals(WallpaperTone.Light, model.homeTone)
        // White against the wallpaper's word has the stronger shadow.
        model.changeSettings { it.copy(homeText = HomeText.White) }
        assertEquals(WallpaperTone.Unknown, model.homeTone)
        model.wallpaperTone = WallpaperTone.Dark
        assertEquals(WallpaperTone.Dark, model.homeTone)
        assertEquals(HomeText.Auto, LauncherSettings.of(mapOf("home-text" to "pink")).homeText)
    }

    @Test
    fun whiteSignsGetAShadeOnlyWhereTheyMayNotBeReadable() {
        // Seldom known, since Android shows the picture only to apps that may manage all files.
        for (tone in listOf(WallpaperTone.Dark, WallpaperTone.Unknown)) {
            model.wallpaperTone = tone
            assertTrue(model.shadesStatusBar, "$tone")
        }
        model.wallpaperTone = WallpaperTone.Light
        assertFalse(model.shadesStatusBar, "dark signs on a light picture")
        model.behindStatusBar = BarGround.Uneven
        assertTrue(model.shadesStatusBar)
        model.ownStatusBar = true
        assertFalse(model.shadesStatusBar, "kpui's own bar brings its shade")
        model.ownStatusBar = false
        model.behindStatusBar = BarGround.Dark
        assertFalse(model.shadesStatusBar)
    }

    @Test
    fun theUserCanPickTheStatusBarsColourWhereTheWallpaperTellsNothing() {
        val store = MemoryStore()
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        // A light pink live wallpaper, of which Android says nothing.
        model.wallpaperTone = WallpaperTone.Unknown
        assertFalse(model.darkSigns)
        model.startEditing()
        model.openSettings()
        settle()
        host.scrollSettingsTo("status-bar-signs-dark")
        window.click("status-bar-signs-dark")
        assertFalse(model.darkSigns, "the settings' page is dark")
        model.closeSettings()
        model.stopEditing()
        settle()
        assertTrue(model.darkSigns)
        assertFalse(model.shadesStatusBar, "dark signs need no shade")
        assertFalse(model.darkButtons, "the buttons lie on another part of the picture")
        openDrawer()
        assertFalse(model.darkSigns, "the drawer is dark as well")
        model.closeDrawer()

        // White is kept on a light picture too, with the shade that makes it readable.
        model.wallpaperTone = WallpaperTone.Light
        model.changeSettings { it.copy(statusBarSigns = StatusBarSigns.White) }
        assertFalse(model.darkSigns)
        assertTrue(model.shadesStatusBar)
        assertEquals(StatusBarSigns.White, LauncherSettings.of(LauncherLayout.parse(store.load())!!.settings).statusBarSigns)
        assertEquals(StatusBarSigns.Auto, LauncherSettings.of(mapOf("status-bar-signs" to "pink")).statusBarSigns)
    }

    @Test
    fun theShadeOverTheSystemsWallpaperEndsJustBelowTheStatusBar() {
        val before = SystemAppearance.safeArea
        SystemAppearance.safeArea = Edges(34f, 0f, 48f, 0f)
        try {
            val home = HeadlessWindow(390, 800) { LauncherView(model, systemWallpaper = true) }
            fun shades() = home.window.scene.ops.filterIsInstance<DrawOp.Quad>().filter { it.fill is LinearGradient && it.bounds.y == 0f }.map { it.bounds }
            home.renderPng()
            // A quarter more than the bar, on whole pixels.
            assertEquals(listOf(Rect(0f, 0f, 390f, 43f)), shades())
            model.behindStatusBar = BarGround.Dark
            home.renderPng()
            assertEquals(emptyList(), shades())
            home.dispose()
        } finally {
            SystemAppearance.safeArea = before
        }
    }

    @Test
    fun eachHalfOfTheStripBehindABarCounts() {
        assertEquals(BarGround.Light, BarGround.of(0.9, 0.5))
        assertEquals(BarGround.Dark, BarGround.of(0.0, 0.1))
        assertEquals(BarGround.Uneven, BarGround.of(0.9, 0.05))
        assertEquals(BarGround.Uneven, BarGround.of(0.25, 0.25), "in between")
    }

    private fun openMenuOn(id: String) {
        val at = centerOf(id)
        window.mouseDown(at.x, at.y, MouseButton.Right)
        window.mouseUp(at.x, at.y, MouseButton.Right)
        host.renderPng()
    }

    @Test
    fun theMenuListsTheAppsShortcutsAndStartsOne() {
        openDrawer()
        openMenuOn("sample.maps")
        // Maps has five; the menu shows the first four, then the app's own entries.
        for (label in listOf("Home", "Work", "Saved places", "Share location", "App info")) {
            assertTrue(window.shows(label), label)
        }
        assertFalse(window.shows("Offline maps"))

        window.clickText("Work")
        settle()
        assertEquals(listOf("sample.maps#work"), catalog.launched)
        assertNull(model.menu)
        assertFalse(model.drawerOpen, "coming back shows the home screen, as after launching an app")
    }

    @Test
    fun onlyAppsTheUserInstalledCanBeUninstalled() {
        openDrawer()
        openMenuOn("sample.camera")
        assertTrue(window.shows("Take a selfie"))
        assertFalse(window.shows("Uninstall"), "the camera came with the phone")
        assertTrue(window.back())
        host.renderPng()

        openMenuOn("sample.weather")
        assertFalse(window.shows("Take a selfie"), "the shortcuts are the menu's app's")
        window.clickText("Uninstall")
        host.renderPng()
        assertEquals(listOf("sample.weather"), catalog.uninstalled)
        assertNull(model.menu)
    }

    @Test
    fun aFullDockTakesNoMoreApps() {
        openDrawer()
        val maps = centerOf("sample.maps")
        window.mouseDown(maps.x, maps.y, MouseButton.Right)
        window.mouseUp(maps.x, maps.y, MouseButton.Right)
        host.renderPng()
        assertTrue(window.shows("Dock is full"))
        assertFalse(window.shows("Add to dock"))
        val before = model.dockIds
        window.clickText("Dock is full")
        host.renderPng()
        assertEquals(before, model.dockIds, "a disabled entry does nothing")
        model.toggleDock(model.apps.first { it.id == "sample.maps" })
        assertEquals(before, model.dockIds, "nor does the model push an app out")
    }

    @Test
    fun theDockIsSavedAndComesBack() {
        val store = MemoryStore()
        val clock = LauncherClock { "09:41" to "Wednesday, 2 December" }
        val first = LauncherModel(catalog, clock, store = store)
        first.toggleDock(first.apps.first { it.id == "sample.phone" })
        first.toggleDock(first.apps.first { it.id == "sample.maps" })
        val expected = listOf("sample.messages", "sample.browser", "sample.camera", "sample.music", "sample.maps")
        assertEquals(expected, first.dockIds)

        val second = LauncherModel(catalog, clock, store = store)
        assertEquals(expected, second.dockIds)
    }

    @Test
    fun anEmptiedDockStaysEmpty() {
        val store = MemoryStore()
        val clock = LauncherClock { "09:41" to "Wednesday, 2 December" }
        val first = LauncherModel(catalog, clock, store = store)
        for (app in first.dock) first.toggleDock(app)
        assertEquals(emptyList(), LauncherModel(catalog, clock, store = store).dockIds)
    }

    @Test
    fun aBrokenOrForeignLayoutFallsBackToTheDefaultDock() {
        val clock = LauncherClock { "09:41" to "Wednesday, 2 December" }
        val default = LauncherModel(catalog, clock).dockIds
        for (text in listOf("", "garbage", "kpui-launcher\ndock a", "other 1\ndock sample.maps", "kpui-launcher 1\n")) {
            assertEquals(default, LauncherModel(catalog, clock, store = MemoryStore(text)).dockIds, "for \"$text\"")
        }
        // A newer layout with keys this launcher does not know still gives its dock.
        val newer = "kpui-launcher 7\npages 2\ndock sample.maps sample.notes\n"
        assertEquals(listOf("sample.maps", "sample.notes"), LauncherModel(catalog, clock, store = MemoryStore(newer)).dockIds)
    }

    @Test
    fun uninstalledAppsLeaveTheDock() {
        val apps = SampleCatalog()
        var gone = setOf<String>()
        val shrinking = object : AppCatalog by apps {
            override fun apps() = apps.apps().filter { it.id !in gone }
        }
        val store = MemoryStore("kpui-launcher 1\ndock sample.phone sample.unknown sample.maps\n")
        val m = LauncherModel(shrinking, LauncherClock { "09:41" to "today" }, store = store)
        assertEquals(listOf("sample.phone", "sample.maps"), m.dockIds, "an id no app has is dropped on load")

        gone = setOf("sample.phone")
        m.refresh()
        assertEquals(listOf("sample.maps"), m.dockIds)
        assertEquals(listOf("sample.maps"), LauncherLayout.parse(store.load())?.dock, "and saved without it")
    }

    /** As after an update of a package that has one activity less: its others are all still there. */
    @Test
    fun anAppThatIsGoneLeavesItsCellFreeAndItsFolder() {
        // Two of them: an app in a folder has no cell of its own beside it.
        val gone = "sample.unknown"
        val inFolder = "sample.unknown-too"
        val text = "kpui-launcher 3\ndock sample.phone $gone\npage sample.mail $gone sample.maps folder:1\nwidgets\n" +
            "folder folder:1 n:Day sample.clock $inFolder sample.notes\n"
        val home = listOf("sample.mail", null, "sample.maps", "folder:1")

        val store = MemoryStore(text)
        val m = LauncherModel(catalog, LauncherClock { "09:41" to "today" }, store = store)
        assertEquals(listOf("sample.phone"), m.dockIds)
        assertEquals(home, m.pages[0].take(4), "nothing moves up into its place")
        assertEquals(listOf("sample.clock", "sample.notes"), m.folders.getValue("folder:1").apps)
        m.refresh()
        assertEquals(home, m.pages[0].take(4))

        // And when it goes while the launcher runs.
        var there = true
        val changing = object : AppCatalog by catalog {
            override fun apps() = catalog.apps() + if (there) listOf(gone, inFolder).map { LauncherApp(it, "Unknown", 0f) } else emptyList()
        }
        val running = LauncherModel(changing, LauncherClock { "09:41" to "today" }, store = MemoryStore(text))
        assertEquals(gone, running.pages[0][1])
        assertTrue(inFolder in running.folders.getValue("folder:1").apps)
        there = false
        running.refresh()
        assertEquals(listOf("sample.phone"), running.dockIds)
        assertEquals(home, running.pages[0].take(4))
        assertEquals(listOf("sample.clock", "sample.notes"), running.folders.getValue("folder:1").apps)
    }

    @Test
    fun aPressThatMovesIsNoLongPress() {
        openDrawer()
        val maps = centerOf("sample.maps")
        fingerDown(maps.x, maps.y)
        fingerMove(maps.x + 30f, maps.y)
        host.advance(600)
        host.renderPng()
        assertNull(model.menu)
    }

    @Test
    fun aRightClickOpensTheMenuOnTheDesktop() {
        val phone = centerOf("sample.phone")
        window.mouseDown(phone.x, phone.y, MouseButton.Right)
        window.mouseUp(phone.x, phone.y, MouseButton.Right)
        host.renderPng()
        assertTrue(window.shows("Remove from dock"))
        window.clickText("Remove from dock")
        host.renderPng()
        assertFalse("sample.phone" in model.dockIds)
    }

    // -----------------------------------------------------------------------------------------
    // Pages, the edit mode, dragging
    // -----------------------------------------------------------------------------------------

    private val firstPage = listOf(
        "sample.mail", "sample.calendar", "sample.maps", "sample.notes",
        "sample.weather", "sample.gallery", "sample.clock", "sample.settings",
    )

    /** [ids] in the cells from the first on, the rest of the page free. */
    private fun page(vararg ids: String?): List<String?> = ids.toList() + List(LauncherModel.PAGE_SIZE - ids.size) { null }

    /** The cells the clock widget takes at the top of the first page. */
    private val clockCells = LauncherModel.WIDGET_ROWS * LauncherModel.COLUMNS

    /** [ids] in the cells under the clock widget, from the first on. */
    private fun home(vararg ids: String?): List<String?> = page(*(arrayOfNulls<String>(clockCells).toList() + ids).toTypedArray())

    /** The apps of [cells] in reading order, without the free cells. */
    private fun appsOf(cells: List<String?>) = cells.filterNotNull()

    /** A finger resting on [id] until the long press, then moving a little: the app is lifted. */
    private fun lift(id: String): Point {
        val at = centerOf(id)
        fingerDown(at.x, at.y)
        holdFinger()
        fingerMove(at.x + 15f, at.y + 15f)
        host.renderPng()
        return at
    }

    /** Moves the finger to the middle of [id] and draws the frame that follows. */
    private fun moveTo(id: String): Point {
        val at = centerOf(id)
        fingerMove(at.x, at.y)
        host.renderPng()
        return at
    }

    /**
     * Moves the finger into the cell [id], beside the icon in it, and rests there until the apps
     * have made room: in the middle, on the icon, the dragged app would go into a folder.
     */
    private fun moveBeside(id: String): Point {
        val b = window.boundsOf(id)
        val at = Point(b.x + 6f, b.y + b.height / 2)
        fingerMove(at.x, at.y)
        host.renderPng()
        host.advance(350)
        host.renderPng()
        return at
    }

    private fun liftFinger(at: Point) {
        fingerUp(at.x, at.y)
        host.renderPng()
    }

    @Test
    fun theHomeScreenStartsWithTheCatalogsFirstPage() {
        assertEquals(listOf(home(*firstPage.toTypedArray())), model.pages)
        assertTrue(window.shows("Maps"))
        assertFalse(window.shows("Terminal"), "the rest is in the drawer")
    }

    @Test
    fun aLongPressAndAMoveDragsAnAppToAnotherCellAndTheOthersMakeRoom() {
        lift("sample.maps")
        assertEquals(listOf(Haptic.LongPress), host.haptics, "the lift is felt")
        assertEquals(DragSource.Home, model.drag?.source)
        assertNull(model.menu, "the menu closes as the app is lifted")
        // Over Gallery's cell, beside its icon: Gallery and the two after it move on to the next
        // free cell, once the finger rests.
        val at = moveBeside("cell-0-13")
        assertEquals(
            listOf("sample.mail", "sample.calendar", null, "sample.notes", "sample.weather", null,
                "sample.gallery", "sample.clock", "sample.settings", null),
            model.pageCells(0).drop(clockCells).take(10).map { (it as? HomeCell.App)?.app?.id },
        )
        assertEquals(HomeCell.Landing, model.pageCells(0)[13], "an outline where it would land")
        assertEquals(HomeCell.Widget(LauncherModel.CLOCK, 2), model.pageCells(0)[0], "the clock keeps its rows")
        liftFinger(at)
        assertNull(model.drag)
        assertEquals(listOf(Haptic.LongPress, Haptic.Drop), host.haptics, "and so is the drop")
        val expected = home(
            "sample.mail", "sample.calendar", null, "sample.notes", "sample.weather",
            "sample.maps", "sample.gallery", "sample.clock", "sample.settings",
        )
        assertEquals(listOf(expected), model.pages, "its old cell stays free")
        assertEquals(emptyList(), catalog.launched, "a drag is no tap")
    }

    @Test
    fun passingOverAnAppDoesNotMoveItBeforeTheFingerRests() {
        lift("sample.maps")
        val b = window.boundsOf("cell-0-13")
        window.mouseMove(b.x + 6f, b.y + b.height / 2)
        host.renderPng()
        assertEquals("sample.gallery", (model.pageCells(0)[13] as? HomeCell.App)?.app?.id, "on its way, nothing moves")
        host.advance(350)
        host.renderPng()
        assertEquals(HomeCell.Landing, model.pageCells(0)[13], "resting, the apps make room")
        window.mouseUp(b.x + 6f, b.y + b.height / 2)
    }

    @Test
    fun appsThatMakeRoomGlideToTheirNewCells() {
        lift("sample.maps")
        val b = window.boundsOf("cell-0-13")
        window.mouseMove(b.x + 6f, b.y + b.height / 2)
        host.advance(300)
        host.renderFrame()
        host.advance(16)
        host.renderFrame()
        assertEquals("sample.gallery", (model.pageCells(0)[14] as? HomeCell.App)?.app?.id)
        val cell = window.boundsOf("cell-0-14")
        assertTrue(window.boundsOf("sample.gallery").x < cell.x, "Gallery starts from its old cell, not at the new one")
        host.advance(300)
        host.renderPng()
        val late = window.boundsOf("sample.gallery")
        assertTrue(late.x > cell.x && late.right < cell.right, "and arrives there")
        window.mouseUp(b.x + 6f, b.y + b.height / 2)
    }

    @Test
    fun appsThatMadeRoomOnceDoNotGlideAgainWhenThePageIsBuiltAnew() {
        lift("sample.maps")
        liftFinger(moveBeside("cell-0-13"))
        settle()
        assertEquals("sample.gallery", (model.pageCells(0)[14] as? HomeCell.App)?.app?.id)

        val free = centerOf("cell-0-${LauncherModel.PAGE_SIZE - 1}")
        // Each of these builds the page's icons anew: the edit mode's outline moves the grid in
        // the tree, coming back keys the pages by the visit. Gallery stays in its cell.
        fun assertStill(what: String) {
            host.advance(16)
            host.renderFrame()
            val cell = window.boundsOf("cell-0-14")
            val icon = window.boundsOf("sample.gallery")
            assertTrue(icon.x > cell.x && icon.right < cell.right, "$what: Gallery glides from its old cell again")
        }
        fingerDown(free.x, free.y)
        holdFinger()
        fingerUp(free.x, free.y)
        assertTrue(model.editing, "a long press on a free place")
        assertStill("the edit mode")
        settle()
        model.leave()
        host.renderFrame()
        assertStill("coming back")
    }

    @Test
    fun theClockRestsWhileTheLauncherIsOutOfSightAndEndsWithIt() {
        var reads = 0
        var time = "09:41"
        model = LauncherModel(catalog, LauncherClock { reads++; time to "Wednesday, 2 December" })
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        model.startClock()
        host.advance(60_000)
        assertTrue(reads > 5, "it is read again and again: $reads")

        model.leave()
        val before = reads
        time = "10:30"
        host.advance(600_000)
        assertEquals(before, reads, "nobody sees it")
        model.arrive()
        assertEquals("10:30", model.time, "right from the first picture")
        time = "10:31"
        host.advance(60_000)
        assertEquals("10:31", model.time)

        model.release()
        val last = reads
        host.advance(60_000)
        assertEquals(last, reads, "nothing goes on after the launcher")
    }

    @Test
    fun aFingerAlreadyDownWhenTheLauncherComesBackStartsNoEditMode() {
        val free = centerOf("cell-0-${LauncherModel.PAGE_SIZE - 1}")
        // Unlocking on the sensor under the screen: the finger rests there as the home screen
        // appears, before or just after the launcher hears that it is back.
        model.arrive()
        fingerDown(free.x, free.y)
        holdFinger()
        fingerUp(free.x, free.y)
        host.renderPng()
        assertFalse(model.editing, "a press as the launcher comes back")

        fingerDown(free.x, free.y)
        model.arrive()
        holdFinger()
        fingerUp(free.x, free.y)
        host.renderPng()
        assertFalse(model.editing, "a press that was down when the launcher came back")

        // A moment later a long press is one again.
        host.advance(LauncherModel.ARRIVE_MILLIS)
        fingerDown(free.x, free.y)
        holdFinger()
        fingerUp(free.x, free.y)
        host.renderPng()
        assertTrue(model.editing)
    }

    @Test
    fun aScreenReaderReachesTheAppsFoldersAndDockOfTheHomeScreen() {
        lift("sample.maps")
        liftFinger(moveTo("cell-0-13"))
        if (model.editing) model.stopEditing()
        settle()
        // The home screen takes taps of its own (one on a free place ends the edit mode); it
        // used to be read as one button without a label, everything on it out of reach.
        val tree = window.semantics()
        val dump = tree.dump()
        for (name in listOf("Mail", "Calendar", "Notes", "All apps", "09:41")) {
            assertTrue(tree.find(name) != null, "'$name' in\n$dump")
        }
        val folder = tree.find("Folder with 2 apps")
        assertTrue(folder != null && AccessibilityAction.Default in folder.actions, dump)
        val dockApp = model.dockEntries().filterNotNull().first()
        assertTrue(tree.find(dockApp.label) != null, "the dock's icons show no name, but are read by it:\n$dump")
        assertTrue("M Mail" !in dump, "an app is read by its name, not with the letter of its glyph")

        assertTrue(window.performAccessibilityAction(tree.find("Mail")!!.id, AccessibilityAction.Default))
        assertEquals(listOf("sample.mail"), catalog.launched)
        assertTrue(window.performAccessibilityAction(folder!!.id, AccessibilityAction.Default))
        assertEquals(model.folders.keys.single(), model.openFolder)
    }

    @Test
    fun aScreenReaderReachesTheAppsOfAnOpenFolder() {
        lift("sample.maps")
        liftFinger(moveTo("cell-0-13"))
        if (model.editing) model.stopEditing()
        val folder = model.folders.values.single()
        model.openFolder(folder.id)
        settle()
        // The dimmed page around the folder and its panel take taps too, and used to be read as
        // one button without a name.
        val tree = window.semantics()
        val panel = tree.nodes.single { it.role == Role.Dialog }
        fun inPanel(node: SemanticsNode): Boolean = node.parent == panel.id || tree.node(node.parent)?.let(::inPanel) == true
        val inside = tree.nodes.filter(::inPanel)
        assertEquals("Folder", panel.label)
        assertTrue(inside.any { it.role == Role.TextField }, tree.dump())
        // The home screen shows through around it, and is not read.
        assertTrue(tree.find("Mail") == null && tree.find("All apps") == null, tree.dump())
        for (name in listOf("Gallery", "Maps")) {
            val app = inside.single { it.label == name }
            assertTrue(app.role == Role.Button && AccessibilityAction.Default in app.actions, tree.dump())
        }
        assertTrue(window.performAccessibilityAction(inside.single { it.label == "Maps" }.id, AccessibilityAction.Default))
        assertEquals(listOf("sample.maps"), catalog.launched)
    }

    @Test
    fun aScreenReaderTakesAnAppOffTheHomeScreen() {
        model.startEditing()
        settle()
        val remove = window.semantics().find("Remove Mail")!!
        assertTrue(window.performAccessibilityAction(remove.id, AccessibilityAction.Default))
        settle()
        val tree = window.semantics()
        for (text in listOf("Remove Mail from the home screen?", "The app stays installed and in All apps.")) {
            assertTrue(tree.find(text)?.role == Role.Text, "'$text' in\n${tree.dump()}")
        }
        assertTrue(tree.find("Remove Notes") == null, "what the question covers:\n${tree.dump()}")
        assertTrue(window.performAccessibilityAction(tree.find("Remove")!!.id, AccessibilityAction.Default))
        settle()
        assertTrue(window.semantics().find("Mail") == null)
    }

    @Test
    fun aFingerThatCrossesACellsEdgeToItsIconAndRestsThereMakesAFolder() {
        lift("sample.maps")
        val b = window.boundsOf("cell-0-13")
        window.mouseMove(b.x + 4f, b.y + b.height / 2)
        host.renderPng()
        host.advance(100)
        val icon = moveTo("cell-0-13")
        host.advance(400)
        host.renderPng()
        assertEquals(DropSlot.Folder(0, 13), model.drag?.over, "resting on the icon keeps it a folder")
        liftFinger(icon)
        assertEquals(listOf("sample.gallery", "sample.maps"), model.folders.values.single().apps)
    }

    @Test
    fun aFingerThatJumpsOntoAnIconFromAnotherCellAndRestsMakesAFolder() {
        lift("sample.maps")
        moveTo("cell-0-18")
        host.advance(100)
        val icon = moveTo("cell-0-13")
        host.advance(400)
        host.renderPng()
        assertEquals(DropSlot.Folder(0, 13), model.drag?.over)
        liftFinger(icon)
        assertEquals(listOf("sample.gallery", "sample.maps"), model.folders.values.single().apps)
    }

    @Test
    fun anAppDroppedOntoAnotherMakesAFolderThatOpensAndIsSaved() {
        val store = MemoryStore()
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        lift("sample.maps")
        val at = moveTo("cell-0-13")
        assertEquals(DropSlot.Folder(0, 13), model.drag?.over, "onto Gallery's icon")
        assertEquals("sample.gallery", (model.pageCells(0)[13] as? HomeCell.App)?.app?.id, "Gallery stays")
        liftFinger(at)
        val folder = model.folders.values.single()
        assertEquals(listOf("sample.gallery", "sample.maps"), folder.apps)
        assertEquals(folder.id, model.pages.single()[13])
        assertNull(model.pages.single()[10], "Maps left its cell")
        assertTrue(window.shows("Folder"))
        assertFalse(window.shows("Maps"), "its apps show only small, without labels")
        assertEquals(listOf(folder), LauncherModel(catalog, LauncherClock { "" to "" }, store = store).folders.values.toList())

        // A third app joins it.
        lift("sample.weather")
        liftFinger(moveTo(folder.id))
        assertEquals(listOf("sample.gallery", "sample.maps", "sample.weather"), model.folders.getValue(folder.id).apps)

        // A tap opens it; its name can be changed, and is saved.
        window.click(folder.id)
        host.renderPng()
        assertEquals(folder.id, model.openFolder)
        assertTrue(window.shows("Maps") && window.shows("Gallery") && window.shows("Weather"))
        window.click("folder-name")
        window.keyDown(Keys.End)
        repeat(6) { window.keyDown(Keys.Backspace) }
        window.textInput("Trips")
        host.renderPng()
        assertEquals("Trips", model.folders.getValue(folder.id).name)
        assertEquals("Trips", LauncherModel(catalog, LauncherClock { "" to "" }, store = store).folders.getValue(folder.id).name)
        // A tap on one of its apps starts it.
        window.click("sample.maps")
        assertEquals(listOf("sample.maps"), catalog.launched)
        assertTrue(window.back())
        host.renderPng()
        assertNull(model.openFolder, "back closes it")
    }

    /** A launcher whose first page holds a folder of [count] sample apps and, beside it, Terminal. */
    private fun withFolderOf(count: Int): String {
        val ids = catalog.apps().map { it.id }
        val inside = ids.filter { it != "sample.terminal" }.take(count)
        val layout = LauncherLayout(
            dock = emptyList(),
            pages = listOf(listOf<String?>("folder:full", "sample.terminal")),
            folders = listOf(LauncherFolder("folder:full", "Full", inside)),
        ).write()
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore(layout))
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        return "folder:full"
    }

    @Test
    fun aFolderTakesAsManyAppsAsOnePutsIn() {
        val folder = withFolderOf(16)
        lift("sample.terminal")
        val at = moveTo(folder)
        assertTrue(model.drag?.over is DropSlot.Folder, "a folder of 16 takes a 17th")
        liftFinger(at)
        assertEquals(17, model.folders.getValue(folder).apps.size)
        assertTrue("sample.terminal" in model.folders.getValue(folder).apps)
    }

    @Test
    fun aFoldersPanelStaysOnTheScreenAndKeepsItsRowsApart() {
        val folder = withFolderOf(21)
        window.click(folder)
        host.renderPng()
        val upright = window.boundsOf("folder-panel")
        val apps = model.appsOf(model.folders.getValue(folder))

        // Larger icons scroll sooner, in the same panel, and touch no row below.
        model.changeSettings { it.copy(iconSize = IconSize.Large) }
        host.renderPng()
        assertEquals(upright, window.boundsOf("folder-panel"))
        assertTrue(window.boundsOf(apps[0].id).bottom <= window.boundsOf(apps[4].id).y, "rows apart")

        // On its side the phone has no room for four rows: the panel ends at the screen.
        model.changeSettings { it.copy(iconSize = IconSize.Normal) }
        host.resize(800, 390)
        host.renderPng()
        val panel = window.boundsOf("folder-panel")
        assertTrue(panel.y >= 0f && panel.bottom <= 390f, "$panel")
        assertEquals(44f, window.boundsOf("folder-name").height)
        val rows = window.boundsOf("folder-apps")
        assertTrue(rows.bottom <= panel.bottom)
        window.scroll(rows.center.x, rows.center.y, 0f, 800f)
        host.renderPng()
        assertTrue(window.boundsOf(apps.last().id).bottom <= rows.bottom + 1f, "the last app can be reached")
    }

    @Test
    fun aClosingFolderGlidesOutAndTakesNoPress() {
        withFolderOf(21)
        // Unnamed too: its place says so in a fainter ink.
        for (name in listOf("Full", "")) {
            model.renameFolder("folder:full", name)
            host.renderPng()
            window.click("folder:full")
            host.renderPng()
            val rows = window.boundsOf("folder-apps")
            window.scroll(rows.center.x, rows.center.y, 0f, 60f)
            val open = host.renderPng()

            model.closeFolder()
            // The first frame out is the picture that was open, to the pixel.
            assertContentEquals(open, host.renderPng(maxFrames = 1), "folder \"$name\"")
            host.advance(60)
            val leaving = host.renderPng(maxFrames = 1)
            assertFalse(open.contentEquals(leaving))
            // Under the panel there is only the page, for a finger as well.
            assertTrue(host.find { it.key == "folder-name" || it.key == "sample.mail" }.isEmpty(), "nothing in it takes a press")
            window.click("sample.terminal")
            assertEquals(listOf("sample.terminal"), catalog.launched)
            catalog.launched.clear()

            host.advance(300)
            val home = host.renderPng()
            assertFalse(leaving.contentEquals(home), "gone in the end")
            // Opened again it starts at its top, not where it was left.
            window.click("folder:full")
            host.renderPng()
            val first = model.appsOf(model.folders.getValue("folder:full")).first().id
            assertTrue(window.boundsOf(first).y >= window.boundsOf("folder-apps").y, "scrolled back up")
            model.closeFolder()
            host.advance(300)
        }
    }

    @Test
    fun aFolderClosedInTheEditModeKeepsItsMinusesOnTheWayOut() {
        withFolderOf(6)
        model.startEditing()
        model.openFolder("folder:full")
        val open = host.renderPng()
        model.closeFolder()
        assertContentEquals(open, host.renderPng(maxFrames = 1))
    }

    @Test
    fun whatOpensOverTheHomeScreenGlidesOut() {
        model.startEditing()
        val rest = host.renderPng()
        fun glides(what: String, key: String, open: () -> Unit, close: () -> Unit) {
            open()
            host.renderPng()
            assertTrue(window.boundsOf(key).width > 0f, what)
            close()
            host.advance(50)
            val leaving = host.renderPng(maxFrames = 1)
            assertTrue(host.find { it.key == key }.isEmpty(), "$what takes no press on its way out")
            assertFalse(rest.contentEquals(leaving), "$what does not vanish at once")
            assertContentEquals(rest, host.renderPng(), "$what is gone in the end")
        }
        val app = model.pages.first().filterNotNull().first()
        glides("the question", "removal", { model.askRemoval(Removal.App(app, "Mail")) }) { window.back() }
        assertTrue(model.editing, "back said no to the question and did nothing else")
        glides("the widgets", "widget-picker", { model.openWidgetPicker() }) { window.back() }
        glides("the kids mode's apps", "kids-setup", { model.kids.openSetup() }) { window.back() }
        glides("the PIN pad", "pin-pad", { model.kids.toggle(app); model.kids.choosePin() }) { window.back() }
    }

    @Test
    fun thePlacesToDropOntoGlideInAndOut() {
        val rest = host.renderPng()
        val app = model.apps.first { it.id == "sample.maps" }
        // One pixel of the bar: the dragged app is far below it.
        fun bar(png: ByteArray): Int =
            org.jetbrains.skia.Bitmap.makeFromImage(org.jetbrains.skia.Image.makeFromEncoded(png)).getColor(60, 30)
        model.startDrag(app, DragSource.Home, Point(195f, 700f))
        host.renderPng(maxFrames = 1)
        assertTrue(window.boundsOf("drop-remove").width > 0f, "takes the app from its first frame")
        host.advance(50)
        val coming = bar(host.renderPng(maxFrames = 1))
        val shown = bar(host.renderPng())
        assertFalse(coming == shown, "it does not appear at once")
        model.cancelDrag()
        host.renderPng(maxFrames = 1)
        host.advance(40)
        val leaving = bar(host.renderPng(maxFrames = 1))
        assertTrue(host.find { it.key == "drop-remove" }.isEmpty(), "takes nothing on its way out")
        assertFalse(leaving == shown || leaving == bar(rest), "it does not vanish at once")
        assertContentEquals(rest, host.renderPng(), "gone in the end")
    }

    @Test
    fun theDrawersSearchFieldComesBackAsItsDropBarGoes() {
        openArrangedDrawer(MemoryStore())
        val rest = host.renderPng()
        model.startDrag(model.apps.first { it.id == "sample.terminal" }, DragSource.Drawer, Point(195f, 700f))
        host.renderPng()
        assertTrue(window.boundsOf("drop-home").width > 0f)
        model.cancelDrag()
        host.renderPng(maxFrames = 1)
        host.advance(40)
        val leaving = host.renderPng(maxFrames = 1)
        assertTrue(host.find { it.key == "drop-home" }.isEmpty(), "takes nothing on its way out")
        assertFalse(rest.contentEquals(leaving))
        assertContentEquals(rest, host.renderPng(), "gone in the end, the field back")
    }

    @Test
    fun aFolderOfManyIsNoLargerThanOneOfSixteen() {
        // Whether the mark beside the apps, a light bar on the dark panel, is drawn at [y].
        fun marked(y: Float): Boolean {
            val x = window.boundsOf("folder-apps").right + 11f
            val picture = org.jetbrains.skia.Bitmap.makeFromImage(org.jetbrains.skia.Image.makeFromEncoded(host.renderPng()))
            return (picture.getColor(x.toInt(), y.toInt()) shr 16 and 0xFF) > 110
        }
        val small = withFolderOf(16)
        window.click(small)
        host.renderPng()
        val sixteen = window.boundsOf("folder-panel")
        val rows = window.boundsOf("folder-apps")
        assertFalse(marked(rows.y + 6f), "nothing to scroll, no mark")

        val folder = withFolderOf(21)
        window.click(folder)
        host.renderPng()
        assertEquals(sixteen, window.boundsOf("folder-panel"), "the panel of 21 apps is the panel of 16")
        val apps = window.boundsOf("folder-apps")
        assertEquals(rows, apps)
        // The mark follows the apps: at the top at first, at the bottom once they are scrolled to the end.
        assertTrue(marked(apps.y + 6f) && !marked(apps.bottom - 6f))
        window.scroll(apps.center.x, apps.center.y, 0f, 400f)
        assertTrue(!marked(apps.y + 6f) && marked(apps.bottom - 6f))
    }

    @Test
    fun aFolderFilledBeforeTheLimitScrolls() {
        val folder = withFolderOf(20)
        window.click(folder)
        host.renderPng()
        val apps = window.boundsOf("folder-apps")
        assertEquals(366f, apps.height, "four rows in sight, and room for a badge above the first")
        assertTrue(window.boundsOf("folder-apps").bottom < 800f)
        // The fifth row is below, reached by scrolling.
        val last = model.appsOf(model.folders.getValue(folder)).last()
        assertFalse(window.shows(last.label), "the fifth row is cut off below")
        window.scroll(apps.center.x, apps.center.y, 0f, 400f)
        host.renderPng()
        assertTrue(window.boundsOf(last.id).bottom <= apps.bottom + 1f, "and scrolls into sight")
        assertEquals(folder, model.openFolder, "a scroll keeps it open")
    }

    @Test
    fun anAppMayBeInTheDockAndInAFolderAtOnce() {
        val store = MemoryStore()
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        lift("sample.maps")
        liftFinger(moveTo("cell-0-13"))
        val folder = model.folders.values.single()
        val phone = model.apps.first { it.id == "sample.phone" }
        if (!model.isInDock(phone)) model.toggleDock(phone)
        // From the drawer into the folder: the dock keeps its phone.
        model.startDrag(phone, DragSource.Drawer, Point(0f, 0f))
        model.dragOver(DropSlot.Folder(0, 13))
        model.drop()
        assertTrue(model.isInDock(phone))
        assertEquals(listOf("sample.gallery", "sample.maps", "sample.phone"), model.folders.getValue(folder.id).apps)
        host.renderPng()
        // Saved so, and loaded so.
        val again = LauncherModel(catalog, LauncherClock { "" to "" }, store = store)
        assertTrue(again.isInDock(phone) && "sample.phone" in again.folders.getValue(folder.id).apps)

        // Out of the dock with its minus: the folder keeps it.
        model.startEditing()
        model.askRemoval(Removal.App(phone.id, phone.label, fromDock = true))
        model.confirmRemoval()
        assertFalse(model.isInDock(phone))
        assertTrue("sample.phone" in model.folders.getValue(folder.id).apps)
        // And the menu puts it in the dock again, still leaving the folder alone.
        model.toggleDock(phone)
        assertTrue(model.isInDock(phone))
        assertTrue(model.isOnHome(phone))
    }

    @Test
    fun theKeyboardForAFolderNameSqueezesNothingAndCoversNoName() {
        lift("sample.maps")
        liftFinger(moveTo("cell-0-13"))
        val folder = model.folders.values.single()
        val dock = model.dockIds.first()
        try {
            SystemAppearance.safeArea = Edges(24f, 0f, 34f, 0f)
            host.renderPng()
            val dockBefore = window.boundsOf(dock)
            window.click(folder.id)
            host.renderPng()
            // The keyboard opens for the name: 300 pixels at the bottom, above 34 of bars.
            SystemAppearance.safeArea = Edges(24f, 0f, 334f, 0f)
            SystemAppearance.keyboardHeight = 300f
            host.renderPng()
            assertEquals(dockBefore.y, window.boundsOf(dock).y, "the dock stays down, under the keyboard")
            val name = window.boundsOf("folder-name")
            assertTrue(name.y >= 24f && name.y + name.height <= 800f - 334f, "the name stays above the keyboard and below the bar")
        } finally {
            SystemAppearance.safeArea = Edges.Zero
            SystemAppearance.keyboardHeight = 0f
        }
    }

    @Test
    fun anAppDraggedOutOfAFolderOfTwoTurnsItBackIntoTheOther() {
        lift("sample.maps")
        liftFinger(moveTo("cell-0-13"))
        val folder = model.folders.keys.single()
        window.click(folder)
        host.renderPng()
        // A long press lifts an app out; the folder closes under it.
        lift("sample.maps")
        assertNull(model.openFolder)
        assertEquals(DragSource.Folder, model.drag?.source)
        liftFinger(moveTo("cell-0-18"))
        assertEquals(emptyMap(), model.folders)
        assertEquals("sample.gallery", model.pages.single()[13], "the folder is Gallery again")
        assertEquals("sample.maps", model.pages.single()[18])
    }

    @Test
    fun aFolderIsDraggedAndRemovedAsAnAppIs() {
        lift("sample.maps")
        liftFinger(moveTo("cell-0-13"))
        val folder = model.folders.keys.single()
        lift(folder)
        assertNull(model.menu, "a folder has no menu")
        assertEquals(folder, model.drag?.app?.id)
        liftFinger(moveTo("cell-0-18"))
        assertEquals(folder, model.pages.single()[18])
        assertNull(model.pages.single()[13])
        // Not into the dock, nor into another folder: onto an app it lands beside it.
        lift(folder)
        moveTo("sample.mail")
        assertNull(model.drag?.over)
        val remove = moveTo("drop-remove")
        liftFinger(remove)
        assertEquals(emptyMap(), model.folders)
        assertFalse(model.isOnHome(model.apps.first { it.id == "sample.maps" }), "its apps stay in the drawer")
    }

    @Test
    fun anAppLandsOnTheFreeCellItIsDroppedOn() {
        lift("sample.maps")
        val at = moveTo("cell-0-18")
        liftFinger(at)
        val cells = model.pages.single()
        assertEquals("sample.maps", cells[18])
        assertNull(cells[10])
        assertEquals(firstPage - "sample.maps" + "sample.maps", appsOf(cells), "nothing else moved")
        assertTrue(window.shows("Maps"))
    }

    @Test
    fun aFreeCellIsSavedAndComesBack() {
        val store = MemoryStore()
        val clock = LauncherClock { "09:41" to "Wednesday, 2 December" }
        val first = LauncherModel(catalog, clock, store = store)
        first.removeFromHome(first.apps.first { it.id == "sample.calendar" })
        first.startEditing()
        first.addPage()
        val second = LauncherModel(catalog, clock, store = store)
        assertEquals(first.pages, second.pages)
        assertNull(second.pages[0][9])
        assertEquals("sample.maps", second.pages[0][10])
        assertEquals(2, second.pages.size, "the empty page too")
    }

    @Test
    fun aDropOutsideEveryPlaceReturnsTheApp() {
        lift("sample.maps")
        moveTo("cell-0-14")
        // On the clock, under the drop bar's gap: no place takes an app there.
        window.mouseMove(380f, 200f)
        host.renderPng()
        assertNull(model.drag?.over)
        liftFinger(Point(380f, 200f))
        assertEquals(listOf(home(*firstPage.toTypedArray())), model.pages)
    }

    @Test
    fun anAppDraggedIntoTheDockLeavesItsPageAndIsSaved() {
        val store = MemoryStore()
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        // A full dock takes nothing.
        lift("sample.maps")
        moveTo("dock-slot-1")
        assertNull(model.drag?.over)
        liftFinger(centerOf("dock-slot-1"))
        assertEquals(firstPage, appsOf(model.pages.single()))

        model.toggleDock(model.dock.last())
        host.renderPng()
        lift("sample.maps")
        val at = moveTo("dock-slot-1")
        liftFinger(at)
        assertEquals(listOf("sample.phone", "sample.maps", "sample.messages", "sample.browser", "sample.camera"), model.dockIds)
        assertFalse("sample.maps" in model.pages.single())
        val saved = LauncherLayout.parse(store.load())
        assertEquals(model.dockIds, saved?.dock)
        assertEquals(model.pages, saved?.pages?.map { it + List(LauncherModel.PAGE_SIZE - it.size) { null } })
    }

    @Test
    fun anAppDroppedOnRemoveLeavesTheHomeScreenAndOnUninstallIsUninstalled() {
        lift("sample.maps")
        assertTrue(window.shows("Remove"))
        val remove = moveTo("drop-remove")
        liftFinger(remove)
        assertFalse(model.isOnHome(model.apps.first { it.id == "sample.maps" }))
        assertTrue(model.apps.any { it.id == "sample.maps" }, "it stays in the drawer")

        lift("sample.weather")
        val uninstall = moveTo("drop-uninstall")
        liftFinger(uninstall)
        assertEquals(listOf("sample.weather"), catalog.uninstalled)

        // An app of the system offers no uninstall.
        lift("sample.settings")
        assertFalse(window.shows("Uninstall"))
        window.mouseUp(0f, 0f)
    }

    @Test
    fun restingAtTheScreensSideTurnsThePageAndMakesANewOne() {
        lift("sample.maps")
        val edge = restAtSide(1, "cell-0-11")
        assertEquals(1, model.page)
        assertEquals(2, model.pages.size, "past the last page a new one")
        assertEquals(HomeCell.Landing, model.pageCells(1)[11], "the outline is under the finger, not in the first cell")
        liftFinger(edge)
        assertEquals(firstPage - "sample.maps", appsOf(model.pages[0]))
        assertEquals(page(*arrayOfNulls<String>(11), "sample.maps"), model.pages[1])
        assertEquals(1, model.page)
        assertTrue(window.shows("Maps"))
        assertFalse(window.shows("Mail"), "the first page is out of sight")
        // Its only app taken off, the page stays.
        model.removeFromHome(model.apps.first { it.id == "sample.maps" })
        assertEquals(listOf(firstPage - "sample.maps", emptyList()), model.pages.map { appsOf(it) })
    }

    @Test
    fun aPageADragOpenedAtTheSideGoesWhenTheAppLandsElsewhere() {
        lift("sample.maps")
        restAtSide(1, "cell-0-11")
        assertEquals(2, model.pages.size)
        // Back to the first page and into a cell there.
        restAtSide(-1, "cell-1-8")
        assertEquals(0, model.page)
        val at = moveTo("cell-0-18")
        liftFinger(at)
        assertEquals(1, model.pages.size, "nobody asked for the second page")
        assertEquals("sample.maps", model.pages[0][18])
    }

    /**
     * Moves the dragging finger to the screen's side ([direction] -1 left, 1 right), level with
     * [cell], and rests there until the page has turned and settled.
     */
    private fun restAtSide(direction: Int, cell: String): Point {
        val y = centerOf(cell).y
        val at = Point(if (direction < 0) 5f else window.boundsOf("launcher").width - 5f, y)
        window.mouseMove(at.x, at.y)
        host.renderPng()
        host.advance(700)
        host.renderPng()
        host.advance(400)
        host.renderPng()
        return at
    }

    @Test
    fun aSwipeSidewaysTurnsThePagesAndTheDotsShowWhere() {
        val two = "kpui-launcher 2\ndock sample.phone\npage sample.mail sample.maps\npage sample.notes\n"
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore(two))
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        assertTrue(window.shows("Mail"))
        assertFalse(window.shows("Notes"))

        // From an app, as a finger would; it is no tap.
        val maps = centerOf("sample.maps")
        fingerDown(maps.x, maps.y)
        fingerMove(maps.x - 40f, maps.y)
        host.renderPng()
        fingerMove(maps.x - 160f, maps.y)
        fingerUp(maps.x - 160f, maps.y)
        host.advance(400)
        host.renderPng()
        host.advance(400)
        host.renderPng()
        assertEquals(1, model.page)
        assertTrue(window.shows("Notes"))
        assertEquals(emptyList(), catalog.launched)

        // A short swipe stays; past the last page nothing comes.
        fingerDown(300f, 500f)
        fingerMove(260f, 500f)
        fingerUp(260f, 500f)
        assertEquals(1, model.page)
        fingerDown(300f, 500f)
        fingerMove(50f, 500f)
        fingerUp(50f, 500f)
        assertEquals(1, model.page)

        window.click("dot-0")
        assertEquals(0, model.page)
    }

    // Three pages with one app each in the same column, by whose places a test sees where the
    // pages are; the finger moves 8 ms a step, as on a phone with 120 Hz.
    private fun threePages() {
        val three = "kpui-launcher 2\ndock sample.phone\npage - sample.mail\npage - sample.notes\npage - sample.maps\n"
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore(three))
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
    }

    /** Where the strip of pages is, as the last frame drew it: 0 for the first page, -390 for the second. */
    private fun stripLeft(): Float {
        val shown = listOf("Mail", "Notes", "Maps").withIndex().first { (_, name) -> window.shows(name) }
        val icon = window.boundsOf("sample." + shown.value.lowercase())
        return icon.x + icon.width / 2 - 1.5f * 390f / LauncherModel.COLUMNS - shown.index * 390f
    }

    /** Moves the finger from [from] to [to] in [steps] frames of 8 ms and gives the strip's place in each. */
    private fun swipeFrames(from: Float, to: Float, steps: Int, y: Float = 600f): List<Float> = (1..steps).map { step ->
        host.advance(8)
        fingerMove(from + (to - from) * step / steps, y)
        host.renderFrame()
        stripLeft()
    }

    @OptIn(InternalKpuiApi::class)
    @Test
    fun aSwipeBuildsNoPageAgain() {
        threePages()
        val rendered = ArrayList<Int>()
        window.onFrameStats = { rendered.add(it.viewsRendered) }
        fingerDown(300f, 600f)
        swipeFrames(300f, 100f, steps = 10)
        assertEquals(10, rendered.size)
        assertTrue(rendered.all { it == 1 }, "only the strip renders while the finger moves it: $rendered")

        rendered.clear()
        fingerUp(100f, 600f)
        settle()
        assertEquals(1, model.page)
        assertTrue(rendered.max() <= 2, "turning the page renders the strip and the dots: $rendered")

        // The drawer's pages are the same: the page that comes within reach is built, no other.
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" })
        host.dispose()
        host = HeadlessWindow(390, 480, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        model.openDrawer()
        settle()
        rendered.clear()
        window.onFrameStats = { rendered.add(it.viewsRendered) }
        fingerDown(300f, 250f)
        for (step in 1..10) {
            host.advance(8)
            fingerMove(300f - step * 20f, 250f)
            host.renderFrame()
        }
        assertTrue(rendered.all { it == 1 }, "only the drawer's strip renders: $rendered")
        rendered.clear()
        fingerUp(100f, 250f)
        settle()
        assertEquals(1, model.drawerPage)
        assertTrue(rendered.max() <= 3, "the strip, the dots and the page that came near: $rendered")
    }

    @Test
    fun aSwipeStartsWithoutAJumpAndGoesOnFromWhereThePagesAre() {
        threePages()
        assertEquals(0f, stripLeft(), 0.5f)
        // The pages wait until the finger has moved far enough to be a swipe, and start from there.
        fingerDown(300f, 600f)
        val first = swipeFrames(300f, 200f, steps = 20)
        for ((a, b) in (listOf(0f) + first).zipWithNext()) {
            assertTrue(a - b in -0.5f..5.5f, "5 pixels a frame at most, as the finger: $first")
        }
        assertEquals(-92f, first.last(), 0.5f)
        fingerUp(200f, 600f)
        assertEquals(1, model.page)

        // A second swipe while they still glide takes hold of them where they are.
        repeat(6) {
            host.advance(8)
            host.renderFrame()
        }
        val gliding = stripLeft()
        assertTrue(gliding in -380f..-100f, "still on the way to page 1: $gliding")
        fingerDown(300f, 600f)
        host.renderFrame()
        val held = stripLeft()
        fingerMove(289f, 600f)
        host.renderFrame()
        assertEquals(held - 3f, stripLeft(), 0.5f)
        fingerMove(150f, 600f)
        fingerUp(150f, 600f)
        settle()
        assertEquals(2, model.page)
        assertEquals(-780f, stripLeft(), 0.5f)
    }

    @Test
    fun aFlickTurnsThePageHoweverShortAndOneBackDoesNot() {
        threePages()
        // 45 pixels, less than the 15 % of the width a slow finger needs, but fast.
        fingerDown(300f, 600f)
        swipeFrames(300f, 255f, steps = 4)
        fingerUp(255f, 600f)
        settle()
        assertEquals(1, model.page)

        // The same way slowly stays.
        fingerDown(300f, 600f)
        swipeFrames(300f, 255f, steps = 60)
        fingerUp(255f, 600f)
        settle()
        assertEquals(1, model.page)

        // Far to the left, then flicked back to the right: the finger thought better of it.
        fingerDown(300f, 600f)
        swipeFrames(300f, 100f, steps = 10)
        swipeFrames(100f, 200f, steps = 14)
        fingerUp(200f, 600f)
        settle()
        assertEquals(1, model.page)
        assertEquals(-390f, stripLeft(), 0.5f)
    }

    @Test
    fun aFastSwipeGlidesOnAsFastAsTheFinger() {
        threePages()
        fingerDown(330f, 600f)
        val swiped = swipeFrames(330f, 90f, steps = 10)
        fingerUp(90f, 600f)
        val glide = ArrayList<Float>()
        glide.add(swiped.last())
        repeat(40) {
            host.advance(8)
            host.renderFrame()
            glide.add(stripLeft())
        }
        // 24 pixels a frame by finger; a glide of 280 ms would have begun with half of that.
        // Nor do the pages stand still for a frame as the finger lifts.
        val steps = glide.zipWithNext { a, b -> a - b }
        assertTrue(steps[0] in 16f..30f && steps[1] in 16f..30f, "the glide begins at the finger's speed: $steps")
        assertEquals(-390f, glide.last(), 0.5f)
        // Past the last page the strip follows a third of the way and comes back.
        model.showPage(2)
        settle()
        fingerDown(300f, 600f)
        val past = swipeFrames(300f, 100f, steps = 20)
        assertEquals(-780f - 192f / 3f, past.last(), 0.5f)
        fingerUp(100f, 600f)
        settle()
        assertEquals(2, model.page)
        assertEquals(-780f, stripLeft(), 0.5f)
    }

    @Test
    fun aLongPressOnAFreePlaceStartsTheEditModeAndATapThereEndsIt() {
        fingerDown(300f, 600f)
        holdFinger()
        fingerUp(300f, 600f)
        host.renderPng()
        assertTrue(model.editing)
        assertTrue(window.shows("Done"))
        assertTrue(window.shows("Add page"))

        fingerDown(300f, 600f)
        fingerUp(300f, 600f)
        host.renderPng()
        assertFalse(model.editing)

        // A long press on the clock starts it too, as on a widget, and opens no clock app.
        val time = centerOf("time")
        fingerDown(time.x, time.y)
        holdFinger()
        fingerUp(time.x, time.y)
        host.renderPng()
        assertTrue(model.editing)
        assertEquals(emptyList(), catalog.launched)
    }

    @Test
    fun aRightClickOnAFreePlaceStartsTheEditModeAndHoldingTheMouseDoesNot() {
        window.mouseDown(300f, 600f)
        host.advance(600)
        host.renderPng()
        window.mouseUp(300f, 600f)
        host.renderPng()
        assertFalse(model.editing, "a long press is a finger's")

        window.mouseDown(300f, 600f, MouseButton.Right)
        window.mouseUp(300f, 600f, MouseButton.Right)
        host.renderPng()
        assertTrue(model.editing)
    }

    @Test
    fun aLongPressThatBecomesAScrollOpensNoMenu() {
        openDrawer()
        val maps = centerOf("sample.maps")
        fingerDown(maps.x, maps.y)
        fingerMove(maps.x - 40f, maps.y)
        holdFinger()
        fingerUp(maps.x - 40f, maps.y)
        host.renderPng()
        assertNull(model.menu)
        assertEquals(emptyList(), catalog.launched)
    }

    @Test
    fun aLongPressADropAndAPageTurnAreFelt() {
        // A long press on an app opens its menu, and is felt.
        val mail = centerOf("sample.mail")
        fingerDown(mail.x, mail.y)
        holdFinger()
        assertEquals(listOf(Haptic.LongPress), host.haptics)
        // Moving on lifts it; put down on a free cell, it is felt again.
        val free = centerOf("cell-0-${LauncherModel.PAGE_SIZE - 1}")
        fingerMove(mail.x + 30f, mail.y + 30f)
        host.renderPng()
        fingerMove(free.x, free.y)
        host.renderPng()
        host.advance(400)
        host.renderPng()
        fingerUp(free.x, free.y)
        host.renderPng()
        assertEquals(listOf(Haptic.LongPress, Haptic.Drop), host.haptics)
        model.stopEditing()
        settle()

        // A page that snaps into place ticks; a swipe too short to turn one does not.
        model.addPage()
        model.showPage(0)
        settle()
        host.haptics.clear()
        val page = model.page
        fingerDown(300f, 600f)
        for (step in 1..8) {
            host.advance(16)
            fingerMove(300f - step * 30f, 600f)
            host.renderFrame()
        }
        fingerUp(60f, 600f)
        settle()
        assertEquals(page + 1, model.page)
        assertEquals(listOf(Haptic.Tick), host.haptics)
    }

    @Test
    fun aDoubleTapOnAFreePlaceLocksTheScreenWhereTheSettingsSaySo() {
        tap(300f, 600f)
        tap(300f, 600f)
        host.renderPng()
        assertEquals(emptyList(), catalog.launched, "off by default")

        model.changeSettings { it.copy(doubleTapLock = true) }
        host.renderPng()
        tap(300f, 600f)
        tap(300f, 600f)
        host.renderPng()
        assertEquals(listOf("lock"), catalog.launched)
        assertTrue(LauncherSettings.of(model.settings.toMap()).doubleTapLock, "kept as a set line")

        // On an app it is two taps that open it, never a lock.
        catalog.launched.clear()
        val mail = centerOf("sample.mail")
        tap(mail.x, mail.y)
        tap(mail.x, mail.y)
        host.renderPng()
        assertFalse("lock" in catalog.launched)

        // Two taps that leave the edit mode lock nothing: the first one ended it.
        catalog.launched.clear()
        model.startEditing()
        host.renderPng()
        tap(300f, 600f)
        host.renderPng()
        tap(300f, 600f)
        host.renderPng()
        assertFalse(model.editing)
        assertEquals(emptyList(), catalog.launched)

        // Two taps far apart in time are two taps.
        catalog.launched.clear()
        tap(300f, 600f)
        host.advance(500)
        tap(300f, 600f)
        assertEquals(emptyList(), catalog.launched)
    }

    @Test
    fun withoutLockAccessADoubleTapSaysSoAndTheSettingsAskForIt() {
        catalog.lockAccess = false
        model.checkNotificationAccess()
        model.changeSettings { it.copy(doubleTapLock = true) }
        host.renderPng()
        tap(300f, 600f)
        tap(300f, 600f)
        host.renderFrame()
        assertEquals(emptyList(), catalog.launched)
        // Not silence: a hint says why, and goes by itself.
        assertTrue(window.shows("Double tap can't lock"))
        host.advance(LauncherModel.LOCK_HINT_MILLIS + LauncherModel.LOCK_HINT_FADE_MILLIS + 50)
        host.renderPng()
        assertFalse(window.shows("Double tap can't lock"), "it goes after a while")
        // A tap on it opens the setting.
        tap(300f, 600f)
        tap(300f, 600f)
        host.renderPng()
        window.click("lock-hint")
        assertEquals(listOf("lock-access"), catalog.launched)
        host.renderPng()
        assertFalse(window.shows("Double tap can't lock"))
        catalog.launched.clear()

        model.startEditing()
        model.openSettings()
        settle()
        host.scrollSettingsTo("allow-lock")
        window.click("allow-lock")
        assertEquals(listOf("lock-access"), catalog.launched)

        catalog.lockAccess = true
        model.checkNotificationAccess()
        host.renderPng()
        assertFalse(window.shows("Only an accessibility service"), "the row goes once it is on")
    }

    @Test
    fun theEditModeDragsAtOnceAndItsBadgesTakeAppsOff() {
        model.startEditing()
        host.renderPng()
        // No long press needed.
        val notes = centerOf("sample.notes")
        fingerDown(notes.x, notes.y)
        fingerMove(notes.x - 20f, notes.y)
        host.renderPng()
        val at = moveBeside("cell-0-8")
        liftFinger(at)
        assertEquals("sample.notes", model.pages.single()[8])
        assertTrue(model.editing, "dropping stays in the edit mode")

        // A tap on an app launches nothing here; its badge takes it off.
        window.click("sample.mail")
        host.renderPng()
        assertEquals(emptyList(), catalog.launched)
        val mail = window.boundsOf("sample.mail")
        window.mouseDown(mail.x + 6f, mail.y + 2f)
        window.mouseUp(mail.x + 6f, mail.y + 2f)
        host.renderPng()
        // After asking: a minus is easily touched by mistake.
        assertTrue("sample.mail" in model.pages.single())
        assertEquals("sample.mail", (model.pendingRemoval as? Removal.App)?.id)
        assertTrue(window.boundsOf("removal-confirm").width > 0f)
        window.click("removal-cancel")
        host.renderPng()
        assertNull(model.pendingRemoval)
        assertTrue("sample.mail" in model.pages.single(), "cancelled, it stays")
        window.mouseDown(mail.x + 6f, mail.y + 2f)
        window.mouseUp(mail.x + 6f, mail.y + 2f)
        host.renderPng()
        window.click("removal-confirm")
        host.renderPng()
        assertFalse("sample.mail" in model.pages.single())

        assertTrue(window.back())
        host.renderPng()
        assertFalse(model.editing)
    }

    @Test
    fun pagesAddedInTheEditModeStayOnlyWithAppsOnThem() {
        model.startEditing()
        host.renderPng()
        window.clickText("Add page")
        host.renderPng()
        assertEquals(2, model.pages.size)
        assertEquals(1, model.page)
        window.clickText("Done")
        host.renderPng()
        assertEquals(2, model.pages.size, "an added page stays, empty as it is")
        assertEquals(1, model.page)

        model.startEditing()
        model.showPage(0)
        host.renderPng()
        window.click("edit.remove-page")
        host.renderPng()
        assertTrue(window.shows("Remove page 1?"), "a page, its apps and widgets go only after a yes")
        assertTrue(window.shows("Its "), "it says what goes with the page")
        window.click("removal-cancel")
        host.renderPng()
        assertEquals(2, model.pages.size, "cancelled, the page stays")
        window.click("edit.remove-page")
        host.renderPng()
        window.click("removal-confirm")
        host.renderPng()
        assertEquals(listOf(page()), model.pages, "its apps go off the home screen")
        assertNull(model.clockSpot, "and its clock")
        window.clickText("Wallpaper")
        assertEquals(listOf("wallpaper"), catalog.launched)
    }

    @Test
    fun anAppDraggedOutOfTheDrawerLandsOnTheHomeScreen() {
        openDrawer()
        val terminal = centerOf("sample.terminal")
        fingerDown(terminal.x, terminal.y)
        holdFinger()
        host.renderPng()
        assertTrue(window.shows("Add to home"), "the long press opens the menu first")
        assertFalse(window.canScroll(terminal.x, terminal.y, 0f, 40f), "the list no longer takes the finger")
        fingerMove(terminal.x, terminal.y - 15f)
        host.renderPng()
        assertFalse(model.drawerOpen, "the drawer closes under the lifted app")
        assertEquals(DragSource.Drawer, model.drag?.source)
        assertTrue(window.shows("Cancel"))
        val at = moveBeside("cell-0-9")
        liftFinger(at)
        assertEquals(listOf("sample.mail", "sample.terminal", "sample.calendar"), model.pages.single().drop(clockCells).take(3))
    }

    /** The drawer with its search field tapped, and so with the soft keyboard. */
    private fun searchInDrawer() {
        openDrawer()
        val field = centerOf("search")
        tap(field.x, field.y)
        assertTrue(host.textInputActive)
    }

    @Test
    fun theKeyboardStaysWhileAFingerDragsBesideTheSearchField() {
        searchInDrawer()
        val app = centerOf("sample.terminal")
        // Aside, up and a little down, where the drawer comes back: none of it is a tap.
        for ((dx, dy) in listOf(-120f to 0f, 0f to -90f, 0f to 30f)) {
            fingerDown(app.x, app.y)
            fingerMove(app.x + dx / 2, app.y + dy / 2)
            fingerMove(app.x + dx, app.y + dy)
            host.advance(200)
            liftFinger(Point(app.x + dx, app.y + dy))
            host.advance(1000)
            host.renderPng()
            assertTrue(model.drawerOpen)
            assertTrue(host.textInputActive, "after a drag by ($dx, $dy)")
        }
    }

    @Test
    fun theKeyboardGoesWithTheDrawer() {
        searchInDrawer()
        val app = centerOf("sample.terminal")
        fingerDown(app.x, app.y)
        for (step in 1..6) fingerMove(app.x, app.y + step * 40f)
        liftFinger(Point(app.x, app.y + 240f))
        host.advance(1000)
        host.renderPng()
        assertFalse(model.drawerOpen)
        assertFalse(host.textInputActive, "pulled down")

        // An app dragged out of the drawer closes it too.
        searchInDrawer()
        fingerDown(app.x, app.y)
        holdFinger()
        fingerMove(app.x, app.y - 15f)
        host.renderPng()
        assertFalse(model.drawerOpen)
        liftFinger(moveBeside("cell-0-9"))
        assertFalse(host.textInputActive, "an app taken out")
    }

    @Test
    fun addToHomeFillsTheFirstFreeCellThenANewPage() {
        openDrawer()
        openMenuOn("sample.terminal")
        window.clickText("Add to home")
        host.renderPng()
        assertEquals("sample.terminal", model.pages.single()[clockCells + firstPage.size], "the first free cell")

        // 24 apps, three in the dock: the first page takes 12 beside the clock, the 13th starts a second.
        model.toggleDock(model.dock[0])
        model.toggleDock(model.dock[0])
        for (app in model.apps.filter { !model.isOnHome(it) && !model.isInDock(it) }) model.addToHome(app)
        assertEquals(listOf(LauncherModel.PAGE_SIZE - clockCells, 9), model.pages.map { appsOf(it).size })
        assertEquals(1, model.page, "it shows where the last one went")
    }

    @Test
    fun pagesAreSavedWithEmptyOnesAndAnOlderLayoutGetsTheFirstPage() {
        val layout = LauncherLayout(listOf("a"), listOf(listOf("b", null, "c"), emptyList(), listOf(null, "d")))
        assertEquals(layout, LauncherLayout.parse(layout.write()))
        assertTrue("page b - c\n" in layout.write())
        val older = "kpui-launcher 1\ndock sample.phone\n"
        val m = LauncherModel(catalog, LauncherClock { "09:41" to "today" }, store = MemoryStore(older))
        assertEquals(listOf("sample.phone"), m.dockIds)
        assertEquals(listOf(home(*firstPage.toTypedArray())), m.pages)
        // An app in the dock may be on a page too, but a page holds no app twice.
        val twice = "kpui-launcher 2\ndock sample.mail\npage sample.mail sample.maps sample.maps\n"
        assertEquals(listOf(page("sample.mail", "sample.maps")), LauncherModel(catalog, LauncherClock { "" to "" }, store = MemoryStore(twice)).pages)
    }

    // -----------------------------------------------------------------------------------------
    // The clock widget, the settings, the badges
    // -----------------------------------------------------------------------------------------

    @Test
    fun theClockIsAWidgetThatMovesToAnotherPageAndComesBackFromTheSettings() {
        val store = MemoryStore()
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        assertEquals(WidgetSpot(0, 0), model.clockSpot)
        model.addPage()
        model.showPage(0)
        model.startEditing()
        host.renderPng()

        // In the edit mode a press that moves lifts the clock at once.
        val clock = centerOf("clock")
        fingerDown(clock.x, clock.y)
        fingerMove(clock.x, clock.y + 20f)
        host.renderPng()
        assertTrue(model.widgetDrag != null)
        val at = restAtSide(1, "cell-0-11")
        assertEquals(1, model.page)
        assertEquals(WidgetSpot(1, 2), model.widgetDrag?.over, "the rows under the finger")
        assertEquals(HomeCell.WidgetLanding(2), model.pageCells(1)[8], "outlined there")
        liftFinger(at)
        assertEquals(WidgetSpot(1, 2), model.clockSpot)
        assertEquals(HomeCell.Free, model.pageCells(0)[0], "its old rows take apps now")
        assertEquals(WidgetSpot(1, 2), LauncherModel(catalog, LauncherClock { "" to "" }, store = store).clockSpot, "saved")

        // Its badge takes it off; the settings bring it back, at the first rows with room.
        window.click("remove-clock")
        host.renderPng()
        window.click("removal-confirm")
        host.renderPng()
        assertNull(model.clockSpot)
        window.click("edit.settings")
        host.renderPng()
        window.click("clock-shown")
        host.renderPng()
        assertEquals(WidgetSpot(0, 0), model.clockSpot)
        assertEquals(0, model.page)
    }

    @Test
    fun aClockOverAppsMovesThemAside() {
        val before = appsOf(model.pages[0])
        model.startEditing()
        host.renderPng()
        val clock = centerOf("clock")
        fingerDown(clock.x, clock.y)
        fingerMove(clock.x, clock.y + 20f)
        host.renderPng()
        val at = moveTo("cell-0-13")
        assertEquals(WidgetSpot(0, 3), model.widgetDrag?.over, "the rows under the finger, though apps are there")
        // While the finger is there the apps already show where they will go: in the rows the clock left.
        val shown = model.pageCells(0)
        assertEquals(before, shown.take(12).mapNotNull { (it as? HomeCell.App)?.app?.id })
        liftFinger(at)
        assertEquals(WidgetSpot(0, 3), model.clockSpot)
        assertEquals(before, appsOf(model.pages[0]), "every app stays on the page, in its order")
        assertTrue((12 until 20).all { model.pages[0][it] == null }, "nothing under the clock")
    }

    @Test
    fun aClockHeldOverAppsKeepsThemAside() {
        // The user's report: the apps only went away for a moment. The cells under the finger
        // are built anew inside the landing's outline, and their leave must not undo the enter.
        val before = appsOf(model.pages[0])
        model.startEditing()
        host.renderPng()
        val clock = centerOf("clock")
        fingerDown(clock.x, clock.y)
        fingerMove(clock.x, clock.y + 20f)
        host.renderPng()
        var at = moveTo("cell-0-13")
        val trail = ArrayList<WidgetSpot?>()
        repeat(8) { step ->
            at = Point(at.x + (if (step % 2 == 0) 3f else -3f), at.y + 2f)
            fingerMove(at.x, at.y)
            host.advance(16)
            host.renderPng()
            trail.add(model.widgetDrag?.over)
        }
        assertEquals<List<WidgetSpot?>>(List(8) { WidgetSpot(0, 3) }, trail, "the landing stays while the finger rests")
        assertEquals(before, model.pageCells(0).take(12).mapNotNull { (it as? HomeCell.App)?.app?.id })
        liftFinger(at)
        assertEquals(WidgetSpot(0, 3), model.clockSpot)
    }

    @Test
    fun aWidgetWhereAPageIsFullOfAppsLandsNowhere() {
        // Twelve apps fill the twelve cells beside the clock: there is no room to move any.
        val full = home(*Array(12) { "app$it" })
        assertTrue(LauncherModel.shove(full, WidgetSpot(0, 3), BooleanArray(LauncherModel.PAGE_SIZE) { it < 8 }) == null)
        val some = home("a", "b", "c", "d", "e")
        val moved = LauncherModel.shove(some, WidgetSpot(0, 2, 1), BooleanArray(LauncherModel.PAGE_SIZE) { it < 8 })
        assertEquals(listOf("a", "b", "c", "d", "e"), appsOf(moved!!), "in their order, after the widget")
        assertEquals(page(*arrayOfNulls<String>(12), "a", "b", "c", "d", "e"), moved)
    }

    @Test
    fun theSettingsMoveTheSearchToTheBottomAndAreSaved() {
        val store = MemoryStore()
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        model.startEditing()
        host.renderPng()
        window.click("edit.settings")
        host.renderPng()
        window.click("search-bottom")
        window.click("clock-center")
        host.renderPng()
        assertEquals(SearchBarPlace.Bottom, model.settings.searchBar)
        assertEquals(ClockAlign.Center, model.settings.clockAlign)
        // A screen reader hears which one is on, not only that there are two.
        assertEquals(true, window.semantics().find("Centred")!!.selected)
        assertEquals(false, window.semantics().find("Left")!!.selected)
        assertTrue(window.back())
        host.renderPng()
        assertFalse(model.settingsOpen)
        assertTrue(model.editing, "back closes the settings first")

        model.stopEditing()
        openDrawer()
        assertTrue(window.boundsOf("search").y > window.boundsOf("sample.weather").y, "the search is under the apps")
        val again = LauncherModel(catalog, LauncherClock { "" to "" }, store = store)
        assertEquals(model.settings, again.settings)
        assertEquals(LauncherSettings(), LauncherSettings.of(mapOf("search" to "sideways", "badges" to "maybe")), "unknown values keep the default")
    }

    @Test
    fun theSettingsAreAPageOverTheHomeScreen() {
        model.wallpaperTone = WallpaperTone.Light
        model.startEditing()
        host.renderPng()
        assertTrue(model.darkSigns)
        window.click("edit.settings")
        host.renderPng()
        val page = window.boundsOf("settings")
        assertEquals(Rect(0f, 0f, 390f, 800f), page, "the whole screen")
        assertFalse(model.darkSigns, "the phone's clock can be read on the dark page")
        for (group in listOf("Clock", "Icons", "All apps")) assertTrue(window.shows(group), group)

        // A tap or a swipe between the rows is not for the home screen under it.
        tap(195f, window.boundsOf("clock-large").bottom + 24f)
        fingerDown(300f, 200f)
        for (step in 1..6) fingerMove(300f - step * 40f, 200f)
        window.touchUp(0, 60f, 200f, host.timeNanos / 1_000_000)
        host.renderPng()
        assertTrue(model.settingsOpen && model.editing)
        assertEquals(0, model.page)

        // The arrow at the top goes back to where the settings were opened.
        window.click("back")
        host.renderPng()
        assertFalse(model.settingsOpen)
        assertTrue(model.editing, "the edit mode stays")
        assertTrue(window.find { it.key == "settings-rows" }.isEmpty())
        assertNull(model.drag)
    }

    @Test
    fun onItsSideThePhoneScrollsTheSettingsUnderTheirTitle() {
        host.dispose()
        host = HeadlessWindow(832, 384, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        model.openSettings()
        host.renderPng()
        val rows = window.boundsOf("settings-rows")
        assertEquals(384f, window.boundsOf("settings").height, "the page fits the window")
        assertTrue(window.find { it.key == "guide-again" }.none { it.isVisible }, "the last rows are below, to scroll to")
        host.scrollSettingsTo("double-tap-lock")
        window.click("double-tap-lock")
        host.renderPng()
        assertTrue(model.settings.doubleTapLock)
        host.scrollSettingsTo("guide-again")
        assertTrue(window.boundsOf("guide-again").width <= 640f, "not across the whole width: a label stays near its choices")
        assertTrue(window.boundsOf("guide-again").y >= rows.y, "under the title")
    }

    @Test
    fun theSettingsStayWhereTheyWereScrolledUnderAPageOfTheirs() {
        model.openSettings()
        host.renderPng()
        val rows = window.boundsOf("settings-rows")
        window.scroll(rows.x + rows.width / 2f, rows.y + rows.height / 2f, 0f, 2000f)
        host.renderPng()
        val before = window.boundsOf("look-open")
        window.click("look-open")
        settle()
        assertTrue(model.lookOpen)
        assertTrue(window.back())
        settle()
        assertTrue(model.settingsOpen && !model.lookOpen, "one page back, not all the way")
        assertEquals(before, window.boundsOf("look-open"))
        // Closed for a look at what changed and opened again, they are where they were left.
        model.closeSettings()
        settle()
        model.openSettings()
        settle()
        assertEquals(before, window.boundsOf("look-open"))
    }

    @Test
    fun aRowOfTheSettingsHasRoomForAFinger() {
        model.openSettings()
        host.renderPng()
        for (key in listOf("clock-shown", "icon-size-small", "badges-off", "search-top")) {
            host.scrollSettingsTo(key)
            // The track around a choice belongs to it as far as the eye goes: 44 with it.
            assertTrue(window.boundsOf(key).height >= 38f, key)
        }
        host.scrollSettingsTo("search-engine")
        assertTrue(window.boundsOf("search-engine").height >= 44f)
    }

    /** A launcher on [store] whose settings put the drawer in the user's order, its drawer open. */
    private fun openArrangedDrawer(store: MemoryStore) {
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        model.openSettings()
        host.renderPng()
        host.scrollSettingsTo("drawer-custom")
        window.click("drawer-custom")
        host.renderPng()
        assertEquals(DrawerOrder.Custom, model.settings.drawerOrder)
        model.stopEditing()
        openDrawer()
    }

    @Test
    fun inTheUsersOrderAnAppMovesAboutTheDrawerAndStaysThere() {
        val store = MemoryStore()
        openArrangedDrawer(store)
        assertEquals("sample.browser", model.visibleApps.first().id, "it starts by name")
        val home = model.pages
        lift("sample.terminal")
        assertTrue(model.drawerOpen, "the drawer stays under the lifted app")
        assertTrue(model.dragInDrawer)
        assertTrue(window.shows("Home screen"))
        val at = moveBeside("drawer-cell-0-sample.browser")
        assertEquals(HomeCell.Landing, model.drawerEntries().first(), "the apps make room at the first cell")
        liftFinger(at)
        assertEquals(listOf("sample.terminal", "sample.browser", "sample.calculator"), model.visibleApps.take(3).map { it.id })
        assertTrue(model.drawerOpen)
        assertTrue(window.boundsOf("sample.terminal").x < window.boundsOf("sample.browser").x, "and shows it there")
        assertEquals(home, model.pages, "the home screen is as it was")

        val again = LauncherModel(catalog, LauncherClock { "" to "" }, store = store)
        assertEquals(model.visibleApps, again.visibleApps, "the order is saved")
        again.changeSettings { it.copy(drawerOrder = DrawerOrder.Alphabetical) }
        assertEquals("sample.browser", again.visibleApps.first().id, "by name again, the order is kept for later")
        again.changeSettings { it.copy(drawerOrder = DrawerOrder.Custom) }
        assertEquals("sample.terminal", again.visibleApps.first().id)
        again.search("ter")
        assertEquals(listOf("sample.terminal"), again.visibleApps.map { it.id }, "the search finds as before")
    }

    @Test
    fun appsThatMakeRoomInTheDrawerGlideToTheirNewCells() {
        openArrangedDrawer(MemoryStore())
        lift("sample.terminal")
        val first = window.boundsOf("drawer-cell-0-sample.browser")
        // Beside the icon, where the apps make room after a rest.
        window.mouseMove(first.x + 6f, first.y + first.height / 2)
        host.renderFrame()
        host.advance(300)
        host.renderFrame()
        host.renderFrame()
        host.advance(16)
        host.renderFrame()
        val cell = window.boundsOf("drawer-cell-1-sample.browser")
        assertTrue(window.boundsOf("sample.browser").x < cell.x, "Browser starts from its old cell, not at the new one")
        host.advance(300)
        host.renderPng()
        val late = window.boundsOf("sample.browser")
        assertTrue(late.x > cell.x && late.right < cell.right, "and arrives there")
        window.mouseUp(first.x + 6f, first.y + first.height / 2)
        host.renderPng()
    }

    /** What the drawer shows from its first cell on: apps by id, folders with their apps. */
    private fun drawer(count: Int, of: LauncherModel = model) = of.drawerEntries().take(count).map { cell ->
        when (cell) {
            is HomeCell.App -> cell.app.id.removePrefix("sample.")
            is HomeCell.Folder -> cell.apps.map { it.id.removePrefix("sample.") }
            else -> null
        }
    }

    /** Draws the window, into `build/launcher-drawer/` to look at. */
    private fun picture(name: String) =
        File("build/launcher-drawer").apply { mkdirs() }.resolve("$name.png").writeBytes(host.renderPng())

    /** Drops [id] onto the icon of [onto] in the drawer. */
    private fun dropOntoInDrawer(id: String, onto: String) {
        lift(id)
        liftFinger(moveTo(keyOfDrawerCell(onto)))
    }

    private fun keyOfDrawerCell(id: String): String =
        "drawer-cell-${model.drawerEntries().indexOfFirst { it is HomeCell.App && it.app.id == id || it is HomeCell.Folder && it.folder.id == id }}-$id"

    @Test
    fun appsOnOneAnotherInTheDrawerBecomeAFolderThere() {
        val store = MemoryStore()
        openArrangedDrawer(store)
        val home = model.pages
        assertEquals(listOf("browser", "calculator", "calendar"), drawer(3))
        lift("sample.terminal")
        val onto = moveTo("drawer-cell-1-sample.calculator")
        assertEquals(DropSlot.DrawerFolder("sample.calculator"), model.drag?.over)
        val entries = model.drawerEntries()
        assertTrue(HomeCell.Landing in entries, "the place it came from stays while it is over an icon")
        picture("drawer-onto")
        liftFinger(onto)
        assertEquals(listOf("browser", listOf("calculator", "terminal"), "calendar"), drawer(3))
        assertTrue(model.drawerOpen)
        assertEquals(home, model.pages, "the home screen is as it was")
        assertTrue(model.folders.isEmpty())
        val folder = (model.drawerEntries()[1] as HomeCell.Folder).folder.id

        dropOntoInDrawer("sample.browser", folder)
        assertEquals(listOf(listOf("calculator", "terminal", "browser"), "calendar"), drawer(2))
        picture("drawer-folder")

        window.click(folder)
        host.advance(300)
        picture("drawer-folder-open")
        assertEquals(folder, model.openFolder)
        model.renameFolder(folder, "Tools & more")
        host.renderPng()

        val again = LauncherModel(catalog, LauncherClock { "" to "" }, store = store)
        assertEquals(drawer(9), drawer(9, again), "saved")
        assertEquals("Tools & more", again.folder(folder)?.name)
        again.search("calc")
        assertEquals("sample.calculator", again.visibleApps.first().id, "the search looks into it")
        again.search("")
        again.changeSettings { it.copy(drawerOrder = DrawerOrder.Alphabetical) }
        assertEquals(listOf("browser", "calculator", "calendar"), drawer(3, again), "by name there are no folders")
        again.changeSettings { it.copy(drawerOrder = DrawerOrder.Custom) }
        assertEquals(drawer(9), drawer(9, again), "and they are kept")

        window.back()
        host.renderPng()
        assertNull(model.openFolder)
        assertTrue(model.drawerOpen, "back closes the folder, not the drawer")
    }

    // Apps on a memory card

    @Test
    fun appsOnAMissingCardKeepTheirPlaces() {
        val maps = "sample.maps"
        val phone = "sample.phone"
        val store = MemoryStore()
        val first = LauncherModel(catalog, LauncherClock { "09:41" to "today" }, store = store)
        model.kids.toggle(maps)
        val dock = model.dockIds
        val pages = model.pages
        assertTrue(phone in dock && pages.any { maps in it })

        catalog.onMissingCard = setOf(maps, phone)
        model.refresh()
        host.renderPng()
        assertEquals(dock, model.dockIds)
        assertEquals(pages, model.pages)
        assertTrue(window.shows("On the SD card"))
        assertTrue(model.apps.none { it.id == maps }, "the drawer has only what can be opened")
        picture("sd-card-missing")
        assertEquals(listOf(maps), model.kidsApps.map { it.id })
        model.openMenu(model.kidsApps.single(), Point(100f, 300f))
        host.renderPng()
        assertTrue(window.shows("Remove from home") && !window.shows("Name and icon"))
        model.closeMenu()

        // The phone was started, and the launcher is there before the card is.
        first.refresh()
        first.startEditing()
        first.addPage()
        val later = LauncherModel(catalog, LauncherClock { "09:41" to "today" }, store = store)
        assertEquals(dock, later.dockIds)
        assertEquals(pages.first(), later.pages.first())
        catalog.onMissingCard = emptySet()
        later.refresh()
        assertEquals("Phone", later.dock.first().label)
        assertFalse(later.isAbsent(phone))
    }

    // Work apps

    @Test
    fun workAppsHaveATabOfTheirOwnInTheDrawer() {
        openDrawer()
        assertFalse(window.shows("Personal"), "no tabs without a work profile")
        val own = model.visibleApps
        catalog.workLabels = listOf("Mail", "Calendar", "Files")
        model.refresh()
        host.renderPng()
        assertEquals(own, model.visibleApps, "the user's own apps first")
        window.clickText("Work")
        host.renderPng()
        assertEquals(listOf("sample.calendar@work", "sample.files@work", "sample.mail@work"), model.visibleApps.map { it.id })
        assertTrue(window.shows("Files") && !window.shows("Browser"))
        picture("drawer-work")
        window.click("sample.files@work")
        assertEquals("sample.files@work", catalog.launched.last())

        model.search("mail")
        host.renderPng()
        assertEquals(setOf("sample.mail", "sample.mail@work"), model.visibleApps.map { it.id }.toSet(), "the search finds both")
        assertFalse(window.shows("Personal"))
        assertNotNull(window.semantics().find("Mail, work"), "a screen reader tells them apart")
        model.search("")
        host.renderPng()

        catalog.workLabels = emptyList()
        model.refresh()
        host.renderPng()
        assertEquals(own, model.visibleApps, "the profile is gone, and its tab with it")
        assertFalse(window.shows("Personal"))
    }

    @Test
    fun workAppsArePausedAndTurnedOnInTheirTab() {
        catalog.workLabels = listOf("Mail")
        model.refresh()
        openDrawer()
        assertFalse(window.shows("Turn on"))
        window.clickText("Work")
        host.renderPng()
        window.click("pause-work")
        // The system tells the launcher once it has done it.
        model.refresh()
        host.renderPng()
        assertTrue(window.shows("Work apps are paused"))
        assertFalse(window.shows("Mail"))
        picture("drawer-work-paused")
        window.clickText("Personal")
        host.renderPng()
        assertTrue(window.shows("Mail"), "the user's own go on")
        window.clickText("Work")
        host.renderPng()
        window.clickText("Turn on")
        model.refresh()
        host.renderPng()
        assertTrue(window.shows("Mail"))
    }

    @Test
    fun workAppsAndTheUsersOwnAreArrangedEachByThemselves() {
        catalog.workLabels = listOf("Mail", "Calendar", "Files", "Maps")
        val store = MemoryStore()
        openArrangedDrawer(store)
        dropOntoInDrawer("sample.terminal", "sample.browser")
        val own = drawer(30)
        assertEquals(listOf("browser", "terminal"), own.first())
        model.showWork(true)
        host.renderPng()
        assertEquals(listOf("calendar@work", "files@work", "mail@work", "maps@work"), drawer(9))
        lift("sample.maps@work")
        liftFinger(moveBeside("drawer-cell-0-sample.calendar@work"))
        dropOntoInDrawer("sample.mail@work", "sample.files@work")
        assertEquals(listOf("maps@work", "calendar@work", listOf("files@work", "mail@work")), drawer(9))
        model.showWork(false)
        assertEquals(own, drawer(30), "arranging the one leaves the other as it was")

        val again = LauncherModel(catalog, LauncherClock { "" to "" }, store = store)
        assertEquals(own, drawer(30, again))
        again.showWork(true)
        assertEquals(listOf("maps@work", "calendar@work", listOf("files@work", "mail@work")), drawer(9, again), "both are saved")
    }

    @Test
    fun anAppLeavesTheDrawersFolderAndTheLastOneIsAnAppAgain() {
        openArrangedDrawer(MemoryStore())
        val all = model.drawerEntries().size
        dropOntoInDrawer("sample.terminal", "sample.calculator")
        assertEquals(all - 1, model.drawerEntries().size)
        val folder = (model.drawerEntries()[1] as HomeCell.Folder).folder.id

        // Lifted out and let go over nothing it goes back.
        window.click(folder)
        host.advance(300)
        host.renderPng()
        val at = lift("sample.terminal")
        assertNull(model.openFolder, "the folder closes under it")
        assertTrue(model.dragInDrawer)
        fingerMove(at.x, 4f)
        model.cancelDrag()
        liftFinger(at)
        assertEquals(listOf("browser", listOf("calculator", "terminal")), drawer(2))

        window.click(folder)
        host.advance(300)
        host.renderPng()
        lift("sample.terminal")
        liftFinger(moveBeside("drawer-cell-0-sample.browser"))
        assertEquals(listOf("terminal", "browser", "calculator", "calendar"), drawer(4))
        assertEquals(all, model.drawerEntries().size)
        assertNull(model.folder(folder))
    }

    @Test
    fun aFolderOfTheDrawerMovesThereAndCanBeTakenApart() {
        openArrangedDrawer(MemoryStore())
        dropOntoInDrawer("sample.terminal", "sample.calculator")
        val folder = (model.drawerEntries()[1] as HomeCell.Folder).folder.id
        lift(folder)
        assertFalse(window.shows("Home screen"), "it is the drawer's")
        assertTrue(window.shows("Remove folder"))
        val at = moveTo("drawer-cell-0-sample.browser")
        assertEquals(DropSlot.Drawer(0), model.drag?.over, "a folder goes into no other")
        picture("drawer-folder-moved")
        liftFinger(at)
        assertEquals(listOf(listOf("calculator", "terminal"), "browser", "calendar"), drawer(3))
        lift(folder)
        liftFinger(moveTo("drop-ungroup"))
        assertEquals(listOf("calculator", "terminal", "browser", "calendar"), drawer(4))
    }

    @Test
    fun anUninstalledAppLeavesTheDrawersFolder() {
        val store = MemoryStore()
        openArrangedDrawer(store)
        dropOntoInDrawer("sample.terminal", "sample.calculator")
        val fewer = object : AppCatalog by catalog {
            var gone = false
            override fun apps() = catalog.apps().filter { !gone || it.id != "sample.terminal" }
        }
        val other = LauncherModel(fewer, LauncherClock { "" to "" }, store = store)
        assertEquals(listOf("browser", listOf("calculator", "terminal")), drawer(2, other))
        fewer.gone = true
        other.refresh()
        assertEquals(listOf("browser", "calculator", "calendar"), drawer(3, other))
    }

    @Test
    fun appsThatMakeRoomInTheDockGlideToTheirNewSlots() {
        lift("sample.phone")
        val target = window.boundsOf("dock-slot-2")
        window.mouseMove(target.x + target.width / 2, target.y + target.height / 2)
        host.renderFrame()
        host.renderFrame()
        host.advance(16)
        host.renderFrame()
        assertNull(model.dockEntries()[2], "Phone would land third")
        val slot = window.boundsOf("dock-slot-0")
        val early = window.boundsOf("sample.messages")
        assertTrue(early.x + early.width / 2 > slot.right, "Messages starts from its old slot, not at the new one")
        host.advance(300)
        host.renderPng()
        val late = window.boundsOf("sample.messages")
        assertTrue(late.x >= slot.x && late.right <= slot.right, "and arrives in its new one")
        window.mouseUp(target.x + target.width / 2, target.y + target.height / 2)
        host.renderPng()
        assertEquals(listOf("sample.messages", "sample.browser", "sample.phone"), model.dockIds.take(3))
    }

    @Test
    fun fromTheUsersOrderAnAppIsCarriedOntoTheHomeScreen() {
        openArrangedDrawer(MemoryStore())
        val before = model.visibleApps
        lift("sample.terminal")
        moveTo("drop-home")
        assertFalse(model.drawerOpen, "the drawer goes")
        assertFalse(model.dragInDrawer)
        assertEquals(DragSource.Drawer, model.drag?.source)
        settle()
        val at = moveBeside("cell-0-9")
        liftFinger(at)
        assertEquals(listOf("sample.mail", "sample.terminal", "sample.calendar"), model.pages.single().drop(clockCells).take(3))
        assertEquals(before, model.visibleApps, "the drawer's order is as it was")
    }

    @Test
    fun withTheSearchAtTheBottomTheDrawersDropBarIsThereToo() {
        openArrangedDrawer(MemoryStore())
        model.changeSettings { it.copy(searchBar = SearchBarPlace.Bottom) }
        host.renderPng()
        lift("sample.terminal")
        val bar = window.boundsOf("drop-home")
        assertTrue(bar.y > window.boundsOf("sample.weather").bottom, "under the apps, over the search field")
        assertTrue(bar.y < window.boundsOf("search").bottom)
        window.mouseUp(bar.x + 10f, bar.y - 200f)
        host.renderPng()
    }

    @Test
    fun theDrawersOrderIsReadAndWritten() {
        val layout = LauncherLayout(listOf("a"), drawer = listOf("b", "c"))
        assertEquals(layout, LauncherLayout.parse(layout.write()))
        assertEquals(emptyList(), LauncherLayout.parse(LauncherLayout(listOf("a")).write())?.drawer)
        assertEquals(DrawerOrder.Alphabetical, LauncherSettings.of(mapOf("drawer-order" to "shuffled")).drawerOrder)
    }

    @Test
    fun theSettingsChangeIconSizeNamesAndBadgesAndKeepThem() {
        val store = MemoryStore()
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store)
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        model.badges = mapOf("sample.mail" to 3)
        host.renderPng()
        val normal = window.boundsOf("sample.mail").width
        assertTrue(window.shows("Mail") && window.shows("3"))

        model.startEditing()
        model.openSettings()
        settle()
        window.click("icon-size-large")
        window.click("labels-off")
        window.click("badges-dot")
        model.closeSettings()
        model.stopEditing()
        settle()
        assertTrue(window.boundsOf("sample.mail").width > normal, "a larger icon")
        assertFalse(window.shows("Mail"), "no names on the home pages")
        assertFalse(window.shows("3"), "a dot, not the number")
        // The drawer keeps its names.
        window.clickText("All apps")
        settle()
        assertTrue(window.shows("Mail"))

        val again = LauncherSettings.of(LauncherLayout.parse(store.load())!!.settings)
        assertEquals(IconSize.Large, again.iconSize)
        assertFalse(again.homeLabels)
        assertEquals(BadgeStyle.Dot, again.badgeStyle)
        assertEquals(LauncherSettings(), LauncherSettings.of(mapOf("icon-size" to "huge", "badge-style" to "stars")), "unknown values keep the default")
    }

    @Test
    fun iconsShowHowManyNotificationsTheirAppHas() {
        model.badges = mapOf("sample.mail" to 3, "sample.phone" to 120)
        host.renderPng()
        assertTrue(window.shows("3"))
        assertTrue(window.shows("99+"))
        model.changeSettings { it.copy(badges = false) }
        host.renderPng()
        assertFalse(window.shows("3"))
    }

    @Test
    fun badgesCountWhatIsNewNotWhatIsShown() {
        val counts = countBadges(
            listOf(
                // A paused player keeps its controls without being ongoing.
                PostedNotification("music", media = true),
                PostedNotification("music", ongoing = true, category = "transport"),
                PostedNotification("download", category = "progress"),
                PostedNotification("quiet", canShowBadge = false),
                // A chat: the summary repeats the conversations, which count their messages.
                PostedNotification("chat", groupSummary = true, number = 9),
                PostedNotification("chat", messages = 3),
                PostedNotification("chat", messages = 2),
                PostedNotification("chat", messages = 0),
                PostedNotification("mail", number = 4),
                PostedNotification("mail"),
            ),
        )
        assertEquals(mapOf("chat" to 5, "mail" to 5), counts)
    }

    @Test
    fun whatAChatAppPostsQuietlyIsNoNewMessage() {
        val quiet = listOf(
            // "Checking for new messages", a finished backup: no sound, and no message in them.
            PostedNotification("chat", silent = true),
            PostedNotification("chat", silent = true, number = 1),
            PostedNotification("chat", empty = true),
        )
        assertEquals(emptyMap(), countBadges(quiet))
        // A muted group, or a mailbox without a sound, still has something to read.
        val muted = listOf(
            PostedNotification("chat", silent = true, messages = 2),
            PostedNotification("mail", silent = true, category = "email"),
        )
        assertEquals(mapOf("chat" to 2, "mail" to 1), countBadges(quiet + muted))
    }

    @Test
    fun withoutAccessTheSettingsAskForIt() {
        catalog.notificationAccess = false
        model.refresh()
        model.openSettings()
        host.renderPng()
        window.click("allow-notifications")
        assertEquals(listOf("notification-access"), catalog.launched)
    }

    // -----------------------------------------------------------------------------------------
    // Widgets of apps (H8): kpui-drawn samples here, Android's widgets in the same cells
    // -----------------------------------------------------------------------------------------

    /** Sample widgets that remember what the launcher told them, as Android's host is told. */
    private class RecordingWidgets(private val known: Boolean = true, private val configurable: Boolean = false) : LauncherWidgets {
        private val samples = SampleWidgets()
        val shown = ArrayList<Set<String>>()
        val deleted = ArrayList<String>()
        val configured = ArrayList<String>()

        override fun providers() = samples.providers()
        override fun create(provider: WidgetProvider, done: (String?) -> Unit) = samples.create(provider, done)
        val gone = HashSet<String>()

        override fun describe(id: String) = if (known && id !in gone) samples.describe(id)?.copy(configurable = configurable) else null
        override fun configure(id: String) { configured.add(id) }
        override fun show(ids: Set<String>) {
            samples.show(ids)
            shown.add(ids)
        }
        override fun delete(id: String) { deleted.add(id) }
    }

    private fun openWith(store: MemoryStore, widgets: LauncherWidgets) {
        model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store, widgetHost = widgets)
        host.dispose()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
    }

    /** Adds the sample widget [kind] (`Weather`, `NowPlaying`, `SmallWeather`) through the edit mode's picker. */
    private fun pickWidget(kind: String) {
        model.startEditing()
        host.renderPng()
        window.click("edit.widgets")
        host.renderPng()
        window.click("widget-app-kpui")
        host.renderPng()
        window.click("pick-sample-$kind")
        host.renderPng()
    }

    @Test
    fun aWidgetFromThePickerTakesRowsWhereThereIsRoomAndIsSaved() {
        val store = MemoryStore()
        val widgets = RecordingWidgets()
        openWith(store, widgets)
        pickWidget("Weather")
        assertFalse(model.widgetPickerOpen)
        // The first page has the clock and the apps: the weather goes onto a new page.
        val id = "sample-Weather-1"
        assertEquals(WidgetSpot(1, 0, 2), model.widgets[id])
        assertEquals(1, model.page)
        assertEquals(HomeCell.Widget(id, 2), model.pageCells(1)[4])
        assertEquals(setOf(id), widgets.shown.last(), "the host shows it")
        // Its box is a platform view, which a host with native views fills; here kpui draws it.
        assertTrue(window.shows("18°"))
        val box = host.platformViews.single()
        assertEquals(LauncherModel.widgetKey(id), box.key)
        assertTrue(box.shown, "nothing covers it, the edit mode's badge included")
        // A one-row widget fits under it on the same page.
        pickWidget("NowPlaying")
        assertEquals(WidgetSpot(1, 2, 1), model.widgets["sample-NowPlaying-2"])
        assertTrue(window.shows("Golden Hour"))
        val again = LauncherModel(catalog, LauncherClock { "" to "" }, store = store, widgetHost = RecordingWidgets())
        assertEquals(model.widgets, again.widgets, "saved, with their heights")
    }

    @Test
    fun aWidgetDraggedOntoAnotherPushesItAside() {
        openWith(MemoryStore(), RecordingWidgets())
        pickWidget("SmallWeather")
        val id = model.widgets.keys.single { it != LauncherModel.CLOCK }
        val page = model.widgets.getValue(id).page
        // Under the clock, with the apps moved aside.
        assertEquals(WidgetSpot(0, 2, 2, 0, 2), model.widgets[id])
        // The clock goes down onto the weather: the weather takes the rows the clock left.
        model.startWidgetDrag(Point(0f, 0f), LauncherModel.CLOCK)
        model.dragOver(DropSlot.Page(page, 2 * LauncherModel.COLUMNS))
        val before = window.boundsOf("widget-$id").y
        val over = model.widgetDrag!!.over!!
        assertEquals(WidgetSpot(page, 2), over, "it lands on the weather")
        // The weather glides up to the rows the clock left, as an app glides, not jumping there.
        host.renderFrame()
        assertEquals(before, window.boundsOf("widget-$id").y, "it starts where it was")
        host.advance(120)
        host.renderFrame()
        val gliding = window.boundsOf("widget-$id").y
        host.advance(400)
        host.renderPng()
        val after = window.boundsOf("widget-$id").y
        assertTrue(after < before, "it moved up: $before -> $after")
        assertTrue(gliding < before && gliding > after, "on its way: $before, $gliding, $after")
        assertEquals(WidgetSpot(0, 0, 2, 0, 2), model.shownWidgets(page)[id])
        val shown = model.shownWidgets(page).getValue(id)
        assertTrue((0 until LauncherModel.PAGE_SIZE).none { over.covers(it, LauncherModel.COLUMNS) && shown.covers(it, LauncherModel.COLUMNS) }, "the weather stands aside while the clock is over it: $shown")
        host.renderPng()
        model.drop()
        val weather = model.widgets.getValue(id)
        assertEquals(shown, weather, "it stays where it was shown")
        assertEquals(over, model.widgets.getValue(LauncherModel.CLOCK))
        assertTrue((0 until LauncherModel.PAGE_SIZE).none { over.covers(it, LauncherModel.COLUMNS) && weather.covers(it, LauncherModel.COLUMNS) })
        // Every app is still on a page, none under a widget.
        for ((i, cell) in model.pages[page].withIndex()) {
            if (cell != null) assertTrue(model.widgets.values.none { it.page == page && it.covers(i, LauncherModel.COLUMNS) }, "app at $i under a widget")
        }
    }

    @Test
    fun aWidgetWithSettingsOpensThemFromTheEditMode() {
        val widgets = RecordingWidgets(configurable = true)
        openWith(MemoryStore(), widgets)
        pickWidget("Weather")
        val id = "sample-Weather-1"
        val spot = model.widgets[id]
        // The edit mode is still on after the pick: the settings button is at the other corner.
        window.click("configure-$id")
        host.renderPng()
        assertEquals(listOf(id), widgets.configured)
        assertEquals(spot, model.widgets[id], "the layout stays")
        assertTrue(host.platformViews.single().shown, "the button sits beside the widget, not over it")

        // A widget without settings has no such button.
        openWith(MemoryStore(), RecordingWidgets())
        pickWidget("Weather")
        assertTrue(runCatching { window.boundsOf("configure-$id") }.isFailure)
    }

    @Test
    fun thePickerListsAppsAndShowsOneAppsWidgetsWithPreviews() {
        openWith(MemoryStore(), RecordingWidgets())
        model.startEditing()
        host.renderPng()
        window.click("edit.widgets")
        host.renderPng()
        assertTrue(window.shows("4 widgets"), "the app, with how many it has")
        assertTrue(runCatching { window.boundsOf("pick-sample-Weather") }.isFailure, "its widgets one tap further")
        window.click("widget-app-kpui")
        host.renderPng()
        assertEquals("kpui", model.widgetPickerApp)
        assertTrue(window.boundsOf("pick-sample-Weather").height > 0f)
        window.click("widgets-back")
        host.renderPng()
        assertNull(model.widgetPickerApp)
    }

    @Test
    fun anAppsWidgetListStartsAtTheTop() {
        openWith(MemoryStore(), RecordingWidgets())
        host.dispose()
        host = HeadlessWindow(390, 420, clock = VirtualClock()) { LauncherView(model) }
        model.startEditing()
        host.renderPng()
        window.click("edit.widgets")
        host.renderPng()
        window.click("widget-app-kpui")
        host.renderPng()
        val top = window.boundsOf("pick-sample-Weather").y
        val at = centerOf("pick-sample-Weather")
        window.scroll(at.x, at.y, 0f, 120f)
        host.renderPng()
        assertTrue(window.boundsOf("pick-sample-Weather").y < top - 20f, "the list scrolls")
        window.click("widgets-back")
        host.renderPng()
        window.click("widget-app-kpui")
        host.renderPng()
        assertEquals(top, window.boundsOf("pick-sample-Weather").y, "back at the top")
    }

    @Test
    fun aSidewaysSwipeOverAllAppsTurnsThePageAndOpensNothing() {
        model.addPage()
        model.showPage(0)
        host.renderPng()
        val at = centerOf("home.apps")
        fingerDown(at.x + 60f, at.y)
        fingerMove(at.x + 20f, at.y)
        fingerMove(at.x - 80f, at.y)
        fingerUp(at.x - 80f, at.y)
        host.renderPng()
        assertFalse(model.drawerOpen)
        assertEquals(1, model.page)
    }

    @Test
    fun aPhoneOnItsSideHasTheDockAtTheSideAndRowsThatFit() {
        host.dispose()
        host = HeadlessWindow(832, 384, clock = VirtualClock()) { LauncherView(model) }
        host.renderPng()
        val first = window.boundsOf("dock-slot-0")
        val second = window.boundsOf("dock-slot-1")
        assertEquals(first.x, second.x, "the dock is a column")
        assertTrue(first.x > 700f, "at the right")
        // The third row (Mail) under the clock, the fourth (Weather) in the other half: no row
        // overlaps another.
        val mail = window.boundsOf("sample.mail")
        val weather = window.boundsOf("sample.weather")
        assertTrue(mail.right <= weather.x, "halves apart: ${mail.right} > ${weather.x}")
        assertTrue(window.boundsOf("clock").bottom <= mail.y + 1f, "the clock above the apps")
        assertTrue(first.x >= window.boundsOf("cell-0-15").right, "the pages beside the dock")
    }

    @Test
    fun aWidgetIsDraggedRemovedAndItsHostIsToldItIsGone() {
        val widgets = RecordingWidgets()
        openWith(MemoryStore(), widgets)
        // Onto the page shown: a new, empty one.
        model.addPage()
        pickWidget("NowPlaying")
        val id = "sample-NowPlaying-1"
        assertEquals(WidgetSpot(1, 0, 1), model.widgets[id])

        // In the edit mode a press that moves lifts it; it lands on the rows under the finger.
        val start = centerOf("widget-$id")
        fingerDown(start.x, start.y)
        fingerMove(start.x, start.y + 20f)
        host.renderPng()
        assertEquals(id, model.widgetDrag?.id)
        assertTrue(host.platformViews.isEmpty(), "lifted, it is no box on the page")
        val at = moveTo("cell-1-13")
        assertEquals(WidgetSpot(1, 3, 1), model.widgetDrag?.over)
        assertEquals(HomeCell.WidgetLanding(1), model.pageCells(1)[12])
        liftFinger(at)
        assertEquals(WidgetSpot(1, 3, 1), model.widgets[id])
        assertTrue(widgets.deleted.isEmpty())

        window.click("remove-$id")
        host.renderPng()
        assertTrue(widgets.deleted.isEmpty(), "not before the user said yes")
        window.click("removal-confirm")
        host.renderPng()
        assertNull(model.widgets[id])
        assertEquals(listOf(id), widgets.deleted)
        assertEquals(emptySet(), widgets.shown.last())
    }

    @Test
    fun aNarrowWidgetStandsLeftInTheMiddleOrRightWithAppsBesideIt() {
        openWith(MemoryStore(), RecordingWidgets())
        model.addPage()
        pickWidget("SmallWeather")
        val id = "sample-SmallWeather-1"
        assertEquals(WidgetSpot(1, 0, 2, col = 0, cols = 2), model.widgets[id], "at the top left")
        val page = window.boundsOf("pager")
        val box = window.boundsOf("widget-$id")
        assertTrue(box.width < page.width * 0.6f, "half the page's width, not all of it")

        // Dragged to the middle, then to the right.
        fun dragTo(cell: String) {
            val start = centerOf("widget-$id")
            fingerDown(start.x, start.y)
            fingerMove(start.x + 4f, start.y + 20f)
            host.renderPng()
            liftFinger(moveTo(cell))
        }
        dragTo("cell-1-1")
        assertEquals(WidgetSpot(1, 0, 2, col = 1, cols = 2), model.widgets[id], "in the middle")
        dragTo("cell-1-3")
        assertEquals(WidgetSpot(1, 0, 2, col = 2, cols = 2), model.widgets[id], "on the right")
        assertTrue(window.boundsOf("widget-$id").x > page.x + page.width * 0.45f)

        // The cells beside it take an app.
        model.stopEditing()
        host.renderPng()
        val app = model.dockIds.first()
        lift(app)
        liftFinger(moveTo("cell-1-4"))
        assertEquals(app, model.pages[1][4], "beside the widget, in its rows")

        // Saved and read again where it stands; a line from before columns spans the page.
        val layout = LauncherLayout(model.dockIds, model.pages, model.widgets)
        assertEquals(model.widgets[id], LauncherLayout.parse(layout.write())?.widgets?.get(id))
        assertEquals(
            WidgetSpot(0, 1, 2),
            LauncherLayout.parse("kpui-launcher 2\ndock a\nwidgets w:0:1:2\n")?.widgets?.get("w"),
        )
    }

    @Test
    fun hiddenAppsAreNotInTheDrawerNorItsSearch() {
        val store = MemoryStore()
        openWith(store, RecordingWidgets())
        val home = model.pages
        val all = model.visibleApps.size
        model.openSettings()
        host.advance(400)
        host.renderPng()
        host.scrollSettingsTo("hidden-apps-open")
        window.click("hidden-apps-open")
        host.advance(400)
        host.renderPng()
        window.click("hide-sample.calculator")
        host.renderPng()
        assertTrue(window.semantics().toString().contains("Checkbox \"Calculator\" checked"), window.semantics().toString())
        // Several may be hidden: a drop, whose square corner a circle would not reach.
        val row = host.boundsOf("hide-sample.calculator")
        val tick = Rect(row.right - 16f - 22f, row.center.y - 11f, 22f, 22f)
        val corner = host.coloursIn(Rect(tick.right - 3f, tick.top + 2f, 1f, 1f))
        assertEquals(setOf(settingsThemes(ThemeMode.Dark).current.palette.accent.drawn), corner.keys, "the tick's corner")
        window.click("hide-sample.browser")
        picture("hidden-apps")
        assertEquals("Browser", model.appsToHide[0].label, "the rows stay where they are under the finger")
        window.back()
        host.advance(400)
        host.renderPng()
        assertTrue(window.shows("Hidden apps") && model.hiddenCount == 2)

        model.closeSettings()
        assertEquals(all - 2, model.visibleApps.size)
        assertEquals(listOf("calendar", "camera"), drawer(2))
        model.search("calc")
        assertTrue(model.visibleApps.none { it.id == "sample.calculator" }, "the search does not give it away")
        model.search("")
        assertEquals(home, model.pages)
        assertTrue("sample.browser" in model.dockIds, "the dock keeps it")

        val again = LauncherModel(catalog, LauncherClock { "" to "" }, store = store)
        assertEquals(setOf("sample.calculator", "sample.browser"), again.settings.hiddenApps, "saved")
        again.openHiddenApps()
        assertEquals(listOf("sample.browser", "sample.calculator"), again.appsToHide.take(2).map { it.id }, "the hidden ones first")
        again.setHidden("sample.browser", false)
        again.setHidden("sample.calculator", false)
        assertEquals(all, again.visibleApps.size)
        assertFalse("hidden-apps" in store.load().orEmpty())
    }

    @Test
    fun aHiddenAppLeavesTheDrawersOrderAndItsFolder() {
        openArrangedDrawer(MemoryStore())
        dropOntoInDrawer("sample.terminal", "sample.calculator")
        assertEquals(listOf("browser", listOf("calculator", "terminal"), "calendar"), drawer(3))
        model.setHidden("sample.terminal", true)
        model.setHidden("sample.calendar", true)
        assertEquals(listOf("browser", "calculator", "camera"), drawer(3), "a folder of one is that app")
        lift("sample.camera")
        liftFinger(moveBeside("drawer-cell-0-sample.browser"))
        assertEquals(listOf("camera", "browser", "calculator"), drawer(3))
        model.setHidden("sample.terminal", false)
        assertEquals("terminal", drawer(99).last(), "it comes last again")
        assertFalse("calendar" in drawer(99))
    }

    /** Pulls the [edge] of widget [id] by [cells] cells and lets go; [before] looks at it while the finger is down. */
    private fun pullEdge(id: String, edge: String, cells: Float, before: () -> Unit = {}) {
        val spot = model.widgets.getValue(id)
        val box = window.boundsOf("widget-$id")
        val width = (box.width + 20f) / spot.cols
        val height = box.height / spot.rows
        val at = centerOf("resize-$edge-$id")
        val sideways = edge == "left" || edge == "right"
        fingerDown(at.x, at.y)
        val steps = 8
        for (i in 1..steps) {
            val by = cells * i / steps
            fingerMove(at.x + if (sideways) by * width else 0f, at.y + if (sideways) 0f else by * height)
            host.renderPng()
        }
        before()
        liftFinger(Point(at.x + if (sideways) cells * width else 0f, at.y + if (sideways) 0f else cells * height))
    }

    @Test
    fun aWidgetsHandlesGiveItAnotherSize() {
        val store = MemoryStore()
        openWith(store, RecordingWidgets())
        model.addPage()
        pickWidget("SmallWeather")
        val id = "sample-SmallWeather-1"
        assertTrue(model.editing)
        host.advance(400)
        picture("widget-handles")
        val was = window.boundsOf("widget-$id")
        pullEdge(id, "right", 1f) {
            assertEquals(3, model.widgetResize?.to?.cols, "it shows while the finger is down")
            assertEquals(2, model.widgets.getValue(id).cols)
            host.advance(300)
            picture("widget-wider")
            assertTrue(window.boundsOf("widget-$id").width > was.width * 1.3f)
        }
        assertEquals(WidgetSpot(1, 0, 2, 0, 3), model.widgets[id])
        pullEdge(id, "bottom", 2f)
        assertEquals(WidgetSpot(1, 0, 4, 0, 3), model.widgets[id])
        pullEdge(id, "top", 1f)
        assertEquals(WidgetSpot(1, 1, 3, 0, 3), model.widgets[id])
        pullEdge(id, "left", 2f)
        assertEquals(WidgetSpot(1, 1, 3, 2, 1), model.widgets[id])
        pullEdge(id, "left", 3f)
        assertEquals(WidgetSpot(1, 1, 3, 2, 1), model.widgets[id], "never less than a cell")
        pullEdge(id, "right", 5f)
        assertEquals(WidgetSpot(1, 1, 3, 2, 2), model.widgets[id], "never off the page")
        assertEquals(model.widgets[id], LauncherLayout.parse(store.load())?.widgets?.get(id), "saved")

        // A pull too short for a cell, and one that is taken away, leave it.
        pullEdge(id, "bottom", 0.4f)
        assertEquals(3, model.widgets.getValue(id).rows)
        pullEdge(id, "bottom", 1f) { window.back() }
        assertEquals(3, model.widgets.getValue(id).rows)
        assertTrue(model.editing, "back ended the pull only")
    }

    @Test
    fun aWideWidgetsHandlesKeepTheBackGestureOff() {
        openWith(MemoryStore("kpui-launcher 3\ndock sample.phone\nwidgets sample-Weather-1:0:0:2:0:4\npage\n"), RecordingWidgets())
        // What the system is told: the headless window does not keep it.
        var kept = emptyList<Rect>()
        val phone = Window(
            object : WindowHost by host {
                override fun setSystemGestureExclusion(areas: List<Rect>) { kept = areas }
            },
            LauncherView(model),
        )
        fun draw() = phone.draw(390f, 800f, timeNanos = System.nanoTime())
        draw()
        assertEquals(emptyList(), kept, "back is the system's everywhere")
        model.startEditing()
        draw()
        // Whole, where they are drawn and where they take a finger, and nothing else of the edges.
        val handles = listOf("left", "right").map { phone.boundsOf("resize-$it-sample-Weather-1") }.map { box ->
            val x = maxOf(box.x, 0f)
            Rect(x, box.y, minOf(box.right, 390f) - x, box.height)
        }
        assertEquals(handles, kept)
        assertTrue(handles[0].x == 0f && handles[1].right == 390f, "they reach to the edges")
        assertTrue(handles.all { it.height < 200f }, "no more than Android grants an edge")
        model.stopEditing()
        draw()
        assertEquals(emptyList(), kept)
        phone.dispose()
    }

    @Test
    fun appsAndWidgetsMakeRoomForAWidgetThatGrows() {
        val apps = "sample.mail sample.calendar sample.maps sample.notes"
        val store = MemoryStore(
            "kpui-launcher 3\ndock sample.phone\nwidgets sample-SmallWeather-1:0:0:2:0:2 sample-SmallWeather-2:0:0:2:2:2\n" +
                "page - - - - - - - - $apps - - - - - - - -\n",
        )
        openWith(store, RecordingWidgets())
        model.startEditing()
        host.renderPng()
        val first = "sample-SmallWeather-1"
        val second = "sample-SmallWeather-2"
        // Down over two of the apps, which move on.
        pullEdge(first, "bottom", 1f) {
            host.advance(300)
            picture("widget-over-apps")
        }
        assertEquals(WidgetSpot(0, 0, 3, 0, 2), model.widgets[first])
        val ids = model.pages[0]
        for (app in apps.split(' ')) assertTrue(app in ids, "$app is still there")
        assertTrue(ids[8] == null && ids[9] == null, "under the widget is nothing")
        // To the right over the other widget, which moves below.
        pullEdge(first, "right", 1f)
        assertEquals(WidgetSpot(0, 0, 3, 0, 3), model.widgets[first])
        val moved = model.widgets.getValue(second)
        assertTrue(moved.row >= 3 && moved.rows == 2 && moved.cols == 2, "$moved")
        for (app in apps.split(' ')) assertTrue(app in model.pages[0], "$app is still there")
    }

    @Test
    fun aWidgetGoesWithItsApp() {
        val store = MemoryStore()
        val widgets = RecordingWidgets()
        openWith(store, widgets)
        pickWidget("Weather")
        pickWidget("SmallWeather")
        val (weather, small) = model.widgets.keys.filter { it != LauncherModel.CLOCK }
        val spot = model.widgets.getValue(weather)
        host.renderPng()
        model.dropGoneWidgets()
        assertEquals(3, model.widgets.size, "all there")

        widgets.gone += weather
        model.startWidgetDrag(Point(200f, 400f), weather)
        model.refresh()
        assertNull(model.widgetDrag)
        assertEquals(setOf(LauncherModel.CLOCK, small), model.widgets.keys)
        assertEquals(setOf(LauncherModel.CLOCK, small), LauncherLayout.parse(store.load())!!.widgets!!.keys)
        assertEquals(setOf(small), widgets.shown.last(), "the host lets go of its view")
        model.stopEditing()
        host.renderPng()
        val cells = model.pageCells(spot.page).filterIndexed { i, _ -> spot.covers(i, LauncherModel.COLUMNS) }
        assertTrue(cells.all { it == HomeCell.Free }, "its place is free: $cells")
    }

    @Test
    fun aWidgetSetUpWhileTheLauncherWasGoneStillComes() {
        val store = MemoryStore()
        val widgets = RecordingWidgets()
        openWith(store, widgets)
        model.addPage()
        val weather = widgets.providers().first { it.id == "sample-Weather" }
        model.addMadeWidget("sample-Weather-7", weather.id, from = 1)
        assertEquals(WidgetSpot(1, 0, weather.rows, 0, LauncherModel.COLUMNS), model.widgets["sample-Weather-7"])
        assertTrue("sample-Weather-7" in LauncherLayout.parse(store.load())!!.widgets!!, "it is kept")
        // The app was uninstalled in the meantime.
        model.addMadeWidget("sample-Weather-8", "gone", from = 0)
        assertTrue("sample-Weather-8" !in model.widgets)
        assertEquals(listOf("sample-Weather-8"), widgets.deleted)
    }

    @Test
    fun aWidgetIsNoSmallerThanItsAppCanDrawIt() {
        val widgets = object : LauncherWidgets by SampleWidgets() {
            override fun describe(id: String) =
                if (id.endsWith("-1")) WidgetInfo("Wide", leastWidth = 150f, leastHeight = 40f)
                else WidgetInfo("Fixed", resizesWide = false, resizesHigh = false)
        }
        openWith(MemoryStore(), widgets)
        model.addPage()
        pickWidget("Weather")
        host.advance(400)
        host.renderPng()
        pullEdge("sample-Weather-1", "right", -3f)
        assertEquals(WidgetSpot(1, 0, 2, 0, 3), model.widgets["sample-Weather-1"], "two cells leave it less than 150")
        pullEdge("sample-Weather-1", "bottom", -1f)
        assertEquals(1, model.widgets.getValue("sample-Weather-1").rows)
        pickWidget("Weather")
        host.advance(400)
        host.renderPng()
        assertTrue(model.editing)
        assertTrue(window.find { it.key == "resize-right-sample-Weather-2" }.isEmpty(), "a widget of one size has no handles")
    }

    @Test
    fun whatTheLauncherDrawsOverAWidgetHidesItsNativeView() {
        openWith(MemoryStore(), RecordingWidgets())
        pickWidget("Weather")
        model.stopEditing()
        host.renderPng()
        assertTrue(host.platformViews.single().shown)
        // The picker sheet comes up from the bottom, short of the widget at the top: only what
        // overlaps it hides it.
        model.openWidgetPicker()
        host.renderPng()
        assertTrue(host.platformViews.single().shown, "the picker is below it")
        model.stopEditing()
        host.renderPng()
        // An app from the dock dragged over it.
        lift(model.dockIds.first())
        val at = moveTo("widget-sample-Weather-1")
        assertTrue(host.platformViews.single().covered, "the dragged app is over it")
        liftFinger(at)
        model.stopEditing()
        host.renderPng()
        assertTrue(host.platformViews.single().shown)
        // The drawer glides over the home screen.
        openDrawer()
        assertFalse(host.platformViews.any { it.shown }, "the drawer covers it")
        window.back()
        // It comes back with the home screen while the drawer still glides away, fading in with
        // the icons: the drawer's shade lies under the home screen and covers nothing.
        var shownWhileGliding = false
        repeat(20) {
            host.advance(16)
            host.renderPng()
            if (model.drawerMoving && host.platformViews.singleOrNull()?.shown == true) shownWhileGliding = true
        }
        assertTrue(shownWhileGliding, "the widget shows before the drawer has gone completely")
        settle()
        assertTrue(host.platformViews.single().shown)
        // Another page: it is clipped away with its page.
        model.showPage(0)
        settle()
        assertFalse(host.platformViews.single().shown)
    }

    @Test
    fun aLongPressOnANativeWidgetStartsTheEditModeAndTakesThePress() {
        openWith(MemoryStore(), RecordingWidgets())
        pickWidget("Weather")
        model.stopEditing()
        host.renderPng()
        // As Android's host does: the press goes to the widget's view and to the launcher.
        val at = centerOf("widget-sample-Weather-1")
        val key = window.platformViewAt(at.x, at.y)
        assertEquals(LauncherModel.widgetKey("sample-Weather-1"), key)
        fingerDown(at.x, at.y, sharedWith = key)
        holdFinger()
        host.renderPng()
        assertTrue(model.editing, "a long press on it starts the edit mode")
        fingerUp(at.x, at.y)
        host.renderPng()
        assertTrue(model.editing)
        // A swipe that starts on it turns the page.
        model.stopEditing()
        host.renderPng()
        fingerDown(at.x, at.y, sharedWith = key)
        fingerMove(at.x + 40f, at.y)
        fingerMove(at.x + 160f, at.y)
        fingerUp(at.x + 160f, at.y)
        settle()
        assertEquals(0, model.page)
    }

    @Test
    fun savedWidgetsThatAreGoneOrNoLongerFitAreDropped() {
        val layout = LauncherLayout(
            dock = emptyList(),
            pages = listOf(page("sample.maps"), page()),
            widgets = mapOf("clock" to WidgetSpot(1, 0), "sample-Weather-4" to WidgetSpot(0, 0, 2), "sample-NowPlaying-5" to WidgetSpot(1, 2, 1)),
        )
        assertEquals(layout.widgets, LauncherLayout.parse(layout.write())?.widgets, "heights survive the text")
        val widgets = RecordingWidgets()
        val m = LauncherModel(catalog, LauncherClock { "" to "" }, store = MemoryStore(layout.write()), widgetHost = widgets)
        // Maps is in the weather's first row now.
        assertNull(m.widgets["sample-Weather-4"])
        assertEquals(listOf("sample-Weather-4"), widgets.deleted)
        assertEquals(WidgetSpot(1, 2, 1), m.widgets["sample-NowPlaying-5"])
        assertEquals(setOf("sample-NowPlaying-5"), widgets.shown.single())
        // A host that no longer knows them (an uninstalled app's widgets) loses them all.
        val gone = LauncherModel(catalog, LauncherClock { "" to "" }, store = MemoryStore(layout.write()), widgetHost = RecordingWidgets(known = false))
        assertEquals(setOf("clock"), gone.widgets.keys)
    }

    /** The launcher with [layout] in a window as large as a phone on its side. */
    private fun onItsSide(layout: String? = null): HeadlessWindow {
        val model = LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore(layout))
        return HeadlessWindow(844, 390, clock = VirtualClock()) { LauncherView(model) }.also { it.renderPng() }
    }

    @Test
    fun onItsSideAPageShowsItsRowsInTwoHalvesAsHighAsUpright() {
        val side = onItsSide()
        try {
            val w = side.window
            // The clock and the third row at the left, the fourth and fifth rows at the right.
            val clock = w.boundsOf("clock")
            val third = w.boundsOf("cell-0-8")
            val lastOfThird = w.boundsOf("cell-0-11")
            val fourth = w.boundsOf("cell-0-12")
            assertTrue(fourth.x >= lastOfThird.x + lastOfThird.width - 1f, "$fourth beside $lastOfThird")
            assertTrue(fourth.y < third.y, "$fourth above $third")
            assertTrue(third.y > clock.y + clock.height - 1f, "$third under $clock")
            // All rows as high, high enough for an icon of the upright size and its label.
            assertEquals(third.height, fourth.height, 0.5f)
            assertEquals(third.width, fourth.width, 0.5f)
            assertTrue(third.height >= 96f, "${third.height}")
            // The icon of the upright size (56), its gap (6) and a label.
            assertTrue(w.boundsOf("sample.mail").height >= 56f + 6f + 12f, "${w.boundsOf("sample.mail")}")
        } finally {
            side.dispose()
        }
    }

    @Test
    fun onItsSideAWidgetAcrossTheMiddleStandsWholeInOneHalf() {
        val side = onItsSide(
            "kpui-launcher 2\ndock sample.phone\npage" + " -".repeat(LauncherModel.PAGE_SIZE) + "\nwidgets clock:0:2\n",
        )
        try {
            val w = side.window
            val clock = w.boundsOf("clock")
            val second = w.boundsOf("cell-0-4")
            val fifth = w.boundsOf("cell-0-16")
            // The first two rows at the left; the clock (rows 3 and 4) and the fifth row at the right.
            assertTrue(clock.x >= second.x + second.width - 1f, "$clock beside $second")
            assertEquals(w.boundsOf("cell-0-0").y, clock.y, 0.5f)
            assertTrue(fifth.y >= clock.y + clock.height - 1f, "$fifth under $clock")
            assertEquals(clock.height, 2 * fifth.height, 1f)
        } finally {
            side.dispose()
        }
    }

    @Test
    fun onItsSideThePagesKeepOutOfTheCutoutAndTheNavigationBar() {
        // The camera's cutout at the left and the buttons' bar at the right, as on a phone.
        SystemAppearance.safeArea = Edges(24f, 48f, 0f, 34f)
        val side = onItsSide()
        try {
            val w = side.window
            val dock = w.boundsOf("dock-slot-0")
            assertTrue(dock.right <= 844f - 48f, "$dock clear of the bar")
            assertTrue(w.boundsOf("cell-0-15").right <= dock.x, "${w.boundsOf("cell-0-15")} beside $dock")
            assertTrue(w.boundsOf("cell-0-8").x >= 34f, "${w.boundsOf("cell-0-8")} clear of the cutout")
        } finally {
            side.dispose()
            SystemAppearance.safeArea = Edges.Zero
        }
    }
}

/** Scrolls the launcher's settings down until all of the row [key] is in sight, as a finger would. */
internal fun HeadlessWindow.scrollSettingsTo(key: String) {
    val rows = window.boundsOf("settings-rows")
    // Step by step: what is far out of sight is not painted, so nobody knows yet where it is.
    repeat(20) {
        val row = window.find { it.key == key }.singleOrNull()
        if (row != null && row.isVisible && row.visibleBounds == row.bounds) return
        window.scroll(rows.x + rows.width / 2f, rows.y + rows.height / 2f, 0f, 100f)
        renderPng()
    }
    error("$key is not in the settings")
}
