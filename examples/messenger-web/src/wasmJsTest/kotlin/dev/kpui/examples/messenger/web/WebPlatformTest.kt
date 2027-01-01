package dev.kpui.examples.messenger.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebPlatformTest {
    /** Times are the wall clock's where the browser is, in the hours its user counts in. */
    @Test
    fun timesAreTheBrowsersOwn() {
        val now = BrowserDates.now()
        val (hours, minutes) = jsWallClock(now.toDouble()).split(':').map { it.toInt() }
        val time = BrowserDates.time(now)
        assertTrue(Regex("""\d{1,2}:\d{2}( [AP]M)?""").matches(time), time)
        assertEquals(minutes, time.substringAfter(':').take(2).toInt())
        val shown = time.substringBefore(':').toInt()
        if (time.endsWith("M")) assertEquals((hours + 11) % 12 + 1, shown) else assertEquals(hours, shown)
        assertEquals(if (hours < 12) "AM" else "PM", if (time.endsWith("M")) time.takeLast(2) else if (hours < 12) "AM" else "PM")
        // A day begins at the wall clock's midnight, not at Greenwich's.
        assertEquals(BrowserDates.day(now), BrowserDates.day(now - (hours * 60 + minutes) * 60_000L))
        assertEquals(BrowserDates.day(now) - 1, BrowserDates.day(now - (hours * 60 + minutes + 1) * 60_000L))
    }
}

private fun jsWallClock(millis: Double): String = js("(d => d.getHours() + ':' + d.getMinutes())(new Date(millis))")
