package dev.kpui.examples.apps

import com.sun.net.httpserver.HttpServer
import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarFetch
import dev.kpui.examples.apps.calendar.CalendarLeads
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarReminders
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.FetchedCalendar
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.RecordedCalendarPlatform
import dev.kpui.examples.apps.calendar.SubscribedCalendars
import dev.kpui.examples.apps.calendar.UrlCalendarFetch
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.calendar.calendarThemes
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** W12: calendars that others publish on the web. */
class SubscribedCalendarsTest {
    private val folder: File = Files.createTempDirectory("kpui-subscribed").toFile()
    private var zone = TimeZone.getTimeZone("Europe/Vienna")
    private val tuesday = CalendarDate(2026, 12, 1).epochDay
    private var now = WallTime.millis(tuesday * WallTime.DAY + 7 * 60, zone)

    // The web: what is at an address, or nothing, as without a connection.
    private val web = HashMap<String, String>()
    private val asked = ArrayList<String>()
    private var waits: CompletableDeferred<Unit>? = null
    private val fetch = CalendarFetch { address, mark ->
        asked += address
        waits?.await()
        val text = web[address] ?: throw IOException("no way to the server")
        val new = text.hashCode().toString()
        FetchedCalendar(if (new == mark) null else text.encodeToByteArray(), new)
    }

    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    private fun open(fetch: CalendarFetch = this.fetch) = SubscribedCalendars(JavaFolder(folder), fetch, { zone }, { now }, Dispatchers.Unconfined)

    private fun lesson(title: String, hour: String, uid: String = title) =
        "BEGIN:VEVENT\r\nUID:$uid\r\nSUMMARY:$title\r\nDTSTART;TZID=Europe/Vienna:20261201T${hour}0000\r\nDURATION:PT50M\r\n" +
            "RRULE:FREQ=WEEKLY\r\nBEGIN:VALARM\r\nACTION:DISPLAY\r\nTRIGGER:-PT10M\r\nEND:VALARM\r\nEND:VEVENT\r\n"

    private fun timetable(vararg lessons: String, name: String? = "Class 4b") =
        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//School//EN\r\n" + (if (name == null) "" else "X-WR-CALNAME:$name\r\n") + lessons.joinToString("") + "END:VCALENDAR\r\n"

    private fun SubscribedCalendars.shows(days: Long = 6) = runBlocking { events(tuesday, tuesday + days).map { "${it.title} ${WallTime.ofDay(it.start) / 60}" } }

    @Test
    fun aTimetableShowsAndChangesByItself() = runBlocking {
        web["https://school.example.org/4b.ics"] = timetable(lesson("Maths", "08"), lesson("Music", "10"))
        val source = open()
        assertFalse(source.any)
        val id = source.subscribe(" webcal://school.example.org/4b.ics ")
        assertTrue(source.any)
        val info = source.calendars().single()
        assertEquals("Class 4b", info.name)
        assertFalse(info.writable)
        assertEquals("school.example.org", info.from!!.server)
        assertEquals(listOf("Maths 8", "Music 10"), source.shows())
        assertEquals(listOf("Maths 8", "Music 10", "Maths 8", "Music 10"), source.shows(days = 13))
        // It has a page of its own, and none of the publisher's reminders, which nothing here would keep.
        val event = source.events(tuesday, tuesday).first()
        val draft = assertNotNull(source.draft(event.id, event.start))
        assertEquals("Maths", draft.title)
        assertEquals(emptyList(), draft.notify)
        assertNull(source.save(draft))
        assertFalse(source.delete(event.id, event.start))

        var changes = 0
        source.observe { changes++ }
        source.refresh(3_600_000L)
        assertEquals(1, asked.size, "fetched again within the hour")
        now += 3_600_000L
        source.refresh(3_600_000L)
        assertEquals(2, asked.size)
        assertEquals(0, changes, "nothing new was a change")
        assertEquals(WallTime.of(now, zone), source.calendars().single().from!!.fetched)

        web["https://school.example.org/4b.ics"] = timetable(lesson("Maths", "09"))
        source.refresh()
        assertEquals(1, changes)
        assertEquals(listOf("Maths 9"), source.shows())

        // Named and coloured by the user, which the next fetch leaves; and gone, with its folder.
        assertEquals(id, source.saveCalendar(id, "Lena's lessons", 0x3367D6))
        source.refresh()
        assertEquals(listOf("Lena's lessons" to 0x3367D6), open().calendars().map { it.name to it.color })
        assertTrue(source.deleteCalendar(id))
        assertFalse(source.any)
        assertEquals(emptyList(), open().calendars())
    }

    @Test
    fun withoutAConnectionTheLastStateShows() = runBlocking {
        val address = "https://city.example.org/bins"
        web[address] = timetable(lesson("Paper", "06"), name = null)
        open().subscribe("city.example.org/bins")
        web.clear()
        val again = open()
        assertEquals(listOf("Paper 6"), again.shows())
        assertEquals("city.example.org", again.calendars().single().name)
        now += 2 * 3_600_000L
        again.refresh()
        assertTrue(again.calendars().single().from!!.failed)
        assertEquals(listOf("Paper 6"), again.shows())
        // Nor does a page that asks to sign in take the events away.
        web[address] = "<html>Sign in</html>"
        again.refresh()
        assertEquals(listOf("Paper 6"), again.shows())
        web[address] = timetable(lesson("Glass", "06"), name = null)
        again.refresh()
        assertFalse(again.calendars().single().from!!.failed)
        assertEquals(listOf("Glass 6"), again.shows())
        // One broken line and a remark after the end do not cost the rest; half a file does, it may have been cut off.
        val broken = timetable(lesson("Glass", "06"), name = null).replace("END:VALARM", "bring it out\r\nEND:VALARM") + "X-COMMENT:made at 6\r\n"
        web[address] = broken
        again.refresh()
        assertFalse(again.calendars().single().from!!.failed)
        assertEquals(listOf("Glass 6"), again.shows())
        web[address] = broken.substringBefore("END:VCALENDAR")
        again.refresh()
        assertTrue(again.calendars().single().from!!.failed)
        assertEquals(listOf("Glass 6"), again.shows())
        // On a journey it is at another hour.
        zone = TimeZone.getTimeZone("America/New_York")
        assertEquals(listOf("Glass 0"), again.shows())
        Unit
    }

    @Test
    fun whatIsNoCalendarIsSaid() = runBlocking {
        val source = open()
        web["https://example.org/page"] = "<html></html>"
        fun problem(address: String) = assertFailsWith<IOException> { runBlocking { source.subscribe(address) } }.message
        assertEquals("What example.org has there is not a calendar.", problem("https://example.org/page"))
        // The address may be the key to a private calendar: only the server is named.
        assertEquals("example.org could not be reached, or has no calendar there.", problem("https://www.example.org/private-1234/basic.ics"))
        for (wrong in listOf("", "maths", "ftp://example.org/a.ics", "file:///etc/passwd", "https://", "a b.org")) {
            assertEquals("That is not the address of a calendar.", problem(wrong), wrong)
        }
        assertFalse(source.any)
        assertEquals("https://example.org/a.ics", SubscribedCalendars.addressOf("WEBCAL://example.org/a.ics"))

        // An old link is tried protected first, and the same calendar comes only once.
        web["https://example.org/a.ics"] = timetable(lesson("Maths", "08"))
        web["http://old.example.org/a.ics"] = timetable(lesson("Music", "08"))
        source.subscribe("http://example.org/a.ics")
        source.subscribe("https://example.org/a.ics")
        source.subscribe("http://old.example.org/a.ics")
        assertEquals(2, source.calendars().size)
    }

    // How an address was read while the JVM alone read them, with Java's own reader.
    private fun javasAddressOf(text: String): String? {
        val given = text.trim()
        val whole = when {
            given.startsWith("webcals://", ignoreCase = true) -> "https://" + given.substring(10)
            given.startsWith("webcal://", ignoreCase = true) -> "https://" + given.substring(9)
            given.startsWith("https://", ignoreCase = true) -> "https://" + given.substring(8)
            given.startsWith("http://", ignoreCase = true) -> "http://" + given.substring(7)
            "://" !in given -> "https://$given"
            else -> given
        }
        val uri = runCatching { URI(whole) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        if (uri.scheme != "https" && uri.scheme != "http" || '.' !in host && host != "localhost") return null
        return whole
    }

    @Test
    fun anAddressIsReadAsJavasReaderReadsIt() {
        val starts = listOf("https://", "http://", "webcal://", "WEBCALS://", "HtTpS://", "", "ftp://", "file://", "javascript://", "https:/", "https:")
        val servers = listOf(
            "example.org", "Example.ORG", "www.example.org", "example.org.", "localhost", "192.168.1.20", "1.2.3", "1.2.3.4.5", "256.1.1.1",
            "1.2.3.4.", "example.123", "example.1a", "exa_mple.org", "-example.org", "example-.org", "ex--ample.org", "example..org", ".example.org",
            "münchen.example", "", "a", "example.org:8080", "example.org:", "example.org:port", "reader@example.org", "reader:key@example.org",
            "a@b@example.org", "reader@", "example.org@", "bank.at@example.org", "exa mple.org", "example.org%20",
        )
        val rests = listOf(
            "", "/", "/a.ics", "/a b.ics", "/a%20b.ics", "/100%", "/%zz", "/%4", "/a?class=4b&week=1", "/a#top", "/a#b#c", "?x", "#x", "/käse.ics",
            "/a\"b", "/a<b>", "/a[1]", "/a{1}", "/a|b", "/a\\b", "/a^b", "/a`b", "/(1)~a!$&'*+,;=:@.ics", "/a\u00a0b", "/a\u2028b", "/a\tb", "/a\u0085b",
            "/\uD83D\uDE00.ics", "/a@b", "//a", "/a?b?c",
        )
        for (start in starts) for (server in servers) for (rest in rests) {
            val given = start + server + rest
            val address = javasAddressOf(given)
            assertEquals(address, SubscribedCalendars.addressOf(given), given)
            if (address != null) assertEquals(URI(address).host.removePrefix("www."), SubscribedCalendars.host(address), given)
        }
    }

    @Test
    fun fetchingFromAServer() {
        val text = timetable(lesson("Maths", "08"))
        val marks = ArrayList<String?>()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            marks += exchange.requestHeaders.getFirst("If-None-Match")
            when (exchange.requestURI.path) {
                "/old" -> { exchange.responseHeaders.add("Location", "/new.ics"); exchange.sendResponseHeaders(301, -1) }
                "/loop" -> { exchange.responseHeaders.add("Location", "/loop"); exchange.sendResponseHeaders(302, -1) }
                "/file" -> { exchange.responseHeaders.add("Location", "file:///etc/hostname"); exchange.sendResponseHeaders(302, -1) }
                "/new.ics" -> if (exchange.requestHeaders.getFirst("If-None-Match") == "\"1\"") exchange.sendResponseHeaders(304, -1) else {
                    exchange.responseHeaders.add("ETag", "\"1\"")
                    val bytes = text.encodeToByteArray()
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.write(bytes)
                }
                else -> exchange.sendResponseHeaders(404, -1)
            }
            exchange.close()
        }
        server.start()
        try {
            runBlocking {
                val base = "http://localhost:${server.address.port}"
                val source = open(UrlCalendarFetch())
                source.subscribe("$base/old")
                assertEquals(listOf("Maths 8"), source.shows())
                source.refresh()
                // Asked with what the first answer came with, and answered "nothing new".
                assertEquals(listOf(null, null, "\"1\"", "\"1\""), marks)
                assertFalse(source.calendars().single().from!!.failed)
                for (wrong in listOf("loop", "file", "missing")) assertFailsWith<IOException>(wrong) { source.subscribe("$base/$wrong") }
            }
        } finally {
            server.stop(0)
        }
    }

    private fun bins(title: String, day: Int) = "BEGIN:VEVENT\r\nUID:$title-$day\r\nSUMMARY:$title\r\nDTSTART;VALUE=DATE:202612${day.toString().padStart(2, '0')}\r\nEND:VEVENT\r\n"

    @Test
    fun itsEventsRemindWhenTheReaderAsksForIt() = runBlocking {
        val address = "https://city.example.org/bins.ics"
        web[address] = timetable(bins("Paper", 2), bins("Glass", 4), lesson("Repair café", "18"), name = "Bins")
        val source = open()
        val id = source.subscribe(address)
        val today = tuesday * WallTime.DAY
        fun due(of: SubscribedCalendars = source) = runBlocking { CalendarReminders.between(of, today, today + 7 * WallTime.DAY).map { "${it.event.title} ${(it.at - today) / 60}" } }
        assertTrue(source.calendars().single().from!!.let { it.timed && it.wholeDays && !it.leads.any })
        assertFalse(source.reminds())
        assertEquals(emptyList(), due())

        // At 18:00 on the day before; the café, which has a time, an hour before it.
        var changes = 0
        source.observe { changes++ }
        assertTrue(source.remind(id, CalendarLeads(wholeDays = 360)))
        assertEquals(1, changes)
        assertEquals(listOf("Paper 18", "Glass 66"), due())
        assertTrue(source.remind(id, CalendarLeads(60, 360)))
        assertEquals(listOf("Repair café 17", "Paper 18", "Glass 66"), due())
        assertEquals(listOf(360), source.events(tuesday + 1, tuesday + 1).single().let { source.draft(it.id, it.start) }!!.notify)

        // It is kept when the calendar changes, gets another name, and after a restart.
        web[address] = timetable(bins("Paper", 3), name = "Bins")
        source.refresh()
        source.saveCalendar(id, "Our bins", 0x3367D6)
        assertEquals(listOf("Paper 42"), due())
        val again = open()
        assertTrue(again.reminds())
        assertEquals(CalendarLeads(60, 360), again.calendars().single().from!!.leads)
        assertFalse(again.calendars().single().from!!.timed)
        assertEquals(listOf("Paper 42"), due(again))
        assertTrue(again.remind(id, CalendarLeads()))
        assertFalse(open().reminds())
        assertFalse(again.remind("gone", CalendarLeads(60)))
    }

    @Test
    fun remindingAndRingingInTheApp() {
        web["https://city.example.org/bins.ics"] = timetable(bins("Paper", 2), bins("Glass", 4), name = "Bins")
        val source = open()
        runBlocking { source.subscribe("https://city.example.org/bins.ics") }
        val platform = RecordedCalendarPlatform()
        val asker = object : PlatformAsker {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <A> ask(request: PlatformRequest<A>): A = PermissionAnswer((request as PermissionRequest).permissions.associateWith { PermissionState.Granted }) as A
            override suspend fun openSettings() {}
        }
        val model = CalendarModel(
            JoinedCalendars.withSubscriptions(MemoryCalendars(emptyList()), source), asker, SetClockTime(now, zone), SettingsStore.inMemory(), platform, subscriptions = source,
        )
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { CalendarView(model, calendarThemes(ThemeMode.Light)) }
        fun tap(id: String) { window.click(id); window.advance(400) }
        fun choose(words: String) { window.clickText(words); window.advance(400) }
        fun picture(name: String) = window.screenshot(File("build/$name.png").apply { parentFile.mkdirs() })
        try {
            window.advance(0)
            model.resume()
            window.advance(0)
            tap("more"); tap("menu-calendars")
            val id = model.calendars.single().id
            tap("name-$id")
            // Only whole days are in it, so there is one question.
            assertTrue(window.find { it.key == "edit-remind-timed" }.isEmpty())
            tap("edit-remind-days")
            picture("calendar-web-remind-choices")
            choose("The day before at 18:00")
            picture("calendar-web-remind")
            tap("calendar-save")
            assertEquals(CalendarLeads(wholeDays = 360), model.calendars.single().from!!.leads)

            // The page of an event says it, and has an alarm to set, though nothing of the event can be changed.
            val paper = model.on(tuesday + 1).single()
            model.open(paper)
            window.advance(600)
            assertTrue(window.shows("The day before at 18:00"))
            assertTrue(window.find { it.key == "event-edit" }.isEmpty())
            tap("edit-ring")
            choose("On the day at 9:00")
            picture("calendar-web-ring")
            val alarm = platform.rings.single()
            assertEquals("Paper" to tuesday + 1, alarm.label to alarm.date)
            assertEquals(9, alarm.hour)
            tap("edit-ring")
            choose("Off")
            assertEquals(emptyList(), platform.rings)
        } finally {
            window.dispose()
            model.release()
        }
    }

    @Test
    fun onAComputerRemindingIsASwitchOfItsOwn() {
        web["https://city.example.org/bins.ics"] = timetable(bins("Paper", 2), name = "Bins")
        val source = open()
        runBlocking { source.subscribe("https://city.example.org/bins.ics") }
        val asker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }
        for ((closed, words) in listOf(true to "Also while the calendar is closed.", false to "Only while the calendar is open.")) {
            val settings = SettingsStore.inMemory()
            val model = CalendarModel(
                JoinedCalendars.withSubscriptions(MemoryCalendars(emptyList()), source), asker, SetClockTime(now, zone), settings,
                RecordedCalendarPlatform(canNotify = false, reminds = true, remindsClosed = closed), hasOwn = { true }, subscriptions = source,
            )
            val window = HeadlessWindow(1000, 760, clock = VirtualClock()) { CalendarView(model, calendarThemes(ThemeMode.Light)) }
            fun tap(id: String) { window.click(id); window.advance(400) }
            try {
                window.advance(0)
                model.resume()
                window.advance(0)
                tap("more"); tap("menu-calendars")
                assertTrue(window.shows(words))
                window.screenshot(File("build/calendar-computer-reminds.png"))
                assertTrue(model.notifies)
                tap("notifies")
                assertFalse(model.notifies)
                assertEquals(false, settings.boolean(CalendarModel.NOTIFIES))
                tap("notifies-row")
                assertTrue(model.notifies, "the whole row takes the tap")
                tap("notifies-row")
                assertFalse(model.notifies)
                tap("name-${model.calendars.single().id}")
                assertTrue(window.find { it.key == "edit-remind-days" }.isNotEmpty())
            } finally {
                window.dispose()
                model.release()
            }
        }
    }

    @Test
    fun addingOneInTheApp() {
        web["https://school.example.org/4b.ics"] = timetable(lesson("Maths", "08"), lesson("Music", "10"))
        val source = open()
        // A phone that did not allow its own calendars to be read.
        val asker = object : PlatformAsker {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <A> ask(request: PlatformRequest<A>): A = when (request) {
                is PermissionRequest -> PermissionAnswer(request.permissions.associateWith { PermissionState.Denied }) as A
                else -> error("not asked for in the calendar")
            }
            override suspend fun openSettings() {}
        }
        val model = CalendarModel(
            JoinedCalendars.withSubscriptions(MemoryCalendars(emptyList()), source), asker, SetClockTime(now, zone), SettingsStore.inMemory(), RecordedCalendarPlatform(),
            subscriptions = source,
        )
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { CalendarView(model, calendarThemes(ThemeMode.Light)) }
        fun tap(id: String) { window.click(id); window.advance(400) }
        fun picture(name: String) = window.screenshot(File("build/$name.png").apply { parentFile.mkdirs() })
        try {
            window.advance(0)
            model.resume()
            window.advance(0)
            picture("calendar-web-access")
            tap("access-web")
            window.window.textInput("school.example.org/5b.ics")
            tap("subscribe-add")
            assertEquals("school.example.org could not be reached, or has no calendar there.", model.subscribing!!.problem)
            picture("calendar-web-problem")
            model.subscribing!!.address = "school.example.org/4b.ics"
            window.advance(0)
            tap("subscribe-add")
            assertNull(model.subscribing)
            assertTrue(window.shows("Maths") && window.shows("Music"))
            picture("calendar-web-month")
            // Nothing can be written: there is no calendar of the user's own.
            assertTrue(window.find { it.key == "new-event" }.isEmpty())

            // Cancelled while the server takes its time: nothing is added.
            web["https://slow.example.org/a.ics"] = timetable(lesson("Slow", "12"))
            waits = CompletableDeferred()
            model.askSubscribe("webcal://slow.example.org/a.ics")
            window.advance(400)
            tap("subscribe-add")
            assertTrue(model.subscribing!!.busy)
            tap("subscribe-cancel")
            waits!!.complete(Unit)
            window.advance(400)
            assertEquals(1, model.calendars.size)
            assertFalse(window.shows("Slow"))

            tap("more"); tap("menu-calendars")
            assertTrue(window.shows("school.example.org · today at 7:00"), "${window.find { it.text != null }.map { it.text }}")
            picture("calendar-web-list")
            val id = model.calendars.single().id
            tap("name-$id")
            picture("calendar-web-name")
            tap("calendar-delete")
            assertTrue(window.shows("Remove “Class 4b”?"))
            tap("confirm-action")
            assertFalse(window.shows("school.example.org · today at 7:00"))
            assertFalse(source.any)
        } finally {
            window.dispose()
            model.release()
        }
    }
}
