package dev.kpui.examples.apps

import dev.kpui.CalendarDate
import dev.kpui.Kpui
import dev.kpui.SettingsStore
import dev.kpui.VirtualClock
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemorySyncStore
import dev.kpui.backend.MemoryVault
import dev.kpui.backend.Sync
import dev.kpui.backend.SyncStatus
import dev.kpui.backend.UrlTransport
import dev.kpui.examples.apps.calendar.CalendarSync
import dev.kpui.examples.apps.calendar.EditScope
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.Repeat
import dev.kpui.examples.apps.calendar.RepeatUnit
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The calendar against a real kpui-backend, as [NotesSyncIntegrationTest] for the notes: only
 * when `KPUI_BACKEND_URL`, `KPUI_BACKEND_USER` and `KPUI_BACKEND_PASSWORD` are set. The server
 * reads every event's iCalendar text and refuses what the standard does not allow, which the
 * server made up for [CalendarSyncTest] does not. What the test wrote is deleted at the end; an
 * account without a calendar keeps the first one, empty.
 */
class CalendarSyncIntegrationTest {
    private val url = System.getenv("KPUI_BACKEND_URL")
    private val user = System.getenv("KPUI_BACKEND_USER")
    private val password = System.getenv("KPUI_BACKEND_PASSWORD")

    init {
        // The sync's own rounds wait for this clock: they would run beside the test's on another thread.
        Kpui.uiDispatcher = VirtualClock()
    }

    @Test
    fun twoCalendarsAgreeThroughARealServer() {
        if (url.isNullOrBlank() || user.isNullOrBlank() || password.isNullOrBlank()) {
            println("CalendarSyncIntegrationTest skipped: KPUI_BACKEND_URL, _USER and _PASSWORD are not set")
            return
        }
        val run = Sync.uuid7().takeLast(8)
        val folder = createTempDirectory("kpui-calendars").toFile()
        val tuesday = CalendarDate(2026, 12, 1).epochDay
        fun at(day: Long, hour: Int) = (tuesday + day) * WallTime.DAY + hour * 60

        class App(val name: String, zone: String, desktop: Boolean) {
            val backend = Backend(SettingsStore.inMemory(), DeviceInfo("$name $run", "linux"), MemoryVault()) { UrlTransport(it, System.getenv("KPUI_BACKEND_CERTIFICATE")) }
            val source = StoredCalendars(JavaFolder(File(folder, name)), { TimeZone.getTimeZone(zone) }, io = Dispatchers.Unconfined, starting = if (desktop) CalendarSync.first else null)
            val sync = CalendarSync(source, backend, MemorySyncStore(), listen = false)

            fun syncNow() = runBlocking {
                sync.sync.syncNow()
                assertTrue(sync.sync.status is SyncStatus.Synced, "$name: ${sync.sync.status}")
            }

            fun save(draft: EventDraft, scope: EditScope = EditScope.All) = runBlocking { assertNotNull(source.save(draft, scope)) }

            /** This run's events as "day hour title" from the first of December on. */
            fun mine(): List<String> = runBlocking {
                source.events(tuesday, tuesday + 40).filter { run in it.title }
                    .map { "${it.firstDay - tuesday} ${if (it.allDay) "-" else (it.start - it.firstDay * WallTime.DAY) / 60} ${it.title.removeSuffix(" $run")}${if (it.location.isEmpty()) "" else " @ " + it.location}" }
            }
        }
        val pc = App("pc", "Europe/Vienna", desktop = true)
        val phone = App("phone", "Europe/Vienna", desktop = false)
        val away = App("away", "America/New_York", desktop = false)
        val apps = listOf(pc, phone, away)
        try {
            // Written before there was an account, in a calendar of its own as well.
            val school = runBlocking { assertNotNull(pc.source.saveCalendar(null, "School $run", 0x3367D6)) }
            val dentist = pc.save(EventDraft(null, "personal", "Dentist $run", at(0, 14), at(0, 15), notify = listOf(60)))
            val lesson = pc.save(EventDraft(null, school, "Maths $run", at(1, 8), at(1, 9), repeat = Repeat(RepeatUnit.Week)))
            pc.save(EventDraft(null, school, "Trip; with \"all\", $run", at(20, 0), at(22, 0), allDay = true, notes = "Line one\nline two: äöü 🚌 ".repeat(12)))
            for (app in apps) runBlocking { assertTrue(app.backend.signIn(url, user, password), app.backend.signInError) }
            pc.syncNow(); phone.syncNow(); away.syncNow()
            val weeks = listOf(1, 8, 15, 22, 29, 36)
            assertEquals(6 + 1 + 1, phone.mine().size, "${phone.mine()}")
            assertEquals(pc.mine(), phone.mine())
            // Six hours behind, and the all-day event on its own days all the same.
            assertEquals(weeks.map { "$it 2 Maths" }, away.mine().filter { "Maths" in it })
            assertEquals(1, away.mine().count { it.startsWith("20 - Trip") }, "${away.mine()}")

            // Two devices apart: the one moves an event while the other says where it is; one
            // changes a single lesson, the other takes out another.
            phone.save(runBlocking { phone.source.draft(dentist, at(0, 14))!! }.copy(start = at(0, 16), end = at(0, 17)))
            pc.save(runBlocking { pc.source.draft(dentist, at(0, 14))!! }.copy(location = "Main street 1"))
            phone.save(runBlocking { phone.source.draft(lesson, at(8, 8))!! }.copy(start = at(8, 10), end = at(8, 11)), EditScope.One)
            assertTrue(runBlocking { pc.source.delete(lesson, at(15, 8), EditScope.One) })
            phone.syncNow(); pc.syncNow(); phone.syncNow(); away.syncNow()
            assertEquals(pc.mine(), phone.mine())
            assertTrue("0 16 Dentist @ Main street 1" in pc.mine(), "${pc.mine()}")
            assertEquals(listOf("1 8 Maths", "8 10 Maths", "22 8 Maths", "29 8 Maths", "36 8 Maths"), pc.mine().filter { "Maths" in it })
            assertEquals(pc.mine().size, away.mine().size)

            // A calendar taken away takes its events with it, everywhere.
            assertTrue(runBlocking { phone.source.deleteCalendar(school) })
            phone.syncNow(); pc.syncNow()
            assertEquals(listOf("0 16 Dentist @ Main street 1"), pc.mine())
        } finally {
            runBlocking {
                for (event in pc.source.events(tuesday, tuesday + 40).filter { run in it.title }) pc.source.delete(event.id, event.start)
                for (calendar in pc.source.calendars().filter { run in it.name }) pc.source.deleteCalendar(calendar.id)
                if (pc.backend.signedIn) pc.sync.sync.syncNow()
                for (app in apps) { app.backend.signOut(); app.sync.release() }
            }
            folder.deleteRecursively()
        }
    }
}
