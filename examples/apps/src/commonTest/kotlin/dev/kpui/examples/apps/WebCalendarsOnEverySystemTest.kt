package dev.kpui.examples.apps

import dev.kpui.CalendarDate
import dev.kpui.examples.apps.calendar.CalendarFetch
import dev.kpui.examples.apps.calendar.CalendarFile
import dev.kpui.examples.apps.calendar.CalendarLeads
import dev.kpui.examples.apps.calendar.FetchedCalendar
import dev.kpui.examples.apps.calendar.SubscribedCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.calendar.WebCalendarFetch
import dev.kpui.examples.platform.HttpAnswer
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.readText
import dev.kpui.examples.platform.zoneNamed
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers

/**
 * The calendars others publish on the web, which only the JVM could fetch and keep: what an address
 * is, the folder they are kept in and the names in it, and what is asked of a server. It runs on
 * the JVM, on Linux without one and in a browser, with the same answers on all three, so a folder
 * one of them made is the other's too. What the JVM's own fetch does with a real server, and the
 * pages, are in `SubscribedCalendarsTest`.
 */
class WebCalendarsOnEverySystemTest {
    private val vienna = zoneNamed("Europe/Vienna")
    private val tuesday = CalendarDate(2026, 12, 1).epochDay
    private var now = WallTime.millis(tuesday * WallTime.DAY + 7 * 60, vienna)
    private val folder = MemoryFolder()

    // The web: what is at an address, or nothing, as without a connection.
    private val web = HashMap<String, String>()
    private val asked = ArrayList<String>()
    private val fetch = CalendarFetch { address, mark ->
        asked += address
        val text = web[address] ?: throw IOException("no way to the server")
        val new = "\"${text.length}\""
        FetchedCalendar(if (new == mark) null else text.encodeToByteArray(), new)
    }

    private fun open(fetch: CalendarFetch = this.fetch) = SubscribedCalendars(folder, fetch, { vienna }, { now }, Dispatchers.Unconfined)

    // Everything here answers at once, the files from memory and the server from the test, so nothing is
    // waited for: a browser's tests could not wait for it either.
    private fun <T> atOnce(block: suspend () -> T): T {
        var result: Result<T>? = null
        block.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
        return (result ?: error("It waits for something")).getOrThrow()
    }

    private fun lesson(title: String, hour: String) =
        "BEGIN:VEVENT\r\nUID:$title\r\nSUMMARY:$title\r\nDTSTART;TZID=Europe/Vienna:20261201T${hour}0000\r\nDURATION:PT50M\r\nRRULE:FREQ=WEEKLY\r\nEND:VEVENT\r\n"

    private fun timetable(vararg lessons: String, name: String = "Class 4b") =
        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//School//EN\r\nX-WR-CALNAME:$name\r\n" + lessons.joinToString("") + "END:VCALENDAR\r\n"

    private fun SubscribedCalendars.shows() = atOnce { events(tuesday, tuesday + 6) }.map { "${it.title} ${WallTime.ofDay(it.start) / 60}" }

    @Test
    fun anAddressIsWhatJavasReaderTookForOne() {
        val read = mapOf(
            " webcal://school.example.org/4b.ics " to "https://school.example.org/4b.ics",
            "WEBCALS://example.org/a.ics" to "https://example.org/a.ics",
            "HTTPS://Example.org/A.ics?class=4b&week=%2B1#top" to "https://Example.org/A.ics?class=4b&week=%2B1#top",
            "http://example.org:8080/a.ics" to "http://example.org:8080/a.ics",
            "example.org/a.ics" to "https://example.org/a.ics",
            "https://reader:key@example.org/a.ics" to "https://reader:key@example.org/a.ics",
            "https://localhost/a.ics" to "https://localhost/a.ics",
            "https://192.168.1.20/a.ics" to "https://192.168.1.20/a.ics",
            "https://example.org./a.ics" to "https://example.org./a.ics",
            "https://example.org/käse/(1)~a.ics" to "https://example.org/käse/(1)~a.ics",
        )
        for ((given, address) in read) assertEquals(address, SubscribedCalendars.addressOf(given), given)
        val refused = listOf(
            "", "maths", "ftp://example.org/a.ics", "file:///etc/passwd", "javascript://example.org/%0Aalert(1)", "https://", "a b.org",
            "https://example.org/a b.ics", "https://example.org/a\nb.ics", "https://example.org/a\u00a0b.ics", "https://example.org/a\"b.ics",
            "https://example.org/a<b>.ics", "https://example.org/a[1].ics", "https://example.org/100%", "https://example.org/%zz.ics",
            "https://example.org/a#b#c", "https://exa_mple.org/a.ics", "https://-example.org/a.ics", "https://example-.org/a.ics",
            "https://example..org/a.ics", "https://.example.org/a.ics", "https://münchen.example/a.ics", "https://example.org:port/a.ics",
            "https://a@b@example.org/a.ics", "https://example.123/a.ics", "https://1.2.3/a.ics", "https://[::1]/a.ics", "https://:443/a.ics",
        )
        for (given in refused) assertNull(SubscribedCalendars.addressOf(given), given)

        // All that is ever shown of an address, which may be the key to a private calendar.
        assertEquals("example.org", SubscribedCalendars.host("https://www.example.org/private-1234/basic.ics?key=5678"))
        assertEquals("example.org", SubscribedCalendars.host("https://reader:key@example.org:8443/a.ics"))
        assertEquals("The server", SubscribedCalendars.host("https://exa mple.org/private-1234"))
    }

    @Test
    fun aCalendarIsKeptInTheFolderTheJvmMade() {
        val address = "https://school.example.org/4b.ics"
        web[address] = timetable(lesson("Maths", "08"), lesson("Music", "10"))
        val source = open()
        assertFalse(source.any)
        val id = atOnce { source.subscribe(" webcal://school.example.org/4b.ics ") }
        assertTrue(source.any)
        // The first twelve bytes of the address's SHA-256 and of the event's name for itself, as Java counted them.
        assertEquals("6c6c93427607b19f6436ea97", id)
        assertTrue(atOnce { source.events(tuesday, tuesday) }.first().id.startsWith("$id.01048162ed9f3c90314dad14"))
        assertEquals(setOf("address", "calendar.ics", "color", "displayname", "etag"), folder.list(id)!!.map { it.name }.toSet())
        assertEquals(address, folder.readText("$id/address"))
        assertEquals("Class 4b", folder.readText("$id/displayname"))
        assertEquals(web[address], folder.readText("$id/calendar.ics"))
        assertEquals("\"${web[address]!!.length}\"", folder.readText("$id/etag"))
        assertEquals(now, folder.entry("$id/calendar.ics")!!.modified, "the file's time is when it was fetched")
        assertEquals(listOf("Maths 8", "Music 10"), source.shows())

        // Read anew, as at the next start and by another program: the same, without a word to the server.
        val again = open()
        assertTrue(again.any)
        val info = atOnce { again.calendars() }.single()
        assertEquals(listOf(id, "Class 4b", "school.example.org"), listOf(info.id, info.name, info.from!!.server))
        assertEquals(WallTime.of(now, vienna), info.from!!.fetched)
        assertEquals(listOf("Maths 8", "Music 10"), again.shows())
        assertEquals(1, asked.size)

        // Nothing new leaves the file and notes the hour; something new replaces it.
        now += 3_600_000L
        atOnce { again.refresh() }
        assertEquals(now, folder.entry("$id/calendar.ics")!!.modified)
        web[address] = timetable(lesson("Maths", "09"))
        atOnce { again.refresh() }
        assertEquals(listOf("Maths 9"), again.shows())
        assertEquals(web[address], folder.readText("$id/calendar.ics"))

        // What the user says of it lies beside it: a name, a colour, and when to be reminded.
        assertEquals(id, atOnce { again.saveCalendar(id, "Lena's lessons", 0x3367D6) })
        assertTrue(atOnce { again.remind(id, CalendarLeads(10, 360)) })
        assertEquals("Lena's lessons", folder.readText("$id/displayname"))
        assertEquals("10\n360\n", folder.readText("$id/remind"))
        val third = atOnce { open().calendars() }.single()
        assertEquals(listOf<Any?>("Lena's lessons", 0x3367D6, CalendarLeads(10, 360)), listOf(third.name, third.color, third.from!!.leads))

        // Gone with everything of it, also a file another program left half written.
        folder.write("$id/.calendar.ics.tmp", ByteArray(3))
        assertTrue(atOnce { again.deleteCalendar(id) })
        assertEquals(emptySet(), folder.paths)
        assertNull(folder.list(id))
        assertFalse(open().any)
    }

    @Test
    fun aCalendarThatCannotBeKeptLeavesNothingBehind() {
        web["https://school.example.org/4b.ics"] = timetable(lesson("Maths", "08"))
        folder.refuses = { it.endsWith("/calendar.ics") }
        val source = open()
        assertEquals("The calendar could not be saved.", assertFailsWith<IOException> { atOnce { source.subscribe("school.example.org/4b.ics") } }.message)
        assertEquals(emptySet(), folder.paths)
        assertEquals(emptyList(), folder.list())
        assertEquals(emptyList(), atOnce { source.calendars() })
        // One that is half there, from a program that ended in the middle, is none.
        folder.refuses = { false }
        folder.write("0123456789abcdef01234567/address", "https://school.example.org/4b.ics".encodeToByteArray())
        assertEquals(emptyList(), atOnce { open().calendars() })
    }

    @Test
    fun theServerIsAskedForWhatIsNewAndOnlyAtAProtectedAddress() {
        val text = timetable(lesson("Maths", "08")).encodeToByteArray()
        val requests = ArrayList<Pair<String, Map<String, String>>>()
        var answer = HttpAnswer(200, text, mapOf("etag" to "\"1\"", "content-type" to "text/calendar"))
        val fetch = WebCalendarFetch { address, headers ->
            requests += address to headers
            answer
        }
        val first = atOnce { fetch.get("https://example.org/a.ics", null) }
        assertContentEquals(text, first.bytes)
        assertEquals("\"1\"", first.mark)
        assertEquals(mapOf("Accept" to "text/calendar, */*;q=0.5"), requests.single().second)

        // With what the last answer came with, and "nothing new" is no calendar and keeps that.
        answer = HttpAnswer(304, ByteArray(0))
        val second = atOnce { fetch.get("https://example.org/a.ics", "\"1\"") }
        assertNull(second.bytes)
        assertEquals("\"1\"", second.mark)
        assertEquals("\"1\"", requests.last().second["If-None-Match"])

        for (status in listOf(204, 301, 401, 404, 500)) {
            answer = HttpAnswer(status, "no".encodeToByteArray())
            if (status == 204) assertEquals(2, atOnce { fetch.get("https://example.org/a.ics", null) }.bytes!!.size)
            else assertEquals("the server answered $status", assertFailsWith<IOException> { atOnce { fetch.get("https://example.org/a.ics", null) } }.message)
        }
        answer = HttpAnswer(200, ByteArray(CalendarFile.MOST_BYTES + 1))
        assertEquals("too large for a calendar", assertFailsWith<IOException> { atOnce { fetch.get("https://example.org/a.ics", null) } }.message)

        // Anything else is not asked at all, and what is said does not name it.
        val before = requests.size
        for (address in listOf("http://example.org/private-1234/basic.ics", "file:///etc/passwd", "HTTPS://example.org/a.ics", "")) {
            val failure = assertFailsWith<IOException>(address) { atOnce { fetch.get(address, null) } }
            assertEquals("not a protected address", failure.message)
        }
        assertEquals(before, requests.size)
    }

    @Test
    fun anOldLinkIsAskedProtectedAndNoAddressIsEverSaid() {
        val requests = ArrayList<String>()
        val text = timetable(lesson("Maths", "08")).encodeToByteArray()
        var there = false
        val source = open(
            WebCalendarFetch { address, _ ->
                requests += address
                if (there) HttpAnswer(200, text) else throw IOException("Unable to resolve host")
            },
        )
        val failure = assertFailsWith<IOException> { atOnce { source.subscribe("http://www.example.org/private-1234/basic.ics") } }
        assertEquals("example.org could not be reached, or has no calendar there.", failure.message)
        assertEquals(listOf("https://www.example.org/private-1234/basic.ics"), requests, "the unprotected one is not asked")
        there = true
        val id = atOnce { source.subscribe("http://www.example.org/private-1234/basic.ics") }
        assertEquals("https://www.example.org/private-1234/basic.ics", folder.readText("$id/address"))
        assertEquals("example.org", atOnce { source.calendars() }.single().from!!.server)
    }
}
