package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarPage
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatTab
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockTab
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.clock.clockThemes
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.settings.Grant
import dev.kpui.examples.apps.settings.PhoneSetting
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsScreen
import dev.kpui.examples.apps.settings.SettingsView
import dev.kpui.examples.apps.settings.settingsThemes
import kotlinx.coroutines.Dispatchers
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What every app has looks the same in each: the page of an empty list ([emptyPage]), the heading
 * over a group ([groupHeading]), the button that floats ([floatingAction]) and the one that deletes
 * ([deleteButton]). The empty pages are drawn into `build/pieces/`.
 */
class PiecesTest {
    private val windows = ArrayList<HeadlessWindow>()
    private val folders = ArrayList<File>()
    private val noon = SampleDates.DEC_6_2026_NOON
    private val pictures = File("build/pieces").apply { mkdirs() }

    @AfterTest
    fun close() {
        windows.forEach { it.dispose() }
        folders.forEach { it.deleteRecursively() }
    }

    private val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A =
            if (request is PermissionRequest) PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) as A else request.fallback
        override suspend fun openSettings() {}
    }

    // What a model reads when it starts comes with the window's clock, so [start] waits for that.
    private fun open(height: Int = 800, start: () -> Unit = {}, view: () -> View): HeadlessWindow =
        HeadlessWindow(390, height, clock = VirtualClock()) { view() }.also { windows += it; start(); it.settle(); it.renderPng() }

    private fun files(): FilesModel {
        val root = kotlin.io.path.createTempDirectory("kpui-pieces").toFile().also { folders += it }
        SampleFiles.create(root, noon)
        return FilesModel(DiskFiles(root, io = Dispatchers.Unconfined))
    }

    private fun photos() = GalleryModel(asker, SampleMedia(), SampleDates(), kotlin.coroutines.EmptyCoroutineContext)

    @Test
    fun anEmptyPageHasItsSignOverItsWordsInTheMiddle() {
        val notes = NotesModel(MemoryNoteStore(emptyList()))
        val files = files().apply { openTrash() }
        val photos = photos().apply { openTrash() }
        val people = PhoneModel(asker, SampleContacts(emptyList())).apply { tab = PhoneTab.Contacts }
        val tasks = CalendarModel(MemoryCalendars(), asker, SetClockTime(noon)).apply { openPage(CalendarPage.Tasks) }
        val start = mapOf("notes" to notes::start, "files' trash" to files::start, "photos' trash" to photos::resume, "contacts" to people::resume, "tasks" to tasks::resume)
        val pages = listOf<Triple<String, String, () -> View>>(
            Triple("notes", "No notes yet.", { NotesView(notes) }),
            Triple("calculator", "No history yet.", { CalculatorView(CalculatorModel().apply { historyOpen = true }, symbols = NumberSymbols.English) }),
            Triple("alarms", "No alarms yet.", { ClockView(ClockModel(SettingsStore.inMemory(), SetClockTime(noon))) }),
            Triple("cities", "No other cities yet.", { ClockView(ClockModel(SettingsStore.inMemory(), SetClockTime(noon)).apply { tab = ClockTab.World }) }),
            Triple("files' trash", "The trash is empty.", { FilesView(files) }),
            Triple("photos' trash", "The trash is empty.", { GalleryView(photos) }),
            Triple("contacts", "No contacts yet.", { PhoneView(people) }),
            Triple("tasks", "No tasks yet.", { CalendarView(tasks) }),
        )
        for ((name, words, view) in pages) {
            val window = open(start = { start[name]?.invoke() }, view = view)
            window.screenshot(File(pictures, "${name.replace("' ", "-")}.png"))
            val at = assertNotNull(window.find { it.text == words && it.isVisible }.firstOrNull(), "$name: $words").bounds
            assertEquals(195f, at.center.x, 1f, "$name: in the middle")
            // The sign is drawn 12 px above the words, 48 px high.
            val image = ImageIO.read(ByteArrayInputStream(window.renderPng()))
            val page = image.getRGB(60, (at.y - 36f).toInt())
            val drawn = (171..219).sumOf { x -> ((at.y - 60f).toInt()..(at.y - 12f).toInt()).count { y -> image.getRGB(x, y) != page } }
            assertTrue(drawn > 60, "$name: a sign over the words, $drawn pixels of it")
        }
    }

    @Test
    fun headingsOverGroupsStandAtOneDistanceFromTheEdge() {
        val calls = PhoneModel(asker).apply { tab = PhoneTab.Recents }
        val calendar = CalendarModel(MemoryCalendars.sample(noon / SampleDates.DAY), asker, SetClockTime(noon)).apply { openPage(CalendarPage.List) }
        val chat = ChatModel().apply { show(ChatTab.You) }
        val photos = photos()
        val settings = SettingsModel(SamplePhoneSettings(), asker, SettingsModel.memoryStores())
        val notes = NotesModel()
        val files = files()
        val start = mapOf(
            "notes" to notes::start, "files" to files::start, "calls" to calls::resume, "calendar" to calendar::resume, "photos" to photos::resume,
            "settings" to settings::resume,
        )
        val pages = listOf<Triple<String, (String) -> Boolean, () -> View>>(
            Triple("notes", { it == "Pinned" }, { NotesView(notes) }),
            Triple("files", { it == "Categories" }, { FilesView(files) }),
            Triple("calls", { it == "Today" }, { PhoneView(calls) }),
            Triple("calendar", { it.startsWith("Today · ") }, { CalendarView(calendar) }),
            Triple("photos", { it == photos.dayLabel(photos.dates.day(photos.media.first().taken)) }, { GalleryView(photos) }),
            Triple("chat", { it == "Safety" }, { ChatView(chat) }),
            Triple("settings", { it == "Default apps" }, { SettingsView(settings) }),
        )
        for ((name, isHeading, view) in pages) {
            val window = open(height = 3000, start = { start[name]?.invoke() }, view = view)
            val heading = assertNotNull(window.window.semantics().nodes.firstOrNull { it.role == Role.Heading && isHeading(it.label) }, "$name: a heading for a screen reader")
            assertEquals(24f, heading.bounds.x, 0.5f, "$name: ${heading.label}")
        }
    }

    @Test
    fun theButtonOfANoteIsWhereThatOfTheListIs() {
        val model = NotesModel()
        val window = open(start = model::start) { NotesView(model) }
        val inList = window.boundsOf("list.new")
        model.open(model.notes.first { it.name == "trip.md" })
        window.advance(600)
        window.renderPng()
        val inNote = window.boundsOf("note.insert")
        assertEquals(60f to 60f, inList.width to inList.height)
        assertEquals(inList.width to inList.height, inNote.width to inNote.height)
        assertEquals(inList.right, inNote.right, "as far from the side")
    }

    /** How many pixels of [color] are inside the element with [key]. */
    private fun HeadlessWindow.inkOf(key: String, color: Color): Int {
        val at = boundsOf(key)
        val image = ImageIO.read(ByteArrayInputStream(renderPng()))
        return (at.x.toInt() until at.right.toInt()).sumOf { x -> (at.y.toInt() until at.bottom.toInt()).count { y -> image.getRGB(x, y) == color.argb } }
    }

    @Test
    fun whatDeletesIsRedAndWhatSavesIsAtTheTop() {
        val clock = ClockModel(SettingsStore.inMemory(), SetClockTime(noon)).apply { requestAlarm(6, 0, skipUi = true) }
        val alarm = open(height = 1000) { ClockView(clock, clockThemes(ThemeMode.Light)) }
        alarm.clickText("6:00")
        alarm.advance(600)
        val danger = kpuiThemes(ThemeMode.Light).current.palette.danger
        assertTrue(alarm.inkOf("edit-delete", danger) > 10, "Delete alarm")

        val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.DoNotDisturb))
        val model = SettingsModel(phone, asker, SettingsModel.memoryStores())
        val window = open(height = 1400, start = model::resume) { SettingsView(model, settingsThemes(ThemeMode.Light)) }
        model.nav.push(SettingsScreen.Page(PhoneSetting.DoNotDisturb))
        model.openSchedule(SamplePhoneSettings.sampleSchedules.first())
        window.advance(600)
        window.settle()
        val save = window.boundsOf("schedule-save")
        assertTrue(save.bottom <= HEADER && save.right > 370f, "Save is at the top right: $save")
        assertTrue(window.shows("Save"))
        assertTrue(window.boundsOf("schedule-remove").y > 600f, "and what removes it at the end of the page")
        assertTrue(window.inkOf("schedule-remove", danger) > 10, "Remove schedule")
    }
}
