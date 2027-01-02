package dev.kpui.examples.apps

import dev.kpui.CalendarDate
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.health.Night
import dev.kpui.examples.apps.health.ScreenDay
import dev.kpui.examples.apps.health.ScreenLog
import dev.kpui.examples.apps.health.ScreenTime
import dev.kpui.examples.apps.health.UseEvent
import dev.kpui.examples.apps.health.UseKind
import dev.kpui.examples.platform.zoneNamed
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How kpui Health (W13) makes days of what the phone recorded, and keeps them. */
class ScreenTimeTest {
    private val zone = zoneNamed("Europe/Vienna")
    private val today = CalendarDate(2026, 12, 23).epochDay
    private val events = ArrayList<UseEvent>()

    /** [hour]:[minute] of the day [days] from today, on the phone's clock. */
    private fun at(hour: Int, minute: Int = 0, days: Int = 0): Long = (today + days) * DAY + hour * HOUR + minute * MINUTE - zone.getOffset(today * DAY)

    private fun front(at: Long, app: String, page: String = "Main") { events += UseEvent(at, UseKind.Front, app, page) }
    private fun left(at: Long, app: String, page: String = "Main") { events += UseEvent(at, UseKind.Left, app, page) }
    private fun dark(at: Long) { events += UseEvent(at, UseKind.Dark) }

    private fun use(from: Long, to: Long, app: String = "a") {
        events += UseEvent(from, UseKind.Unlocked)
        front(from, app); left(to, app); dark(to)
    }

    private fun day(now: Long = at(20)): ScreenDay = ScreenTime.days(events, today, now, zone).single()

    @Test
    fun countsEachAppInItsHours() {
        use(at(9, 50), at(10, 20), "a")
        use(at(10, 30), at(10, 45), "b")
        val day = day()
        assertEquals(45 * 60, day.seconds)
        assertEquals(10 * 60, day.hours!![9])
        assertEquals(35 * 60, day.hours!![10])
        assertEquals(mapOf("a" to 30 * 60, "b" to 15 * 60), day.apps)
        assertEquals(2, day.unlocks)
    }

    @Test
    fun aMinuteIsCountedOnceWhateverIsOnTheScreen() {
        // From page to page of an app, as Android tells it, then two apps side by side.
        front(at(9), "a", "List"); left(at(9, 10), "a", "List"); front(at(9, 10), "a", "Page")
        front(at(9, 20), "b")
        left(at(9, 30), "b")
        // The first app is still there after the second one went.
        left(at(9, 40), "a", "Page")
        dark(at(9, 41))
        val day = day()
        assertEquals(40 * 60, day.seconds)
        assertEquals(mapOf("a" to 30 * 60, "b" to 10 * 60), day.apps)
    }

    @Test
    fun anAppThatNeverSaidGoodbyeEndsWithTheScreen() {
        front(at(9), "a")
        dark(at(9, 5))
        front(at(12), "b")
        // Still open.
        assertEquals(mapOf("a" to 300, "b" to 600), day(now = at(12, 10)).apps)
        // One whose beginning Android has forgotten is not guessed at.
        events.clear()
        left(at(8), "a")
        assertEquals(0, day().seconds)
    }

    @Test
    fun midnightAndTheClockChangeSplitDays() {
        use(at(23, 30, days = -1), at(0, 20), "a")
        val days = ScreenTime.days(events, today - 1, at(20), zone)
        assertEquals(listOf(30 * 60, 20 * 60), days.map { it.seconds })
        // The night the clocks go back has 25 hours: all of them are counted, two in one hour.
        val change = CalendarDate(2026, 10, 25).epochDay
        val start = change * DAY - 2 * HOUR
        val long = ScreenTime.days(listOf(UseEvent(start, UseKind.Front, "a"), UseEvent(start + 25 * HOUR, UseKind.Dark)), change, start + 26 * HOUR, zone).first()
        assertEquals(25 * 3600, long.seconds)
        assertEquals(2 * 3600, long.hours!![2])
    }

    @Test
    fun aNightIsTheLongestTimeWithoutThePhone() {
        use(at(22, 0, days = -1), at(23, 10, days = -1))
        // The time looked up in the dark.
        use(at(3, 0), at(3, 1))
        use(at(6, 40), at(7, 5))
        // Longer than the night, but by day.
        use(at(15, 30), at(15, 40))
        assertEquals(Night(at(23, 10, days = -1), at(6, 40), looks = 1), day().night)
    }

    @Test
    fun whatIsNoNightIsNotCalledOne() {
        // Up all night with an hour's rest.
        for (hour in 0..7) use(at(hour), at(hour, 30))
        assertNull(day().night)
        // The phone forgotten at home since the afternoon.
        events.clear()
        use(at(14, days = -1), at(14, 30, days = -1))
        use(at(9), at(9, 30))
        assertNull(day().night)
        // Not over yet, or not used since: nobody knows when it ends.
        events.clear()
        use(at(22, days = -1), at(23, days = -1))
        assertNull(day(now = at(5)).night)
    }

    @Test
    fun theDaysSurviveARestart() {
        use(at(22, 0, days = -1), at(23, 10, days = -1))
        use(at(6, 40), at(7, 5), "dev.kpui/dev.kpui.Notes")
        val settings = SettingsStore.inMemory()
        ScreenLog(settings).put(ScreenTime.days(events, today - 1, at(20), zone))
        val log = ScreenLog(settings)
        assertEquals(today, log.last)
        assertEquals(today - 1, log.firstDay)
        val day = log[today]!!
        assertEquals(25 * 60, day.seconds)
        assertContentEquals(IntArray(24).also { it[6] = 20 * 60; it[7] = 5 * 60 }, day.hours)
        assertEquals(mapOf("dev.kpui/dev.kpui.Notes" to 25 * 60), day.apps)
        assertEquals(1, day.unlocks)
        assertEquals(Night(at(23, 10, days = -1), at(6, 40)), day.night)
        log.clear()
        assertNull(ScreenLog(settings).firstDay)
    }

    @Test
    fun whatAndroidForgotStaysAsItWas() {
        val log = ScreenLog(SettingsStore.inMemory())
        log.put(listOf(ScreenDay(today - 1, 3600, IntArray(24).also { it[9] = 3600 }), ScreenDay(today, 600)))
        log.put(listOf(ScreenDay(today - 1, 1200), ScreenDay(today, 900)))
        assertEquals(3600, log.seconds(today - 1))
        assertEquals(900, log.seconds(today))
        // Empty days before the first use are not days without the phone.
        val new = ScreenLog(SettingsStore.inMemory())
        new.put(listOf(ScreenDay(today - 2, 0), ScreenDay(today - 1, 60), ScreenDay(today, 0)))
        assertEquals(today - 1, new.firstDay)
    }

    @Test
    fun oldDaysKeepTheirTotal() {
        val settings = SettingsStore.inMemory()
        val log = ScreenLog(settings)
        for (day in today - 100..today) log.put(listOf(ScreenDay(day, 3600, IntArray(24).also { it[9] = 3600 }, mapOf("a" to 3600), 7)))
        val read = ScreenLog(settings)
        assertEquals(101, read.days.size)
        assertEquals(3600, read.seconds(today - 100))
        assertEquals(7, read[today - 100]!!.unlocks)
        assertNull(read[today - 100]!!.hours)
        assertEquals(3600, read[today - 40]!!.hours!![9])
        assertEquals(emptyMap(), read[today - 40]!!.apps)
        assertEquals(mapOf("a" to 3600), read[today - 13]!!.apps)
    }

    @Test
    fun whatANewerVersionWroteIsKept() {
        val settings = SettingsStore.inMemory()
        settings["screen.recent"] = "kpui-screen 9\nsomething"
        ScreenLog(settings).put(listOf(ScreenDay(today, 60)))
        assertEquals("kpui-screen 9\nsomething", settings["screen.unread"])
        assertEquals(60, ScreenLog(settings).days.size * 60)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 3_600_000L
        const val DAY = 86_400_000L
    }
}
