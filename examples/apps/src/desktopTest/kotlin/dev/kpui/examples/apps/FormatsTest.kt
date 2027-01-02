package dev.kpui.examples.apps

import dev.kpui.CalendarDate
import dev.kpui.PlatformRequest
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.calendar.Birthday
import dev.kpui.examples.apps.calendar.BirthdayCalendar
import dev.kpui.examples.apps.calendar.BirthdaySource
import dev.kpui.examples.apps.calendar.CalendarInfo
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarPage
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.FetchedCalendar
import dev.kpui.examples.apps.calendar.HolidayCalendar
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.RemindLater
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.SubscribedCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.launcher.HomeGrid
import dev.kpui.examples.apps.launcher.KidsState
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherFolder
import dev.kpui.examples.apps.launcher.LauncherLayout
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.WidgetSpot
import dev.kpui.examples.apps.maps.MapCamera
import dev.kpui.examples.apps.maps.MapsModel
import dev.kpui.examples.apps.maps.PlaceTag
import dev.kpui.examples.apps.maps.SampleMapServer
import dev.kpui.examples.apps.maps.SavedJourney
import dev.kpui.examples.apps.messages.ChatCapture
import dev.kpui.examples.apps.messages.MemoryChatFile
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.NoteColor
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.Shelf
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.nio.file.Files
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * What the apps saved in earlier versions still loads, and what a newer version saved is never
 * written over without a copy (UPDATES-ROADMAP.md, R5). The files in `resources/formats/` were
 * written by the version in their name and are never edited: a format that changes gets a new
 * file, and the old ones must keep loading.
 */
class FormatsTest {
    private val catalog = SampleCatalog()
    private val clock = LauncherClock { "09:41" to "Wednesday, 2 December" }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/formats/$name")) { "no fixture $name" }.readText()

    private fun model(store: MemoryStore) = LauncherModel(catalog, clock, store = store)

    private fun openAnApp(model: LauncherModel) = model.open(catalog.apps().first { it.id == "sample.maps" })

    @Test
    fun aLauncherLayoutOfVersion1StillGivesItsDock() {
        val layout = LauncherLayout.parse(fixture("launcher-v1.txt"))!!
        assertEquals(listOf("sample.phone", "sample.maps", "sample.notes"), layout.dock)
        assertEquals(null, layout.pages, "version 1 had no pages")
        assertEquals(listOf("sample.phone", "sample.maps", "sample.notes"), model(MemoryStore(fixture("launcher-v1.txt"))).dockIds)
    }

    @Test
    fun aLauncherLayoutOfVersion2LoadsEverything() {
        val text = fixture("launcher-v2.txt")
        val layout = LauncherLayout.parse(text)!!
        assertEquals(listOf("sample.phone", "sample.messages", "sample.camera"), layout.dock)
        assertEquals(listOf(listOf("sample.maps", null, "sample.notes", "folder:1"), emptyList()), layout.pages)
        assertEquals(mapOf("clock" to WidgetSpot(0, 1), "weather" to WidgetSpot(1, 0, 2, 0, 2)), layout.widgets)
        assertEquals(listOf(LauncherFolder("folder:1", "Trips and maps", listOf("sample.weather", "sample.gallery"))), layout.folders)
        assertEquals(mapOf("theme" to "dark"), layout.settings)
        assertEquals(mapOf("sample.maps" to 12, "sample.notes" to 3), layout.launches)
        assertEquals(listOf("sample.notes", "sample.maps"), layout.drawer)
        assertEquals(KidsState(true, "1234", listOf("sample.calculator", "sample.camera")), layout.kids)
        assertEquals(text.replaceFirst("2", "${LauncherLayout.VERSION}"), layout.write(), "only the version is another")
    }

    @Test
    fun aLauncherLayoutOfVersion3KnowsItsGrid() {
        val text = fixture("launcher-v3.txt")
        val layout = LauncherLayout.parse(text)!!
        assertEquals(HomeGrid.FiveBySix, layout.grid)
        assertEquals(mapOf("clock" to WidgetSpot(0, 3, cols = 5), "weather" to WidgetSpot(1, 0, 2, 3, 2)), layout.widgets, "a page is five wide")
        val model = model(MemoryStore(text))
        assertEquals(listOf(30, 30), model.pages.map { it.size })
        assertEquals(listOf("sample.maps", "sample.notes", "folder:1"), listOf(4, 9, 10).map { model.pages[0][it] })
        assertEquals(WidgetSpot(0, 3, cols = 5), model.clockSpot)
        if (LauncherLayout.VERSION == 3) assertEquals(text, layout.write(), "version 3 writes what it read")
    }

    @Test
    fun theFirstSaveOverAnOlderLayoutKeepsACopyOfIt() {
        val old = fixture("launcher-v1.txt")
        val store = MemoryStore(old)
        val model = model(store)
        assertTrue(store.kept.isEmpty(), "loading alone writes nothing")
        openAnApp(model)
        assertEquals(LauncherLayout.VERSION, LauncherLayout.versionOf(store.load()), "saved in this version")
        assertEquals(mapOf("v1" to old), store.kept)
        openAnApp(model)
        assertEquals(mapOf("v1" to old), store.kept, "once")
    }

    @Test
    fun aNewerLayoutIsKeptBeforeThisLauncherWritesOverIt() {
        val newer = "kpui-launcher 7\nshelves 3\ndock sample.maps sample.notes\n"
        val store = MemoryStore(newer)
        val model = model(store)
        assertEquals(listOf("sample.maps", "sample.notes"), model.dockIds, "read as far as this launcher understands it")
        openAnApp(model)
        assertEquals(mapOf("v7" to newer), store.kept, "the line it does not know survives in the copy")
    }

    @Test
    fun anUnreadableLayoutIsKeptAndTheCurrentOneIsNot() {
        val store = MemoryStore("kpui-launcher two\ndock sample.maps\n")
        openAnApp(model(store))
        assertEquals(listOf("unreadable"), store.kept.keys.toList())

        val current = MemoryStore(LauncherLayout(listOf("sample.maps")).write())
        openAnApp(model(current))
        assertTrue(current.kept.isEmpty(), "a layout of this version needs no copy")

        val empty = MemoryStore()
        openAnApp(model(empty))
        assertTrue(empty.kept.isEmpty(), "nor does a first start")
    }

    // Enough repeated chat lines that reading the file writes it afresh without them.
    private fun chatsFile(header: String) = MemoryChatFile().apply {
        lines += header
        repeat(500) { lines += "c\t1\tanna\t0\t\tAnna" }
    }

    @Test
    fun theCapturedChatsAreWrittenAfreshOnlyInThisVersion() {
        val current = chatsFile("kpui-chats\t1")
        assertEquals(listOf("Anna"), ChatCapture(current).chats().map { it.title })
        assertTrue(current.lines.size < 10, "this version's file is tidied")

        val newer = chatsFile("kpui-chats\t2").apply { lines += "z\tsomething\tof version 2" }
        val before = newer.lines.toList()
        assertEquals(listOf("Anna"), ChatCapture(newer).chats().map { it.title })
        assertEquals(before, newer.lines, "a newer app's file keeps every line")
    }

    // ---------------------------------------------------------------------------------------------
    // The notes, the calendar and the maps
    // ---------------------------------------------------------------------------------------------

    /** The settings of an app as `<name>-v1.txt` has them, in the text the move from the test build uses. */
    private fun settings(name: String, file: String = "$name-v1.txt"): SettingsStore =
        SettingsStore.inMemory(MoveFile.parse(fixture(file))!!.getValue(name).mapValues { it.value as String }, name)

    private fun SettingsStore.all(): Map<String, String> = keys.associateWith { get(it)!! }

    /** A copy of the folder [name] of the fixtures, since the stores write into theirs. */
    private fun folder(name: String): File {
        val copy = Files.createTempDirectory("kpui-formats").toFile()
        copies += copy
        File(checkNotNull(javaClass.getResource("/formats/$name")) { "no fixture $name" }.toURI()).copyRecursively(copy)
        return copy
    }

    private val copies = ArrayList<File>()

    @AfterTest
    fun deleteCopies() {
        copies.forEach { it.deleteRecursively() }
    }

    private val vienna = TimeZone.getTimeZone("Europe/Vienna")
    private val day = CalendarDate(2026, 12, 2).epochDay
    private val morning = WallTime.millis(day * WallTime.DAY + 9 * 60, vienna)

    // While the journey of the maps' fixture is under way.
    private val onTheTrain = java.time.Instant.parse("2026-12-22T09:00:00Z").toEpochMilli()

    private object NobodyAsked : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = error("nothing is asked here")
        override suspend fun openSettings() {}
    }

    private fun calendarOf(settings: SettingsStore) = CalendarModel(MemoryCalendars(), NobodyAsked, SetClockTime(morning, vienna), settings)

    @Test
    fun aStartWithTheSettingsOfVersion1OnlyNotesTheirVersion() {
        val starts = mapOf<String, (SettingsStore) -> Any>(
            "notes" to { NotesModel(MemoryNoteStore(), it) },
            "calendar" to { calendarOf(it) },
            "maps" to { MapsModel(SampleMapServer(), settings = it, clock = { onTheTrain }) },
        )
        for ((name, start) in starts) {
            val settings = settings(name)
            val before = settings.all()
            assertTrue(before.size >= 3, "the fixture of $name is of use")
            assertEquals(null, before[SavedFormat.KEY], "written before there was a version")
            start(settings)
            val after = settings.all()
            assertEquals("1", after[SavedFormat.KEY], name)
            val changed = (before.keys + after.keys - SavedFormat.KEY).filter { before[it] != after[it] }
            // A journey goes on with the clock, and the map with it.
            assertEquals(emptyList(), changed - setOf("journey-at", "camera"), "what a start of $name changed")
        }
    }

    @Test
    fun theNotesSettingsOfVersion1LoadEverything() {
        val settings = settings("notes")
        val model = NotesModel(MemoryNoteStore(), settings)
        model.start()
        assertEquals(setOf("shopping.md", "door-code.md"), model.pinned)
        assertEquals(mapOf("trip.md" to NoteColor.Blue, "soup.md" to NoteColor.Amber), model.colors)
        assertTrue(model.reading)
    }

    @Test
    fun aFolderOfNotesOfVersion1Loads() = runBlocking {
        val folder = folder("notes-files-v1")
        val store = FolderNoteStore(JavaFolder(folder))
        val notes = store.load(Shelf.Notes).associateBy { it.name }
        assertEquals(folder.list()!!.filter { it.endsWith(".md") }.toSet(), notes.keys)
        assertEquals(4, notes.size)
        assertEquals(1, store.load(Shelf.Trash).size)
        val picture = Regex("""\((pictures/.*)\)""").find(notes.getValue("1796000000000.md").body)!!.groupValues[1]
        assertContentEquals(byteArrayOf(1, 2, 3), store.readPicture(picture))
    }

    @Test
    fun theCalendarSettingsOfVersion1LoadEverything() = runBlocking {
        val settings = settings("calendar")
        val model = calendarOf(settings)
        assertEquals(CalendarPage.List, model.page)
        assertTrue(model.monthLarge)
        assertEquals("2", settings["calendar"])
        val work = CalendarInfo("3", "Work", 0x3367D6)
        assertEquals(listOf("5"), CalendarModel.shown(settings, listOf(work, work.copy(id = "5"))).map { it.id }, "the one switched off stays off")
        assertEquals(10, CalendarRings(settings).of("17"))
        assertEquals(0, CalendarRings(settings).of("own:0199aaaa-0000-7000-8000-000000000001"))
        assertEquals(day * WallTime.DAY + 610, RemindLater(settings).next)
        val birthdays = BirthdayCalendar(object : BirthdaySource { override suspend fun all() = emptyList<Birthday>() }, settings)
        assertTrue(birthdays.on && birthdays.reminds)
        assertEquals("Our birthdays", birthdays.calendars().single().name)
        val holidays = HolidayCalendar(settings, "AT")
        assertEquals(setOf("AT", "DE"), holidays.chosen)
        assertTrue(holidays.reminds)
    }

    @Test
    fun aFolderOfCalendarsOfVersion1Loads() = runBlocking {
        val folder = folder("calendars-v1")
        val stored = StoredCalendars(JavaFolder(folder), { vienna }, { morning }, Dispatchers.Unconfined)
        val calendars = stored.calendars()
        assertEquals(setOf("Personal" to 0x2E8B57, "Work" to 0x3367D6), calendars.map { it.name to it.color }.toSet())
        val events = stored.events(day, day + 7).associateBy { "${it.title} ${it.firstDay - day}" }
        assertEquals(setOf("Lunch; with Ann 0", "Team 0", "Team 7", "Holiday 5", "Buy milk 0"), events.keys)
        val lunch = events.getValue("Lunch; with Ann 0")
        assertEquals("Café Müller", lunch.location)
        assertEquals(day * WallTime.DAY + 750 to day * WallTime.DAY + 810, lunch.start to lunch.end)
        val draft = stored.draft(lunch.id, lunch.start)!!
        assertEquals("Two lines\nof notes", draft.notes)
        assertEquals(listOf(10, 60), draft.notify.sorted())
        assertTrue(events.getValue("Holiday 5").allDay)
        assertNotNull(events.getValue("Buy milk 0").task)

        val web = SubscribedCalendars(JavaFolder(File(folder, SubscribedCalendars.FOLDER)), { _, _ -> FetchedCalendar(null, null) }, { vienna }, { morning }, Dispatchers.Unconfined)
        val lessons = web.calendars().single()
        assertEquals("Lena's lessons" to 0xB3475E, lessons.name to lessons.color)
        assertEquals(listOf("Maths", "Maths"), web.events(day, day + 7).map { it.title })
        assertEquals("https://school.example.org/4b.ics", File(folder, SubscribedCalendars.FOLDER).walk().single { it.name == "address" }.readText().trim())
    }

    @Test
    fun theMapsSettingsOfVersion1LoadEverything() {
        val settings = settings("maps")
        val model = MapsModel(SampleMapServer(), settings = settings, clock = { onTheTrain })
        assertEquals(listOf(PlaceTag.Home, PlaceTag.Work, PlaceTag.Other), model.savedPlaces.list.map { it.tag })
        assertEquals("Swimming spot", model.savedPlaces.list.last().title)
        assertEquals(listOf("Rathausplatz 1", "Graz Hbf"), model.recents.map { it.name })
        assertEquals(2, model.savedRoutes.list.size)
        for (route in model.savedRoutes.list) {
            val read = assertNotNull(model.savedRoutes.read(route.id), "the route ${route.id}")
            assertTrue(read.route.legs.isNotEmpty())
            assertEquals("Rathausplatz 1", read.destination)
        }
        assertNotNull(SavedJourney.read(settings["journey"]!!))
        assertTrue(model.journey.active, "it goes on")
        assertEquals("https://search.example.org", model.searchServer)
        assertEquals("https://routes.example.org", model.routeServer)
        assertEquals(false, model.suggesting)

        val stayed = settings("maps").apply { remove("journey") }
        val still = MapsModel(SampleMapServer(), settings = stayed, clock = { onTheTrain }).camera
        assertEquals(MapCamera(0.5454, 0.3467, 14.5f), still, "without a journey the map is where it was")
    }

    @Test
    fun settingsOfAnotherVersionAreKeptBeforeTheyAreWrittenOver() {
        val old = settings("notes")
        val before = old.all()
        val steps = ArrayList<Int>()
        SavedFormat.open(old, 3) { from -> steps += from; old["pinned"] = "by step $from" }
        assertEquals(listOf(1, 2), steps, "a version at a time")
        assertEquals("3", old[SavedFormat.KEY])
        assertEquals("by step 2", old["pinned"])
        assertEquals(mapOf("notes" to before), MoveFile.parse(old["kept.v1"]!!), "as it was")
        SavedFormat.open(old, 3) { error("once") }

        // An app that was put back to an older version: it writes over what it does not understand.
        val newer = SettingsStore.inMemory(mapOf(SavedFormat.KEY to "7", "pinned" to "a.md", "shelves" to "3"), "notes")
        NotesModel(MemoryNoteStore(), newer)
        assertEquals("1", newer[SavedFormat.KEY])
        assertEquals("3", MoveFile.parse(newer["kept.v7"]!!)!!.getValue("notes")["shelves"])
        assertEquals("3", newer["shelves"], "nor is anything taken away")

        val unreadable = SettingsStore.inMemory(mapOf(SavedFormat.KEY to "two", "pinned" to "a.md"), "notes")
        NotesModel(MemoryNoteStore(), unreadable)
        assertTrue("kept.unreadable" in unreadable)

        val fresh = SettingsStore.inMemory(name = "notes")
        SavedFormat.open(fresh, 2) { error("nothing to change") }
        assertEquals(mapOf(SavedFormat.KEY to "2"), fresh.all())
    }
}
