package dev.kpui.examples.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The zones in a browser: [ZoneTest] passes over them where a system has none, which must not be the case here. */
class WebZoneTest {
    private val hour = 3_600_000
    private val summer = 1_783_339_200_000 // 6 July 2026, 12:00 UTC

    @Test
    fun theBrowserHasTheZones() {
        assertTrue("Europe/Vienna" in zoneNames, "${zoneNames.size} zones: ${zoneNames.take(5)}")
        assertEquals(2 * hour, zoneNamed("Europe/Vienna").getOffset(summer))
        assertEquals("Europe/Vienna", zoneNamed("Europe/Vienna").name)
        // What Java's `TimeZone` is asked by the apps that still use its names.
        assertEquals(9 * hour, Zone.getTimeZone("Asia/Tokyo").getOffset(summer))
        assertTrue("Asia/Tokyo" in Zone.getAvailableIDs())
        assertEquals(systemZone, Zone.getDefault())
    }
}
