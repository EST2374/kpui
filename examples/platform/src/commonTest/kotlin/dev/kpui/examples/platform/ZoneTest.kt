package dev.kpui.examples.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Zones as every system has them: the JVM from Java, Linux from its zone files, a browser from itself. */
class ZoneTest {
    private val hour = 3_600_000
    private val winter = 1_796_558_400_000 // 6 December 2026, 12:00 UTC
    private val summer = 1_783_339_200_000 // 6 July 2026, 12:00 UTC

    // 28 March 2027, 1:00 UTC: Vienna's clocks go from 2:00 to 3:00. And 31 October 2027, 1:00 UTC: from 3:00 back to 2:00.
    private val spring = 1_806_195_600_000
    private val autumn = 1_824_944_400_000

    // A system without the zones' files (a small container) has nothing to test here but UTC.
    private val known: Boolean get() = "Europe/Vienna" in zoneNames

    @Test
    fun utcHasNoOffset() {
        assertEquals(0, utcZone.getOffset(winter))
        assertEquals("UTC", utcZone.name)
        assertEquals(winter, utcZone.wall(winter))
        assertEquals(winter, utcZone.moment(winter))
        assertEquals(0, zoneNamed("No/Such_Place").getOffset(summer))
        assertEquals(0, zoneNamed("../../etc/passwd").getOffset(summer))
    }

    @Test
    fun aZoneKnowsItsSummerTime() {
        if (!known) return
        val vienna = zoneNamed("Europe/Vienna")
        assertEquals("Europe/Vienna", vienna.name)
        assertEquals(hour, vienna.getOffset(winter))
        assertEquals(2 * hour, vienna.getOffset(summer))
        assertEquals(hour, vienna.getOffset(spring - 1))
        assertEquals(2 * hour, vienna.getOffset(spring))
        assertEquals(2 * hour, vienna.getOffset(autumn - 1))
        assertEquals(hour, vienna.getOffset(autumn))
        // Years far ahead go by the rule, and years long past by what was then: no summer time in 1975.
        assertEquals(2 * hour, vienna.getOffset(summer + 40 * 365 * 86_400_000L))
        assertEquals(hour, vienna.getOffset(173_793_600_000))
        assertEquals(vienna, zoneNamed("Europe/Vienna"))
    }

    @Test
    fun zonesOfQuarterHoursAndOfTheSouth() {
        if (!known) return
        assertEquals(5 * hour + 45 * 60_000, zoneNamed("Asia/Kathmandu").getOffset(winter))
        assertEquals(-5 * hour, zoneNamed("America/New_York").getOffset(winter))
        assertEquals(-4 * hour, zoneNamed("America/New_York").getOffset(summer))
        // Summer is in December there.
        assertEquals(11 * hour, zoneNamed("Australia/Sydney").getOffset(winter))
        assertEquals(10 * hour, zoneNamed("Australia/Sydney").getOffset(summer))
        assertEquals(9 * hour, zoneNamed("Asia/Tokyo").getOffset(summer))
    }

    @Test
    fun theNamesAreThoseOfTheDatabase() {
        if (!known) return
        for (name in listOf("Europe/Vienna", "Africa/Nairobi", "Asia/Tokyo", "Pacific/Auckland", "UTC")) {
            assertTrue(name in zoneNames, "$name is missing among ${zoneNames.size}")
        }
        assertTrue(zoneNames.size > 300, "only ${zoneNames.size}")
        assertTrue(zoneNames.none { it.startsWith("posix/") || it.endsWith(".tab") }, zoneNames.filter { '.' in it }.toString())
    }

    @Test
    fun theWallTimeAndBack() {
        if (!known) return
        val vienna = zoneNamed("Europe/Vienna")
        assertEquals(winter + hour, vienna.wall(winter))
        assertEquals(winter, vienna.moment(winter + hour))
        assertEquals(summer, vienna.moment(summer + 2 * hour))
        // 2:30 on the night it is skipped is moved on to 3:30, half an hour after the change.
        val skipped = spring + hour + 30 * 60_000
        assertEquals(spring + 30 * 60_000, vienna.moment(skipped + hour))
        assertEquals(spring + 30 * 60_000, vienna.moment(skipped))
        assertEquals(spring - 60_000, vienna.moment(spring + hour - 60_000))
        // 2:30 on the night it comes twice is the second one, after the change.
        assertEquals(autumn + 30 * 60_000, vienna.moment(autumn + hour + 30 * 60_000))
        // 1:59 before it and 3:00 after it come once.
        assertEquals(autumn - hour - 60_000, vienna.moment(autumn + hour - 60_000))
        assertEquals(autumn + hour, vienna.moment(autumn + 2 * hour))
    }

    @Test
    fun aRuleWrittenOutCounts() {
        val vienna = ZoneRules.ofRule("CET-1CEST,M3.5.0,M10.5.0/3")!!
        assertEquals(hour, vienna.offset(winter))
        assertEquals(2 * hour, vienna.offset(summer))
        assertEquals(hour, vienna.offset(spring - 1))
        assertEquals(2 * hour, vienna.offset(spring))
        assertEquals(2 * hour, vienna.offset(autumn - 1))
        assertEquals(hour, vienna.offset(autumn))
        assertEquals(5 * hour + 45 * 60_000, ZoneRules.ofRule("<+0545>-5:45")!!.offset(winter))
        assertEquals(-5 * hour, ZoneRules.ofRule("EST5")!!.offset(-1))
        // The south, whose summer goes over the new year, and days counted through the year.
        val sydney = ZoneRules.ofRule("AEST-10AEDT,M10.1.0,M4.1.0/3")!!
        assertEquals(11 * hour, sydney.offset(winter))
        assertEquals(10 * hour, sydney.offset(summer))
        val counted = ZoneRules.ofRule("XXX-1YYY,J60/0,J300/0")!!
        assertEquals(hour, counted.offset(1_803_859_200_000 - 1 - hour)) // 1 March 2027 begins there, an hour before it does in UTC
        assertEquals(2 * hour, counted.offset(1_803_859_200_000 - hour))
        for (text in listOf("", "Europe/Vienna", "CET", "CET-1CEST,M3", "CET-1CEST,x,y", "CET-1CEST,M3.5,M10.5.0")) {
            assertEquals(null, ZoneRules.ofRule(text), text)
        }
    }

    @Test
    fun aDamagedFileIsNoZone() {
        assertEquals(null, ZoneRules.read(ByteArray(0)))
        assertEquals(null, ZoneRules.read(ByteArray(100)))
        assertEquals(null, ZoneRules.read("TZif2".encodeToByteArray() + ByteArray(39)))
        val huge = "TZif2".encodeToByteArray() + ByteArray(15) + ByteArray(24) { 0x7f }
        assertEquals(null, ZoneRules.read(huge + ByteArray(200)))
        assertEquals(0, ZoneRules.UTC.offset(winter))
    }

    @Test
    fun theSystemHasAZoneAndSignsForNumbers() {
        val zone = systemZone
        assertTrue(zone.getOffset(winter) in -14 * hour..14 * hour, zone.name)
        val signs = systemNumberSigns
        assertTrue(signs.decimal == '.' || signs.decimal == ',' || !signs.decimal.isLetterOrDigit(), signs.toString())
        assertTrue(signs.decimal != signs.group, signs.toString())
    }
}
