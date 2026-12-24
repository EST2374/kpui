package dev.kpui.examples.apps

import dev.kpui.examples.apps.messages.TextTarget
import dev.kpui.examples.apps.messages.findsIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a message holds besides web links (S1): phone numbers, e-mail addresses, street addresses and dates. */
class MessagesFindsTest {
    // Sunday, 6 December 2026.
    private val today = SampleDates.DEC_6_2026_NOON / SampleDates.DAY

    private inline fun <reified T : TextTarget> found(text: String): List<Pair<String, T>> =
        findsIn(text, today).mapNotNull { find -> (find.target as? T)?.let { text.substring(find.start, find.end) to it } }

    private fun phones(text: String) = found<TextTarget.Phone>(text).map { it.second.number }
    private fun places(text: String) = found<TextTarget.Place>(text).map { it.second.words }

    /** The dates as "days from today, time, end": "+1 18:30-20:00". */
    private fun dates(text: String) = found<TextTarget.Event>(text).map { (_, event) ->
        fun clock(minute: Int) = "${minute / 60}:${(minute % 60).toString().padStart(2, '0')}"
        "+${event.day - today}" + (event.minute?.let { " " + clock(it) } ?: "") +
            (event.endMinute?.let { "-" + clock(it) + if (event.endDay != event.day) "+1" else "" } ?: "")
    }

    @Test
    fun phoneNumbersAreReadInTheWaysPeopleWriteThem() {
        for ((text, number) in listOf(
            "Ruf mich an: 0664 1234567" to "06641234567",
            "+43 664 123 45 67 ist meine neue Nummer" to "+436641234567",
            "+43 (0)316 873-5000" to "+433168735000",
            "Meine Nummer: 0316/873-5000." to "03168735000",
            "(0316) 873 5000" to "03168735000",
            "Bin da (0664 1234567)" to "06641234567",
            "Tel. 5811234" to "5811234",
            "Tel. Nr. 0664 1234567" to "06641234567",
            "0664 1234567 18:30" to "06641234567",
            "Ihr Paket, Auftrag 4711: 0800 1234567" to "08001234567",
            "01 23 45 67 89" to "0123456789",
            "(555) 123-4567" to "5551234567",
            "call 555-123-4567 now" to "5551234567",
            "Anna\n+447700900123\nJonas" to "+447700900123",
        )) assertEquals(listOf(number), phones(text), text)
        assertEquals(listOf("06641234567", "0316873500"), phones("0664 1234567 / 0316 873500"))
        assertEquals("(0316) 873 5000", found<TextTarget.Phone>("Büro (0316) 873 5000!").single().first)
        assertEquals("0664 1234567", found<TextTarget.Phone>("Bin da (0664 1234567)").single().first)
    }

    @Test
    fun otherNumbersAreNoPhones() {
        for (text in listOf(
            "Ihr Code: 012345678", "01234567 is your verification code", "Sendungsnummer 00340434161094021501", "Sendungsnummer: 0123456789",
            "IBAN AT61 1904 3002 3457 3201", "DE89 3704 0044 0532 0130 00", "Kundennummer 0123456789", "Nr. 0123456789", "Bestellung 0123456789",
            "08-12-2026", "2026-12-06", "call 2026-12-06", "Mo 08-12 13-17 Uhr", "01.02.2026 03:04", "EUR 01234567,89", "#0123456789", "12345678",
            "0,99 €", "00:30 - 01:45", "x01234567890", "1+12345678901", "Wir sind 100 000 000 Leute", "https://example.com/0664/1234567",
        )) assertEquals(emptyList(), phones(text), text)
    }

    @Test
    fun aNumberNeverHoldsWhatADialPadWouldAct() {
        // "*#21#" and the like change the phone's settings when they are dialled.
        for (text in listOf("*21*06641234567#", "Tel. *#06#", "+43 664 1234567*21#")) {
            assertTrue(phones(text).all { number -> number.all { it.isDigit() || it == '+' } }, text)
        }
    }

    @Test
    fun emailAddressesAreFound() {
        fun emails(text: String) = found<TextTarget.Email>(text).map { it.second.address }
        assertEquals(listOf("anna.huber+x@example.co.uk"), emails("Schreib an anna.huber+x@example.co.uk."))
        assertEquals(listOf("a@b.at", "c@d.de"), emails("a@b.at, c@d.de"))
        for (text in listOf("anna@home", "@anna", "anna@", "a@b.c", "https://user@example.com/x")) assertEquals(emptyList(), emails(text), text)
    }

    @Test
    fun streetAddressesAreFound() {
        for ((text, words) in listOf(
            "Wir treffen uns Herrengasse 16" to "Herrengasse 16",
            "Herrengasse 16, 8010 Graz." to "Herrengasse 16, 8010 Graz",
            "Herrengasse 16 8010 Graz um 18 Uhr" to "Herrengasse 16, 8010 Graz",
            "Adresse:\nHerrengasse 16\nA-8010 Graz\nLG" to "Herrengasse 16, A-8010 Graz",
            "Hauptstr.12a" to "Hauptstr.12a",
            "Treffpunkt Wiener Straße 12/3/7, Top 4, 1100 Wien" to "Wiener Straße 12/3/7, 1100 Wien",
            "komm in die hauptstraße 5" to "hauptstraße 5",
            "Am Alten Markt 3" to "Am Alten Markt 3",
            "Karl-Lueger-Platz 2" to "Karl-Lueger-Platz 2",
            "beim Sigmund Freud Platz 2" to "Sigmund Freud Platz 2",
            "Hauptplatz 1, Graz" to "Hauptplatz 1, Graz",
            "Hauptplatz 1 in Graz." to "Hauptplatz 1, Graz",
            "Hauptplatz 1, Treffpunkt ist der Brunnen" to "Hauptplatz 1",
            "Hauptplatz 5 am Samstag" to "Hauptplatz 5",
            "Dorf 12, 8045 Weinitzen" to "Dorf 12, 8045 Weinitzen",
            "Ring 3, 6020 Innsbruck" to null,
            "It is 10 Downing Street, London" to "10 Downing Street, London",
            "10 Downing Street, London SW1A 2AA" to "10 Downing Street, London SW1A 2AA",
            "221b Baker St. at 7" to "221b Baker St.",
            "1 Main Street, San Francisco, CA 94105" to "1 Main Street, San Francisco, CA 94105",
        )) if (words != null) assertEquals(listOf(words), places(text), text)
    }

    @Test
    fun whatOnlySoundsLikeAStreetIsNone() {
        for (text in listOf(
            "Reihe 5 Platz 12", "Wir sind auf Platz 3", "Parkplatz 12", "Sitzplatz 14, Wagen 21", "Hauptplatz 18 Uhr", "Hauptplatz 18:30", "Hauptplatz 6.12.",
            "Heimweg 5 Minuten", "auf der straße 5 autos", "Hauptplatz 6. Dezember", "Der Weg 5 ist gesperrt", "Supermarkt 5 Euro", "Gleis 5", "2026 Street",
            "Rechnung 12, 1010 Wien", "Hering 3 Stück",
        )) assertEquals(emptyList(), places(text), text)
    }

    @Test
    fun datesAndTimesAreFound() {
        for ((text, date) in listOf(
            "Ihr Termin am 07.12.2026 um 14:30 Uhr" to "+1 14:30",
            "7.12.26 14.30 Uhr" to "+1 14:30",
            "Mo, 07.12., 14:30" to "+1 14:30",
            "Am 24.12. kommen wir" to "+18",
            "am 7.1. ist Schule" to "+32",
            "24. Dezember, 18 Uhr" to "+18 18:00",
            "6. dezember" to "+0",
            "December 24th at 7:30 pm" to "+18 19:30",
            "24 December 2026" to "+18",
            "2026-12-24 18:00" to "+18 18:00",
            "Donnerstag, den 24.12.2026 von 10:00 bis 11:30 Uhr" to "+18 10:00-11:30",
            "morgen um 8" to "+1 8:00",
            "Morgen 16-18 Uhr" to "+1 16:00-18:00",
            "heute Abend um 8?" to "+0 20:00",
            "heute Morgen um 8" to "+0 8:00",
            "tonight at 9" to "+0 21:00",
            "übermorgen ab 18:30" to "+2 18:30",
            "am Freitag um 18:30" to "+5 18:30",
            "Friday 7-9 pm" to "+5 19:00-21:00",
            "Friday 11-1 pm" to "+5 11:00-13:00",
            "Fr. 18 Uhr" to "+5 18:00",
            "Sonntag um 10" to "+7 10:00",
            "um 18:30 am Freitag" to "+5 18:30",
            "um 18 am Freitag" to "+5 18:00",
            "um 8 am Freitag" to "+5 8:00",
            "8 am Friday" to "+5 8:00",
            "12 am on Friday" to "+5 0:00",
            "Hauptplatz 5 am 24.12." to "+18",
            "7pm tomorrow" to "+1 19:00",
            "Samstag 22-2 Uhr" to "+6 22:00-2:00+1",
            "Samstag 20:00-24:00" to "+6 20:00-0:00+1",
            "tomorrow at 7 Baker Street" to null,
            "am Freitag um 8 Euro" to null,
            "31.12.2026 23:59" to "+25 23:59",
        )) assertEquals(listOfNotNull(date), dates(text), text)
        assertEquals("um 18:30 am Freitag", found<TextTarget.Event>("Treffen um 18:30 am Freitag?").single().first)
        assertEquals("Friday at 7 pm", found<TextTarget.Event>("See you Friday at 7 pm.").single().first)
    }

    @Test
    fun whatIsNoAppointmentStaysText() {
        for (text in listOf(
            "Bis morgen!", "Guten Morgen um 8 Uhr", "am Morgen um 8 Uhr", "jeden Freitag um 18 Uhr", "every Friday at 7 pm", "Letzten Freitag um 8",
            "Rechnung vom 01.12.2026", "am 1.12. war es kalt", "Version 1.5. ist da", "31.2.2027", "30. Februar", "32.12.2026", "Friday was nice", "um 18:30 Uhr",
            "192.168.1.1", "3 may come later", "heute 5 Leute", "heute 25 Uhr", "am 24.12.2026.1", "morgen 1.250 Euro",
        )) assertEquals(emptyList(), dates(text), text)
    }

    @Test
    fun anAppointmentKnowsItsWordsAndItsPlace() {
        val text = "Hallo Anna,\nZahnarzt am 10.12. um 9:15, Hauptplatz 1, 8010 Graz.\nTel. 0316 873500"
        val event = found<TextTarget.Event>(text).single().second
        assertEquals("Zahnarzt am 10.12. um 9:15, Hauptplatz 1, 8010 Graz.", event.title)
        assertEquals("Hauptplatz 1, 8010 Graz", event.location)
        assertEquals(text, event.note)
        assertEquals(3, findsIn(text, today).size)
    }

    @Test
    fun findsNeverOverlapAndLongTextsTakeNoTime() {
        val mixed = "https://example.com/12.12.2026 0664 1234567 24.12. Herrengasse 16, 8010 Graz 18 Uhr a@b.at "
        val pieces = listOf(mixed, "1 ", "12.", "0664 ", "A", "Aa ", "a.", "Am ", "a@", "18:", "+", "12-", "(")
        for (piece in pieces) {
            val text = piece.repeat(20_000 / piece.length)
            val start = System.nanoTime()
            val finds = findsIn(text, today)
            val millis = (System.nanoTime() - start) / 1_000_000
            assertTrue(millis < 2_000, "$piece took $millis ms")
            for ((a, b) in finds.zipWithNext()) assertTrue(a.end <= b.start)
            for (find in finds) assertTrue(find.start in 0 until find.end && find.end <= text.length)
        }
    }

    @Test
    fun aMessageOfTenThousandDatesIsReadAtOnce() {
        // Each of these was looked at against the whole message: the one-time code was read out of
        // all of it for every number, the title's line cut out for every date, and every find
        // held against all before it. "Mo 8 " took twenty seconds, now a quarter of one.
        for (piece in listOf("Mo 8 ", "1. ", "am 1.2. ", "Fr 8 Uhr ", "12.3.2027 ", "Tel 12345 ", "5 am Samstag ")) {
            val text = piece.repeat(100_000 / piece.length)
            val start = System.nanoTime()
            val finds = findsIn(text, today)
            val millis = (System.nanoTime() - start) / 1_000_000
            assertTrue(millis < 4_000, "$piece took $millis ms")
            for ((a, b) in finds.zipWithNext()) assertTrue(a.end <= b.start)
        }
        assertEquals(12_500, findsIn("am 1.2. ".repeat(12_500), today).size)
        assertEquals(10_000, phones("Tel 12345 ".repeat(10_000)).size)
    }

    @Test
    fun theDatesOfALineShareItsTitleAndThoseOfTheNextHaveTheirs() {
        val text = "Zahnarzt am 10.12. oder am 11.12.\n  Friseur am 12.12. um 9 Uhr  \nund am 13.12."
        assertEquals(
            listOf("Zahnarzt am 10.12. oder am 11.12.", "Zahnarzt am 10.12. oder am 11.12.", "Friseur am 12.12. um 9 Uhr", "und am 13.12."),
            found<TextTarget.Event>(text).map { it.second.title },
        )
        val long = "Treffen am 10.12. " + "und noch viel mehr ".repeat(10) + "am 11.12."
        assertEquals(listOf(long.take(80).trimEnd() + "…").let { it + it }, found<TextTarget.Event>(long).map { it.second.title })
    }
}
