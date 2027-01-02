package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarScreen
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.RecordedCalendarPlatform
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import java.io.File
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers

/**
 * The apps lay themselves out by the room they have and not by the window's size, which also
 * holds the system's bars, the keyboard and what else stands on the page (#573). Pictures in
 * `build/own-room/`.
 */
class OwnRoomTest {
    private var host: HeadlessWindow? = null
    private val store = SettingsStore.inMemory()

    @AfterTest
    fun reset() {
        host?.dispose()
        SystemAppearance.safeArea = Edges.Zero
        SystemAppearance.keyboardHeight = 0f
        WhatsNew.start(1, null, SettingsStore.inMemory())
    }

    private fun bars(top: Float, right: Float, bottom: Float, left: Float) {
        SystemAppearance.safeArea = Edges(top, right, bottom, left)
    }

    private fun show(width: Int, height: Int, view: () -> View): HeadlessWindow =
        HeadlessWindow(width, height, 2f, clock = VirtualClock(), root = view).also { host = it; it.settled() }

    private fun HeadlessWindow.settled() { repeat(4) { renderFrame(); advance(300) }; renderPng() }

    private fun HeadlessWindow.picture(name: String) =
        screenshot(File("build/own-room/$name.png").apply { parentFile.mkdirs() })

    private object Granting : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A =
            if (request is PermissionRequest) PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) as A else request.fallback

        override suspend fun openSettings() {}
    }

    private fun calendar(): CalendarModel {
        val today = CalendarDate(2026, 12, 2).epochDay
        val time = SetClockTime((today * WallTime.DAY + 9 * 60 + 41) * 60_000L, TimeZone.getTimeZone("UTC"))
        return CalendarModel(MemoryCalendars.sample(today), Granting, time, SettingsStore.inMemory(), RecordedCalendarPlatform())
    }

    /** The large month ends above the tabs, also while a card says what is new above it. */
    @Test
    fun theLargeMonthLeavesTheCardAboveItItsRoom() {
        WhatsNew.start(1000, "First version", store)
        WhatsNew.start(1010, "Events can be dragged to another day.\nThe week starts on the day you choose.", store)
        bars(28f, 0f, 48f, 0f)
        val model = calendar()
        val window = show(390, 800) { CalendarView(model) }
        model.resume()
        window.settled()
        window.click("month-handle")
        window.settled()
        window.picture("month-large-with-card")
        fun handleAboveTabs(where: String) {
            val handle = window.boundsOf("month-handle")
            val tabs = window.boundsOf("tab-month")
            assertTrue(handle.bottom <= tabs.y + 0.5f && handle.bottom > tabs.y - 12f, "$where: $handle above $tabs")
        }
        handleAboveTabs("with the card")
        // The card's room goes to the month once it is closed.
        val before = window.boundsOf("month").height
        window.click("whats-new-close")
        window.settled()
        window.picture("month-large")
        handleAboveTabs("without it")
        assertTrue(window.boundsOf("month").height > before + 40f)
        model.release()
    }

    /** A page of text is 640 wide between the bars at the sides, not that less the bars. */
    @Test
    fun aPageOfTextMeasuresBetweenTheBars() {
        bars(28f, 48f, 0f, 32f)
        val model = calendar()
        val window = show(780, 360) { CalendarView(model) }
        model.resume()
        model.nav.push(CalendarScreen.Calendars)
        window.settled()
        window.picture("calendars-sideways")
        // 700 between the bars, so 30 on each side; the heading stands 12 further in, over the words on the cards.
        val heading = window.find { it.text == "This phone" }.first().bounds
        assertEquals(32f + 30f + 12f, heading.x, 0.5f)
        model.release()
    }

    /** The keys go beside the display where the room is wider than high; a keyboard over it changes nothing. */
    @Test
    fun theCalculatorTurnsByItsRoom() {
        // Half of a split screen: higher than wide as a window, wider than high between the bars.
        bars(28f, 0f, 48f, 0f)
        var window = show(400, 440) { CalculatorView(CalculatorModel(), symbols = NumberSymbols.English) }
        assertTrue(window.find { it.key == "tools.scientific" }.isEmpty(), "the scientific keys are there already")
        window.dispose()
        // A phone held upright stays so while the feedback form is typed in.
        SystemAppearance.safeArea = Edges(28f, 0f, 300f, 0f)
        SystemAppearance.keyboardHeight = 300f
        window = show(360, 640) { CalculatorView(CalculatorModel(), symbols = NumberSymbols.English) }
        assertTrue(window.find { it.key == "tools.scientific" }.isNotEmpty())
    }

    /** What a parent ticks in the kids mode lies beside the camera and the system's buttons, not under them. */
    @Test
    fun theKidsAppsKeepClearOfTheSides() {
        bars(28f, 48f, 0f, 32f)
        val model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Friday, 18 December" })
        val window = show(780, 360) { LauncherView(model) }
        model.kids.openSetup()
        window.settled()
        window.picture("kids-sideways")
        val apps = window.boundsOf("kids-apps")
        assertTrue(apps.left >= 32f && apps.right <= 780f - 48f, "$apps between the bars")
    }

    /** Two notes stand beside each other only where the page between the bars is wide enough for two. */
    @Test
    fun theNotesCountTheirColumnsByThePage() {
        bars(28f, 48f, 0f, 32f)
        fun columns(width: Int): Int {
            val model = NotesModel(io = Dispatchers.Unconfined)
            val window = show(width, 360) { NotesView(model) }
            model.start()
            window.settled()
            window.picture("notes-$width")
            val cards = window.find { it.key.toString().let { key -> key.startsWith("note-") && key != "note-search" } }.map { it.bounds }
            assertTrue(cards.isNotEmpty(), "no notes are shown")
            assertTrue(cards.all { it.left >= 32f && it.right <= width - 48f }, "$cards between the bars")
            window.dispose()
            return cards.map { it.x }.distinct().size
        }
        // 640 as a window, 560 between the bars.
        assertEquals(1, columns(640))
        assertEquals(2, columns(720))
    }
}
