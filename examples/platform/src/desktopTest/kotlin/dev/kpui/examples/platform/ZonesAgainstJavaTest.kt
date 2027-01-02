package dev.kpui.examples.platform

import java.io.File
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What Linux reads from its zone files ([ZoneRules]) and how a wall time becomes a moment
 * ([Zone.moment]) are held to Java here, which the apps counted with before and still do on the
 * JVM and on Android.
 */
class ZonesAgainstJavaTest {
    private val folder = File("/usr/share/zoneinfo")

    // Zones of every kind: the north's and the south's summer time, half and quarter hours, a change of
    // half an hour (Lord Howe), a day that was left out (Apia in 2011), and ones that never change.
    private val zones = listOf(
        "Europe/Vienna", "Europe/London", "Europe/Lisbon", "Europe/Moscow", "America/New_York", "America/Los_Angeles",
        "America/Sao_Paulo", "America/St_Johns", "Asia/Kathmandu", "Asia/Kolkata", "Asia/Tokyo", "Asia/Tehran",
        "Australia/Sydney", "Australia/Lord_Howe", "Pacific/Auckland", "Pacific/Apia", "Pacific/Chatham",
        "Africa/Cairo", "Africa/Casablanca", "Atlantic/Azores", "Antarctica/Troll", "UTC",
    )

    @Test
    fun theZoneFilesGiveJavasOffsets() {
        if (!File(folder, "Europe/Vienna").isFile) return
        val random = Random(576)
        val wrong = ArrayList<String>()
        var checked = 0
        // From 1970 to the present, where the files and Java's own copy of the database agree whatever their
        // age; what a country decides after a copy was made, only the newer one knows.
        val from = 0L
        val until = 1_767_225_600_000 // 1 January 2026
        for (name in zones) {
            val file = File(folder, name).takeIf { it.isFile } ?: continue
            val rules = ZoneRules.read(file.readBytes()) ?: error("$name is not read")
            val java = TimeZone.getTimeZone(name)
            repeat(20_000) {
                val at = random.nextLong(from, until)
                checked++
                if (rules.offset(at) != java.getOffset(at) && wrong.size < 20) wrong += "$name at $at: Java has ${java.getOffset(at)}, the file ${rules.offset(at)}"
            }
            // Around every hour of the last years, where the changes are.
            var at = until - 6L * 365 * 86_400_000
            while (at < until) {
                for (near in longArrayOf(at - 1, at, at + 1)) {
                    checked++
                    if (rules.offset(near) != java.getOffset(near) && wrong.size < 20) wrong += "$name at $near: Java has ${java.getOffset(near)}, the file ${rules.offset(near)}"
                }
                at += 1_800_000
            }
        }
        assertEquals(emptyList(), wrong, "of $checked")
        assertTrue(checked > 100_000, "only $checked")
    }

    /** The rule at a file's end, which counts for the years after its last change: the zones whose rule has long been the same. */
    @Test
    fun theYearsAheadGoByTheRule() {
        if (!File(folder, "Europe/Vienna").isFile) return
        val wrong = ArrayList<String>()
        for (name in listOf("Europe/Vienna", "America/New_York", "Australia/Sydney", "Australia/Lord_Howe", "Pacific/Auckland", "Asia/Tokyo", "Atlantic/Azores")) {
            val rules = ZoneRules.read(File(folder, name).readBytes())!!
            val java = TimeZone.getTimeZone(name)
            var at = 1_767_225_600_000
            // To 2090, every half hour of it and the milliseconds beside.
            while (at < 3_786_912_000_000) {
                if (rules.offset(at) != java.getOffset(at) || rules.offset(at - 1) != java.getOffset(at - 1)) {
                    if (wrong.size < 20) wrong += "$name at $at: Java has ${java.getOffset(at)}, the file ${rules.offset(at)}"
                }
                at += 1_800_000
            }
        }
        assertEquals(emptyList(), wrong)
    }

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
