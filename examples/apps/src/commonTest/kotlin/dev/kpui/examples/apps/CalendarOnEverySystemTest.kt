package dev.kpui.examples.apps

import dev.kpui.CalendarDate
import dev.kpui.examples.apps.calendar.CalendarFile
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.ICalendar
import dev.kpui.examples.apps.calendar.IcalComponent
import dev.kpui.examples.apps.calendar.IcalItem
import dev.kpui.examples.apps.calendar.IcalLine
import dev.kpui.examples.apps.calendar.Repeat
import dev.kpui.examples.apps.calendar.RepeatUnit
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.contacts.stored.StoredContacts
import dev.kpui.examples.apps.contacts.stored.VCard
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.platform.name
import dev.kpui.examples.platform.zoneNamed
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the calendar and the contacts' store took from Java's library and now take from Kotlin's, from
 * examples/platform or do themselves: the time zones, how a calendar file's lines are broken, old
 * files' letters, a card's picture, and the keys and numbers things are known by. It runs on the
 * JVM, on Linux without one and in a browser, and the answers are the same on all three.
 */
class CalendarOnEverySystemTest {
    private val vienna = zoneNamed("Europe/Vienna")
    private val tuesday = day(2026, 12, 1)

    private fun day(year: Int, month: Int, day: Int): Long = CalendarDate(year, month, day).epochDay

    private fun at(day: Long, hour: Int, minute: Int = 0) = day * WallTime.DAY + hour * 60 + minute

    // -----------------------------------------------------------------------------------------
    // The time zones
    // -----------------------------------------------------------------------------------------

    @Test
    fun theWallClockAcrossSummerTime() {
        // Summer time began on 28 March 2027 at 2:00 and ends on 31 October at 3:00.
        for (day in listOf(day(2027, 3, 27), day(2027, 3, 28), day(2027, 3, 29), day(2027, 10, 30), day(2027, 10, 31), day(2027, 11, 1))) {
            for (hour in listOf(0, 9, 12, 23)) assertEquals(at(day, hour), WallTime.of(WallTime.millis(at(day, hour), vienna), vienna))
        }
        assertEquals(at(day(2027, 3, 28), 3, 30), WallTime.of(WallTime.millis(at(day(2027, 3, 28), 2, 30), vienna), vienna), "an hour that is skipped")
        val twice = WallTime.millis(at(day(2027, 10, 31), 2, 30), vienna)
        assertEquals(at(day(2027, 10, 31), 2, 30), WallTime.of(twice + 3_600_000L, vienna), "the first of the hour that comes twice")
        for (zone in listOf("Pacific/Kiritimati", "Pacific/Pago_Pago", "Asia/Kolkata", "UTC").map(::zoneNamed)) {
            assertEquals(at(tuesday, 0, 5), WallTime.of(WallTime.millis(at(tuesday, 0, 5), zone), zone), zone.name)
        }
    }

    @Test
    fun rulesAreWrittenAsICalendarHasThemAndReadBack() {
        val start = day(2026, 12, 8)
        val endOfDay = { day: Long -> WallTime.millis((day + 1) * WallTime.DAY, vienna) - 1000L }
        val dayOf = { millis: Long -> WallTime.day(WallTime.of(millis, vienna)) }
        val rules = listOf(
            Repeat(RepeatUnit.Day) to "FREQ=DAILY",
            Repeat(RepeatUnit.Week) to "FREQ=WEEKLY;BYDAY=TU",
            Repeat(RepeatUnit.Week, every = 2, days = 0b0001010, count = 5) to "FREQ=WEEKLY;INTERVAL=2;BYDAY=TU,TH;WKST=MO;COUNT=5",
            Repeat(RepeatUnit.Month, nth = 2) to "FREQ=MONTHLY;BYDAY=2TU",
            Repeat(RepeatUnit.Year, until = day(2030, 6, 1)) to "FREQ=YEARLY;UNTIL=20300601T215959Z",
        )
        for ((repeat, rule) in rules) {
            assertEquals(rule, repeat.rule(start, endOfDay))
            assertEquals(repeat, Repeat.read(rule, start, dayOf), rule)
        }
        assertEquals("FREQ=DAILY;UNTIL=20261224", Repeat(RepeatUnit.Day, until = day(2026, 12, 24)).rule(start, null))
        assertNull(Repeat.read("FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1", start, dayOf), "the last workday is not simplified")
        assertNull(Repeat.read("FREQ=WEEKLY;BYDAY=MO", start, dayOf), "a start that is not one of its days")
    }

    @Test
    fun aSeriesKeepsItsHourWhereItWasMadeAndMovesElsewhere() {
        // Mondays at nine in Vienna, over the night its summer time begins in (28 March 2027).
        val monday = day(2027, 3, 22)
        val draft = EventDraft(title = "Training", start = at(monday, 9), end = at(monday, 10), repeat = Repeat(RepeatUnit.Week))
        val text = IcalItem.create(draft, "u1", vienna, 1_800_000_000_000L)
        assertTrue("TZID=Europe/Vienna" in text && "BEGIN:VTIMEZONE" in text, text)
        fun starts(device: String) = IcalItem(text, zoneNamed(device)).events("k", "c", monday, monday + 13).map { it.start - monday * WallTime.DAY }
        assertEquals(listOf(9 * 60L, 7 * WallTime.DAY + 9 * 60), starts("Europe/Vienna"))
        // New York's summer time began two weeks before: five hours behind, then six.
        assertEquals(listOf(4 * 60L, 7 * WallTime.DAY + 3 * 60), starts("America/New_York"))
        assertEquals(listOf(8 * 60L, 7 * WallTime.DAY + 7 * 60), starts("UTC"))
    }

    // -----------------------------------------------------------------------------------------
    // The texts
    // -----------------------------------------------------------------------------------------

    @Test
    fun longLinesAreBrokenByBytesAndNeverInsideACharacter() {
        val title = "Grüße aus Österreich 🎉 ".repeat(12) + "𝄞".repeat(40)
        val root = IcalComponent("VCALENDAR", listOf(IcalLine("VERSION", "2.0")), listOf(IcalComponent("VEVENT", listOf(IcalLine("SUMMARY", title)))))
        val written = ICalendar.write(root)
        for (line in written.split("\r\n")) {
            assertTrue(line.encodeToByteArray().size <= 75, line)
            // Half a character would not come back from its bytes.
            assertEquals(line, line.encodeToByteArray().decodeToString(), line)
        }
        assertEquals(root, ICalendar.parse(written))
    }

    @Test
    fun anOldFileIsReadAsLatin1() {
        assertEquals("Käse", CalendarFile.text("Käse".encodeToByteArray()))
        assertEquals("Käse für 5 £", CalendarFile.text(byteArrayOf(0x4B, 0xE4.toByte(), 0x73, 0x65, 0x20, 0x66, 0xFC.toByte(), 0x72, 0x20, 0x35, 0x20, 0xA3.toByte())))
    }

    @Test
    fun aCardsPictureIsReadHoweverItsLinesAreBroken() {
        val picture = ByteArray(100) { (it * 37).toByte() }
        val encoded = Base64.encode(picture)
        fun card(photo: String) = VCard("BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Anna Berg\r\nPHOTO;ENCODING=b;TYPE=PNG:$photo\r\nEND:VCARD\r\n")
        assertContentEquals(picture, card(encoded).photo)
        assertContentEquals(picture, card(encoded.chunked(60).joinToString("\r\n ")).photo, "in lines, as every program writes it")
        assertContentEquals(picture, card(encoded.trimEnd('=')).photo, "without the signs that fill its end")
        assertContentEquals(picture, VCard("BEGIN:VCARD\r\nVERSION:4.0\r\nFN:Anna Berg\r\nPHOTO:data:image/png;base64,$encoded\r\nEND:VCARD\r\n").photo)
        assertNull(card("A").photo, "no picture at all")
    }

    // -----------------------------------------------------------------------------------------
    // Keys and numbers
    // -----------------------------------------------------------------------------------------

    /** The number comes from the SHA-1 of the file's name, and apps remember it: it has to stay what Java gave. */
    @Test
    fun aPersonsNumberIsTheOneJavaGave() {
        assertEquals(0x29993e364706816aL, StoredContacts.idOf("abc"))
        assertEquals(0x5a39a3ee5e6b4b0dL, StoredContacts.idOf(""))
    }

    @Test
    fun newKeysAreIdsThatBeginWithTheirTime() {
        val early = FolderStore.newKey(1_000)
        val late = FolderStore.newKey(1_800_000_000_000L)
        for (key in listOf(early, late)) assertTrue(FolderStore.isId(key) && key[14] == '7' && key[19] in "89ab", key)
        assertTrue(early.startsWith("00000000-03e8-7"), early)
        assertTrue(late.startsWith("01a3185c-5000-7"), late)
        assertTrue(early < late)
        assertTrue(FolderStore.newKey(1_000) != early)
    }
}
