package dev.kpui.examples.platform

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * How a wall time becomes a moment ([Zone.moment]) is held to Java here, which the apps counted with
 * before and still do on the JVM and on Android. The zones themselves are Java's own there.
 */
class ZonesAgainstJavaTest {
    // Zones of every kind: the north's and the south's summer time, half and quarter hours, a change of
    // half an hour (Lord Howe), a day that was left out (Apia in 2011), and ones that never change.
    private val zones = listOf(
        "Europe/Vienna", "Europe/London", "Europe/Lisbon", "Europe/Moscow", "America/New_York", "America/Los_Angeles",
        "America/Sao_Paulo", "America/St_Johns", "Asia/Kathmandu", "Asia/Kolkata", "Asia/Tokyo", "Asia/Tehran",
        "Australia/Sydney", "Australia/Lord_Howe", "Pacific/Auckland", "Pacific/Apia", "Pacific/Chatham",
        "Africa/Cairo", "Africa/Casablanca", "Atlantic/Azores", "Antarctica/Troll", "UTC",
    )

    @Test
    fun aWallTimeBecomesTheMomentJavasCalendarGives() {
        val wrong = ArrayList<String>()
        var checked = 0
        for (name in zones) {
            val zone = zoneNamed(name)
            val calendar = GregorianCalendar(TimeZone.getTimeZone("UTC"))
            val there = GregorianCalendar(zone)
            there.isLenient = true
            // Every quarter of an hour of six years, the skipped and the doubled ones among them.
            var wall = 1_704_067_200_000 // 1 January 2024
            while (wall < 1_893_456_000_000) {
                calendar.timeInMillis = wall
                there.clear()
                there.set(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH), calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE), 0)
                val expected = there.timeInMillis
                val actual = zone.moment(wall)
                checked++
                if (expected != actual && wrong.size < 20) wrong += "$name, wall time $wall: Java has $expected, here it is $actual"
                wall += 900_000
            }
        }
        assertEquals(emptyList(), wrong, "of $checked")
        assertTrue(checked > 1_000_000, "only $checked")
    }

    @Test
    fun theNamesAndTheSystemsZoneAreJavas() {
        assertEquals(TimeZone.getDefault(), systemZone)
        assertEquals(TimeZone.getAvailableIDs().toList(), zoneNames)
        assertEquals("Europe/Vienna", zoneNamed("Europe/Vienna").name)
        val signs = java.text.DecimalFormatSymbols.getInstance()
        assertEquals(NumberSigns(signs.decimalSeparator, signs.groupingSeparator), systemNumberSigns)
    }
}
