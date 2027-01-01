package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.backend.Account
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.FakeServer
import dev.kpui.backend.MemorySyncStore
import dev.kpui.backend.MemoryVault
import dev.kpui.backend.Outdated
import dev.kpui.backend.SyncStatus
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarInfo
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarReminders
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.CalendarSync
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.CalendarWords
import dev.kpui.examples.apps.calendar.EditScope
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.RecordedCalendarPlatform
import dev.kpui.examples.apps.calendar.Repeat
import dev.kpui.examples.apps.calendar.RepeatUnit
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.calendar.calendarThemes
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.apps.sync.ItemsCollection
import dev.kpui.examples.apps.sync.ShelvesCollection
import dev.kpui.examples.apps.sync.SyncedText
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.nio.file.Files
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** B14 of kpui-backend's roadmap: the calendars in step between a phone and a desktop. */
class CalendarSyncTest {
    private var now = 1_796_000_000_000L
    // The sync's own rounds wait for this clock: they would run beside the test's on another thread.
    private val clock = VirtualClock().also { Kpui.uiDispatcher = it }
    private val server = FakeServer { now }
    private val folder: File = Files.createTempDirectory("kpui-calendars").toFile()
    private val zone = TimeZone.getTimeZone("Europe/Vienna")
    private val tuesday = CalendarDate(2026, 12, 1).epochDay
    private lateinit var account: Account

    @BeforeTest
    fun user() {
        account = server.addUser("anna", "secret-password")
    }

    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    private fun at(day: Long, hour: Int) = day * WallTime.DAY + hour * 60

    // A desktop has a calendar from the start; a phone, which has others, only once it is signed in.
    private inner class Device(val name: String, desktop: Boolean = true) {
        val files = File(folder, name)
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo(name, "linux"), MemoryVault()) { server.transport(name) }
        val source = StoredCalendars(JavaFolder(files), { zone }, { now }, Dispatchers.Unconfined, if (desktop) CalendarSync.first else null) { CalendarSync.place(backend, name) }
        val sync = CalendarSync(source, backend, MemorySyncStore(), { now }, listen = false)

        fun signIn() = runBlocking { assertTrue(backend.signIn("localhost:8080", "anna", "secret-password"), backend.signInError) }

        fun syncNow() = runBlocking {
            now += 1000
            sync.sync.syncNow()
        }

        fun add(title: String, start: Long, repeat: Repeat? = null, calendar: String = "personal") = runBlocking {
            now += 1000
            assertNotNull(source.save(EventDraft(null, calendar, title, start, start + 60, repeat = repeat)))
        }

        fun edit(id: String, start: Long, scope: EditScope = EditScope.All, change: (EventDraft) -> EventDraft) = runBlocking {
            now += 1000
            assertNotNull(source.save(change(source.draft(id, start)!!), scope))
        }

        fun shows(days: Long = 21): List<String> = runBlocking {
            val names = source.calendars().associate { it.id to it.name }
            source.events(tuesday, tuesday + days).map { CalendarText.medium(it.firstDay, 2026) + " " + CalendarWords.time(WallTime.ofDay(it.start), true) + " " + it.title + " in " + names[it.calendar] }
        }
    }

    private fun synced(vararg devices: Device) {
        repeat(2) { devices.forEach { it.syncNow() } }
        for (device in devices) assertTrue(device.sync.sync.status is SyncStatus.Synced, "${device.name}: ${device.sync.sync.status}")
        assertEquals(1, devices.map { it.shows() }.toSet().size, devices.joinToString("\n") { "${it.name}: ${it.shows()}" })
    }

    @Test
    fun anEventOfThePcIsOnThePhoneAndBack() {
        val pc = Device("pc")
        val phone = Device("phone", desktop = false)
        val id = pc.add("Dentist", at(tuesday, 14))
        assertEquals(emptyList(), runBlocking { phone.source.calendars() })
        pc.signIn(); phone.signIn()
        synced(pc, phone)
        assertEquals(listOf("Tue, 1 Dec 14:00 Dentist in Personal"), phone.shows())
        phone.edit(id, at(tuesday, 14)) { it.copy(start = at(tuesday, 15), end = at(tuesday, 16)) }
        phone.add("Football", at(tuesday + 1, 17), Repeat(RepeatUnit.Week))
        synced(phone, pc)
        assertEquals(listOf("Tue, 1 Dec 15:00 Dentist in Personal", "Wed, 2 Dec 17:00 Football in Personal", "Wed, 9 Dec 17:00 Football in Personal", "Wed, 16 Dec 17:00 Football in Personal"), pc.shows())
        assertTrue(runBlocking { pc.source.delete(id, at(tuesday, 15)) })
        synced(pc, phone)
        assertEquals(3, phone.shows().size)
        // The server's id of the account's first calendar is the one its contract gives it, and its events name it.
        val first = server.items(account, "calendars").keys.single()
        assertEquals('5', first[14])
        assertEquals(setOf(first), server.items(account, "calendar_items").values.map { it["calendar_id"] }.toSet())
    }

    @Test
    fun twoDevicesThatBothHadEventsKeepAll() {
        val pc = Device("pc")
        val laptop = Device("laptop")
        pc.add("Mine", at(tuesday, 9))
        laptop.add("Yours", at(tuesday, 10))
        val school = runBlocking { laptop.source.saveCalendar(null, "School", 0x3367D6)!! }
        laptop.add("Maths", at(tuesday, 8), calendar = school)
        // The first one gives its calendar a name of its own, which the second does not take back.
        runBlocking { pc.source.saveCalendar("personal", "Home", 0x123456) }
        pc.signIn(); pc.syncNow()
        laptop.signIn()
        synced(pc, laptop)
        assertEquals(listOf("Tue, 1 Dec 8:00 Maths in School", "Tue, 1 Dec 9:00 Mine in Home", "Tue, 1 Dec 10:00 Yours in Home"), pc.shows())
        assertEquals(2, server.items(account, "calendars").size)
        assertEquals(listOf("Home" to 0x123456, "School" to 0x3367D6), runBlocking { laptop.source.calendars() }.map { it.name to it.color })
    }

    @Test
    fun changesMadeOfflineGoTogether() {
        val pc = Device("pc")
        val phone = Device("phone", desktop = false)
        val id = pc.add("Training", at(tuesday, 17), Repeat(RepeatUnit.Week))
        pc.signIn(); phone.signIn()
        synced(pc, phone)
        server.offline += "phone"
        phone.edit(id, at(tuesday + 7, 17), EditScope.One) { it.copy(title = "Match") }
        phone.syncNow()
        assertTrue(phone.sync.sync.status is SyncStatus.Offline)
        pc.edit(id, at(tuesday, 17)) { it.copy(location = "Hall 2", start = at(tuesday, 18), end = at(tuesday, 19)) }
        runBlocking { pc.source.delete(id, at(tuesday + 14, 18), EditScope.One) }
        pc.syncNow()
        server.offline -= "phone"
        synced(phone, pc)
        assertTrue("Tue, 8 Dec 17:00 Match in Personal" in phone.shows() && "Tue, 1 Dec 18:00 Training in Personal" in phone.shows(), "${phone.shows()}")
        assertTrue(phone.shows().none { "15 Dec" in it }, "${phone.shows()}")
        // Both changed the same thing: the later one stays, on both.
        server.offline += "phone"
        pc.edit(id, at(tuesday, 18)) { it.copy(title = "A") }
        phone.edit(id, at(tuesday, 18)) { it.copy(title = "B") }
        pc.syncNow()
        server.offline -= "phone"
        synced(phone, pc)
        assertTrue(pc.shows().first().contains("B"), "${pc.shows()}")
    }

    @Test
    fun aCalendarGoesWithItsEvents() {
        val pc = Device("pc")
        val phone = Device("phone", desktop = false)
        pc.signIn(); phone.signIn()
        val school = runBlocking { pc.source.saveCalendar(null, "School", 0x3367D6)!! }
        pc.add("Maths", at(tuesday, 8), calendar = school)
        pc.add("Dentist", at(tuesday, 9))
        synced(pc, phone)
        assertEquals(2, phone.shows().size)
        runBlocking { assertTrue(phone.source.deleteCalendar(school)) }
        synced(phone, pc)
        assertEquals(listOf("Tue, 1 Dec 9:00 Dentist in Personal"), pc.shows())
        // The last one too: the account gets a new one to write to, and only one.
        runBlocking { assertTrue(phone.source.deleteCalendar("personal")) }
        repeat(3) { phone.syncNow(); pc.syncNow() }
        assertEquals(1, server.items(account, "calendars").size)
        assertEquals(1, runBlocking { phone.source.calendars() }.size)
        assertEquals(emptyList(), pc.shows())
    }

    @Test
    fun signedInAgainNothingIsTwice() {
        val pc = Device("pc")
        val phone = Device("phone", desktop = false)
        val old = pc.add("Dentist", at(tuesday, 14))
        val gone = pc.add("Gone", at(tuesday, 11))
        pc.signIn(); phone.signIn()
        synced(pc, phone)
        runBlocking { pc.backend.signOut() }
        assertEquals(SyncStatus.Off, pc.sync.sync.status)
        assertEquals(2, pc.shows().size, "what it had stays")
        phone.edit(old, at(tuesday, 14)) { it.copy(title = "Dentist, moved") }
        runBlocking { phone.source.delete(gone, at(tuesday, 11)) }
        phone.syncNow()
        pc.add("Written meanwhile", at(tuesday, 20))
        pc.signIn()
        synced(pc, phone)
        assertEquals(listOf("Tue, 1 Dec 14:00 Dentist, moved in Personal", "Tue, 1 Dec 20:00 Written meanwhile in Personal"), phone.shows())
    }

    @Test
    fun aFolderOfAnotherProgramSyncs() {
        val event = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//khal//\r\nBEGIN:VEVENT\r\nUID:khal-1\r\nDTSTAMP:20261101T000000Z\r\nSUMMARY:From khal\r\nDTSTART:20261201T080000Z\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        File(folder, "pc/work").mkdirs()
        File(folder, "pc/work/khal-1.ics").writeText(event)
        val pc = Device("pc")
        val phone = Device("phone", desktop = false)
        pc.signIn(); phone.signIn()
        synced(pc, phone)
        assertEquals(listOf("Tue, 1 Dec 9:00 From khal in work"), phone.shows())
        assertEquals(event, File(folder, "pc/work/khal-1.ics").readText(), "nobody touched it")
        // The same file on another device is the same event.
        File(folder, "third/work").mkdirs()
        File(folder, "third/work/khal-1.ics").writeText(event)
        val third = Device("third").apply { signIn() }
        synced(third, pc)
        assertEquals(1, server.items(account, "calendar_items").size)
    }

    @Test
    fun aFolderThatCannotBeReadDeletesNothing() {
        val pc = Device("pc")
        pc.add("Dentist", at(tuesday, 14))
        pc.signIn(); pc.syncNow()
        assertEquals(1, server.items(account, "calendar_items").size)
        val broken = File(folder, "pc-file").apply { writeText("not a folder") }
        val source = StoredCalendars(JavaFolder(broken), { zone }, { now }, Dispatchers.Unconfined)
        val sync = CalendarSync(source, pc.backend, MemorySyncStore(), { now }, listen = false)
        runBlocking { sync.sync.syncNow() }
        assertTrue(sync.sync.status is SyncStatus.Offline, "${sync.sync.status}")
        assertEquals(1, server.items(account, "calendar_items").size)
        assertEquals(emptyList(), runBlocking { source.events(tuesday, tuesday) })
    }

    @Test
    fun aServersIdsNeverBecomePaths() {
        val pc = Device("pc")
        pc.signIn(); pc.syncNow()
        val text = object : SyncedText {
            override fun uid(text: String) = null
            override fun changedAt(text: String) = ""
            override fun merge(base: String, local: String, remote: String) = null
        }
        val store = pc.source.store
        val collection = ItemsCollection("calendar_items", "calendar_id", "icalendar", text, store, ShelvesCollection("calendars", store, pc.backend, "Calendar")) { null }
        val key = collection.put(null, "../../evil", mapOf("calendar_id" to "../../elsewhere", "icalendar" to "x"), now, emptySet())
        assertTrue(FolderStore.isId(key))
        assertTrue(File(pc.files, "personal/$key.ics").isFile)
        assertEquals(listOf("pc"), folder.list()!!.toList())
    }

    @Test
    fun thePhonesOwnCalendarsStandBesideTheServers() = runBlocking {
        val phone = Device("phone")
        val others = MemoryCalendars(events = listOf(EventDraft("7", "personal", "On the phone", at(tuesday, 8), at(tuesday, 9))))
        var signedIn = false
        val both: CalendarSource = JoinedCalendars(others, phone.source) { signedIn }
        assertEquals(listOf("personal"), both.calendars().map { it.id })
        signedIn = true
        assertEquals(listOf("own:personal", "personal"), both.calendars().map { it.id })
        assertEquals(listOf(true, false), both.calendars().map { it.own })
        var heard = 0
        val watching = both.observe { heard++ }
        val id = both.save(EventDraft(null, "own:personal", "On the server", at(tuesday, 10), at(tuesday, 11)))!!
        assertTrue(id.startsWith("own:") && heard == 1)
        both.save(both.draft("7", at(tuesday, 8))!!.copy(title = "Still there"))
        assertEquals(listOf("7" to "Still there", id to "On the server"), both.events(tuesday, tuesday).map { it.id to it.title })
        assertEquals("own:personal", both.draft(id, at(tuesday, 10))!!.calendar)
        assertEquals(id, both.next(id, tuesday, 1).single().id)
        assertTrue(both.delete(id, at(tuesday, 10)))
        assertNull(both.draft(id, at(tuesday, 10)))
        assertEquals(null, both.saveCalendar("personal", "x", 1), "the phone's are not this app's to name")
        watching.cancel()
    }

    // -----------------------------------------------------------------------------------------
    // The app
    // -----------------------------------------------------------------------------------------

    @Test
    fun signingInAndKeepingCalendarsInTheApp() {
        val pc = Device("pc")
        pc.add("Dentist", at(tuesday, 14))
        val school = runBlocking { pc.source.saveCalendar(null, "School", 0x3367D6)!! }
        pc.add("Maths", at(tuesday, 8), calendar = school)
        pc.signIn(); pc.syncNow()

        // A phone that did not allow its own calendars to be read: the server's show all the same.
        val phone = Device("phone", desktop = false)
        val asker = object : PlatformAsker {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <A> ask(request: PlatformRequest<A>): A = when (request) {
                is PermissionRequest -> PermissionAnswer(request.permissions.associateWith { PermissionState.Denied }) as A
                else -> error("not asked for in the calendar")
            }
            override suspend fun openSettings() {}
        }
        val settings = SettingsStore.inMemory()
        settings["calendar"] = "one of the phone's"
        val time = SetClockTime(WallTime.millis(at(tuesday, 7), zone), zone)
        val platform = RecordedCalendarPlatform()
        val model = CalendarModel(
            JoinedCalendars(MemoryCalendars(emptyList()), phone.source) { phone.backend.signedIn }, asker, time, settings, platform, hasOwn = { phone.backend.signedIn },
        )
        val window = HeadlessWindow(390, 800, clock = clock) { CalendarView(model, calendarThemes(ThemeMode.Light), phone.sync) }
        fun tap(id: String) { window.click(id); window.advance(400) }
        fun type(id: String, text: String) { tap(id); window.window.textInput(text); window.advance(100) }
        try {
            window.advance(0)
            model.resume()
            window.advance(0)
            assertFalse(window.shows("Dentist"))
            assertTrue(window.find { it.key == "new-event" }.isEmpty())
            tap("access-sync")
            type("account-server", "localhost:8080")
            type("account-name", "anna")
            type("account-password", "secret-password")
            tap("sign-in")
            assertTrue(window.shows("anna on localhost:8080") || window.shows("anna on http://localhost:8080"))
            phone.syncNow()
            tap("account-back")
            assertTrue(window.shows("Dentist") && window.shows("Maths"))
            // What is new goes to the account's calendar, not to where the last one went.
            tap("new-event")
            assertEquals("own:personal", model.editor!!.draft.calendar)
            window.window.textInput("Bus")
            tap("edit-save")
            phone.syncNow(); pc.syncNow()
            assertTrue(pc.shows().any { "Bus in Personal" in it }, "${pc.shows()}")

            tap("more"); tap("menu-calendars")
            assertTrue(window.shows("anna on localhost:8080"))
            window.screenshot(File("build/calendar-own.png").apply { parentFile.mkdirs() })
            tap("name-own:$school")
            window.screenshot(File("build/calendar-naming.png"))
            tap("color-8e44ad")
            tap("calendar-save")
            tap("new-calendar")
            window.window.textInput("Family")
            tap("calendar-save")
            assertEquals(listOf("Family", "Personal", "School"), model.calendars.map { it.name }.sorted())
            phone.syncNow(); pc.syncNow()
            assertEquals(setOf("Personal" to 0x2E8B57, "School" to 0x8E44AD, "Family" to 0x3367D6), runBlocking { pc.source.calendars() }.map { it.name to it.color }.toSet())
            tap("name-own:$school")
            tap("calendar-delete")
            assertTrue(window.shows("Every event in it is deleted too, on all your"))
            tap("confirm-action")
            phone.syncNow(); pc.syncNow()
            assertTrue(pc.shows().none { "Maths" in it })
        } finally {
            window.dispose()
            model.release()
        }
    }

    @Test
    fun theAppsOwnEventsAreRemindedOf() = runBlocking {
        val pc = Device("pc")
        suspend fun event(title: String, start: Long, vararg notify: Int, allDay: Boolean = false, repeat: Repeat? = null) =
            pc.source.save(EventDraft(null, "personal", title, start, start + if (allDay) WallTime.DAY else 60, allDay, repeat = repeat, notify = notify.toList()))!!
        event("Dentist", at(tuesday, 14), 60, 0)
        event("Quiet", at(tuesday, 14))
        event("Trip", at(tuesday + 9, 0), 10080, allDay = true)
        event("Bins", at(tuesday - 7, 19), 0, repeat = Repeat(RepeatUnit.Week))
        event("Birthday", at(tuesday + 1, 0), -540, allDay = true)
        val due = CalendarReminders.between(pc.source, at(tuesday, 12), at(tuesday + 2, 12))
        assertEquals(
            listOf("Dentist" to at(tuesday, 13), "Dentist" to at(tuesday, 14), "Bins" to at(tuesday, 19), "Trip" to at(tuesday + 2, 0), "Birthday" to at(tuesday + 1, 9)).sortedBy { it.second },
            due.map { it.event.title to it.at },
        )
        assertEquals("Dentist" to at(tuesday, 14), CalendarReminders.between(pc.source, at(tuesday, 13), at(tuesday, 14)).single().let { it.event.title to it.at }, "each once")
        assertEquals(emptyList(), CalendarReminders.between(pc.source, at(tuesday, 12), at(tuesday + 2, 12), hidden = setOf("personal")))
    }

    // R9 of docs/UPDATES-ROADMAP.md: a server from before it kept calendars.
    @Test
    fun aServerWithoutCalendarsIsNamedAndGetsThemOnceItIsUpdated() {
        val pc = Device("pc")
        server.unknown += listOf("calendars", "calendar_items")
        pc.add("Dentist", at(tuesday, 14))
        val time = SetClockTime(WallTime.millis(at(tuesday, 7), zone), zone)
        val asker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }
        val model = CalendarModel(pc.source, asker, time, platform = RecordedCalendarPlatform(), hasOwn = { true })
        val window = HeadlessWindow(390, 800, clock = clock) { CalendarView(model, calendarThemes(ThemeMode.Light), pc.sync) }
        try {
            model.resume()
            window.advance(0)
            pc.signIn()
            repeat(3) { pc.syncNow() }
            window.advance(0)
            assertEquals(SyncStatus.Outdated(Outdated.Server), pc.sync.sync.status)
            assertTrue(window.shows("Your server needs an update"))
            assertEquals(listOf("Tue, 1 Dec 14:00 Dentist in Personal"), pc.shows())
            server.unknown.clear()
            pc.syncNow()
            window.advance(0)
            assertFalse(window.shows("Your server needs an update"))
            val phone = Device("phone", desktop = false)
            phone.signIn()
            synced(pc, phone)
            assertEquals(listOf("Tue, 1 Dec 14:00 Dentist in Personal"), phone.shows())
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aRoundOfRemindersTakesUpWhereTheLastOneStopped() = runBlocking {
        val pc = Device("pc")
        suspend fun event(title: String, start: Long, vararg notify: Int) = pc.source.save(EventDraft(null, "personal", title, start, start + 60, false, notify = notify.toList()))!!
        event("Bus", at(tuesday, 8), 0)
        event("Dentist", at(tuesday, 14), 60, 0)
        event("Party", at(tuesday + 6, 20), 0)
        suspend fun round(last: Long?, now: Long, hidden: Set<String> = emptySet()) =
            CalendarReminders.round(pc.source, last, now, hidden).let { round -> round.now.map { it.title } to round.next }

        assertEquals(emptyList<String>() to at(tuesday, 13), round(null, at(tuesday, 12)), "the first round is not about what was")
        assertEquals(listOf("Dentist") to at(tuesday, 14), round(at(tuesday, 12), at(tuesday, 13)))
        assertEquals(listOf("Dentist") to at(tuesday + 6, 20), round(at(tuesday, 13), at(tuesday, 14)), "each once")
        assertEquals(listOf("Dentist", "Dentist") to at(tuesday + 6, 20), round(at(tuesday - 3, 9), at(tuesday, 21)), "the computer was off for days: the morning is long over")
        assertEquals(emptyList<String>() to at(tuesday, 13), round(at(tuesday + 1, 0), at(tuesday, 12)), "the clock was set back")
        assertEquals(emptyList<String>() to null, round(at(tuesday, 12), at(tuesday, 13), hidden = setOf("personal")))
        assertEquals(setOf("personal"), CalendarReminders.hidden(SettingsStore.inMemory(mapOf("calendars" to "+work\n-personal"))))
    }
}
