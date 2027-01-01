package dev.kpui.examples.apps

import dev.kpui.AccessibilityAction
import dev.kpui.CalendarDate
import dev.kpui.Rect
import dev.kpui.VirtualClock
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarEvent
import dev.kpui.examples.apps.calendar.CalendarWidget
import dev.kpui.examples.apps.calendar.CalendarWidgetLine
import dev.kpui.examples.apps.calendar.CalendarWidgetPlan
import dev.kpui.examples.apps.calendar.WallTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the calendar's home-screen widget (W12) says, and until when. */
class CalendarWidgetTest {
    // Wednesday, 2 December 2026.
    private val today = CalendarDate(2026, 12, 2).epochDay

    private fun at(day: Long, hour: Int, minute: Int = 0) = day * WallTime.DAY + hour * 60 + minute

    private fun event(title: String, start: Long, end: Long, allDay: Boolean = false, place: String = "") =
        CalendarEvent(title, "c", title, start, end, allDay, place)

    private fun plan(events: List<CalendarEvent>, now: Long, width: Float = 350f, height: Float = 170f, is24Hour: Boolean = true) =
        CalendarWidgetPlan.of(events, now, width, height, is24Hour) { 0 }

    private fun CalendarWidgetPlan.words() = lines.map {
        when (it) {
            is CalendarWidgetLine.Event -> it.event.title
            is CalendarWidgetLine.Words -> "[${it.text}]"
        }
    }

    @Test
    fun showsWhatIsLeftOfTodayAndThenTheNextDays() {
        val events = listOf(
            event("Tomorrow", at(today + 1, 8), at(today + 1, 9)),
            event("Now", at(today, 9), at(today, 10)),
            event("Over", at(today, 7), at(today, 8)),
            event("Birthday", at(today, 0), at(today + 1, 0), allDay = true),
        )
        assertEquals(listOf("Birthday", "Now", "[Tomorrow]", "Tomorrow"), plan(events, at(today, 9, 30)).words())
        assertEquals(listOf("Birthday", "[Tomorrow]", "Tomorrow"), plan(events, at(today, 10)).words())
        assertEquals(listOf("[Nothing more today.]", "[Fri, 4 Dec]", "Later"), plan(listOf(event("Later", at(today + 2, 8), at(today + 2, 9))), at(today, 10)).words())
        assertEquals(listOf("[Nothing is planned.]"), plan(emptyList(), at(today, 10)).words())
    }

    @Test
    fun everyLineHasRoom() {
        val events = (0 until 12).map { event("E$it", at(today + it / 6, 12 + it % 6), at(today + it / 6, 13 + it % 6)) }
        assertEquals(listOf("E0", "E1", "E2", "[3 more]"), plan(events, at(today, 9)).words())
        for (width in listOf(165f, 350f)) for (height in 110..600) {
            val plan = plan(events, at(today, 9), width, height.toFloat())
            val room = height - 2 * CalendarWidgetPlan.PADDING - if (plan.wide) 0f else CalendarWidgetPlan.TOP
            assertTrue(plan.lines.isNotEmpty() && plan.lines.sumOf { it.height.toDouble() } <= room, "$width x $height: ${plan.words()}")
            assertFalse((plan.lines.last() as? CalendarWidgetLine.Words)?.text == "Tomorrow", "a day without its events at $height")
        }
    }

    @Test
    fun saysWhenAnEventIs() {
        fun time(event: CalendarEvent, now: Long) = plan(listOf(event), now).time(event)
        val lesson = event("Lesson", at(today, 9), at(today, 10, 40), place = "Room 210")
        assertEquals("9:00 – 10:40 · Room 210", time(lesson, at(today, 8)))
        assertEquals("Now, until 10:40 · Room 210", time(lesson, at(today, 9)))
        val trip = event("Trip", at(today - 1, 0), at(today + 3, 0), allDay = true)
        assertEquals("Until Fri, 4 Dec", time(trip, at(today, 8)))
        assertEquals("All day", time(trip, at(today + 2, 8)))
        assertEquals("16:00", time(event("Bins", at(today, 16), at(today, 16)), at(today, 16)))
        // Narrow, without the place, and with the start alone where times are long.
        fun narrow(now: Long, is24Hour: Boolean) = plan(listOf(lesson), now, width = 140f, is24Hour = is24Hour).time(lesson)
        assertEquals("9:00 – 10:40", narrow(at(today, 8), true))
        assertEquals("9:00 AM", narrow(at(today, 8), false))
        assertEquals("Until 10:40 AM", narrow(at(today, 9), false))
    }

    @Test
    fun eachEventAndThePlusTakeATap() {
        val events = listOf(event("Lunch", at(today, 12), at(today, 13)), event("", at(today, 15), at(today, 16)))
        for (width in listOf(165, 350)) {
            val plan = plan(events, at(today, 9), width.toFloat(), 220f)
            val window = HeadlessWindow(width, 220, clock = VirtualClock()) { CalendarWidget(plan, dark = false) }
            val tree = window.semantics()
            val taps = tree.nodes.filter { AccessibilityAction.Default in it.actions }
            assertEquals(
                setOf("New event", "Lunch, " + plan.time(events[0]), "Untitled, " + plan.time(events[1])), taps.map { tree.spokenText(it.id) }.toSet(),
            )
            for (tap in taps) assertTrue(tap.visibleBounds.height >= 36f && tap.visibleBounds.width >= 48f, "$width: ${tap.label} ${tap.visibleBounds}")
            // What takes the plus's tap goes on to the widget's corner, but not over an event.
            val plus = taps.single { it.label == "New event" }.visibleBounds
            assertEquals(if (plan.wide) Rect(4f, 160f, 60f, 60f) else Rect(105f, 1f, 60f, 49f), plus, "$width")
            for (row in taps) if (row.label != "New event") {
                assertTrue(row.visibleBounds.x >= plus.right || row.visibleBounds.y >= plus.bottom, "$width: ${row.label} under the plus")
            }
            window.dispose()
        }
    }

    @Test
    fun isDrawnAgainWhenItWouldSaySomethingElse() {
        val events = listOf(event("Lesson", at(today, 9), at(today, 10)), event("Bins", at(today, 16), at(today, 16)))
        fun next(now: Long) = CalendarWidgetPlan.nextChange(events, now)
        assertEquals(at(today, 9), next(at(today, 7)))
        assertEquals(at(today, 10), next(at(today, 9)))
        assertEquals(at(today, 16), next(at(today, 10)))
        assertEquals(at(today, 16, 1), next(at(today, 16)))
        assertEquals(at(today + 1, 0), next(at(today, 16, 1)))
        assertEquals(listOf("[Nothing is planned.]"), plan(events, at(today, 16, 1)).words())
    }
}
