package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FileKind
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesScreen
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesScreen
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
import dev.kpui.examples.apps.settings.ToneKind
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Settings, Notes, Contacts and Files on a tablet: the list and what is opened from it side by side. */
class SideBySideTest {
    private var host: HeadlessWindow? = null
    private var folder: File? = null

    private val tablet = listOf(1280 to 800, 800 to 1280)
    // Upright, and one as wide as a tablet but held sideways.
    private val phone = listOf(390 to 800, 900 to 400)

    private fun open(size: Pair<Int, Int>, start: () -> Unit, view: () -> View): HeadlessWindow {
        host?.dispose()
        return HeadlessWindow(size.first, size.second, clock = VirtualClock(), root = view).also {
            host = it
            start()
            it.settle()
        }
    }

    private fun HeadlessWindow.settle() {
        advance(0)
        advance(400)
        renderFrame()
    }

    private fun HeadlessWindow.press(key: String) {
        click(key)
        settle()
    }

    private fun HeadlessWindow.back() {
        window.keyDown(Keys.Escape)
        settle()
    }

    private fun HeadlessWindow.has(key: String) = find { it.key == key && it.isVisible }.isNotEmpty()

    @AfterTest
    fun reset() {
        host?.dispose()
        folder?.deleteRecursively()
    }

    private fun settings(phone: SamplePhoneSettings = SamplePhoneSettings()) =
        SettingsModel(phone, Allowing, { SettingsStore.inMemory() })

    @Test
    fun aSettingOpensBesideTheList() {
        for (size in tablet) {
            val model = settings()
            val window = open(size, model::resume) { SettingsView(model) }
            assertTrue(window.shows("Choose a setting."))
            window.press("setting-Volume")
            assertEquals(listOf(SettingsScreen.List, SettingsScreen.Page(PhoneSetting.Volume)), model.nav.stack)
            assertTrue(window.has("setting-Wifi"), "the list is still there")
            assertFalse(window.has("back"), "nothing to go back to")
            assertFalse(window.shows("Choose a setting."))

            // What is opened from a page has a way back to it; another setting takes the place of both.
            model.openTones(ToneKind.Ringtone)
            window.settle()
            assertTrue(window.has("back"))
            window.press("setting-Wifi")
            assertEquals(listOf(SettingsScreen.List, SettingsScreen.Page(PhoneSetting.Wifi)), model.nav.stack)
            window.back()
            assertTrue(window.shows("Choose a setting."))
        }
        for (size in phone) {
            val model = settings()
            val window = open(size, model::resume) { SettingsView(model) }
            assertFalse(window.shows("Choose a setting."))
            window.press("setting-Wifi")
            assertTrue(window.has("back"))
            assertFalse(window.has("setting-Wifi"))
        }
    }

    @Test
    fun aChangedScheduleAsksBeforeAnotherSettingTakesItsPlace() {
        val model = settings(SamplePhoneSettings(granted = mutableSetOf(Grant.DoNotDisturb)))
        val window = open(1280 to 1600, model::resume) { SettingsView(model) }
        window.press("setting-DoNotDisturb")
        window.press("schedule-rule-1")
        window.press("schedule-quiet-Alarms")
        window.press("setting-Wifi")
        assertTrue(window.shows("Discard your changes?"))
        window.clickText("Keep editing")
        window.settle()
        assertEquals(SettingsScreen.Schedule("rule-1"), model.nav.top)
        assertTrue(model.draftChanged)
        window.press("setting-Wifi")
        window.press("confirm-action")
        assertEquals(listOf(SettingsScreen.List, SettingsScreen.Page(PhoneSetting.Wifi)), model.nav.stack)
        assertNull(model.draft)
    }

    private fun notes() = NotesModel(io = Dispatchers.Unconfined)

    @Test
    fun aNoteOpensBesideTheListAndIsKeptWhenAnotherIsChosen() {
        for (size in tablet) {
            val model = notes()
            val window = open(size, model::start) { NotesView(model) }
            assertTrue(window.shows("Choose a note, or write a new one."))
            window.press("note-shopping.md")
            assertTrue(window.has("note-door-code.md"), "the list is still there")
            assertFalse(window.has("note-back"), "nothing to go back to")

            // Its card again changes nothing, so what is being written stays.
            val draft = model.draft!!
            draft.editTitle("Market")
            window.press("note-shopping.md")
            assertTrue(model.draft === draft)
            // Another note saves it and takes its place.
            window.press("note-door-code.md")
            assertEquals(listOf(NotesScreen.List, NotesScreen.Open("door-code.md")), model.nav.stack)
            assertTrue(model.notes.first { it.name == "shopping.md" }.text.startsWith("# Market"))

            window.press("open-trash")
            assertEquals(listOf<NotesScreen>(NotesScreen.List, NotesScreen.Trash), model.nav.stack)
            window.press("new-note")
            assertTrue(model.nav.top is NotesScreen.Open)
            window.back()
            assertTrue(window.shows("Choose a note, or write a new one."))
        }
        val model = notes()
        val window = open(phone[0], model::start) { NotesView(model) }
        window.press("note-shopping.md")
        assertTrue(window.has("note-back"))
        assertFalse(window.has("note-door-code.md"))
    }

    @Test
    fun slidesHaveTheWholeTablet() {
        val model = notes()
        val window = open(tablet[0], model::start) { NotesView(model) }
        window.press("note-shopping.md")
        model.present()
        window.settle()
        assertTrue(model.nav.top is NotesScreen.Present)
        assertFalse(window.has("note-shopping.md"))
        window.back()
        assertTrue(window.has("note-shopping.md"))
    }

    @Test
    fun aContactOpensBesideTheContacts() {
        for (size in tablet) {
            val model = PhoneModel(Allowing, settings = SettingsStore.inMemory())
            val window = open(size, model::resume) { PhoneView(model) }
            val tab = window.boundsOf("tab-contacts")
            window.press("tab-contacts")
            assertTrue(window.shows("Choose a contact."))
            assertEquals(tab, window.boundsOf("tab-contacts"), "the bar stays where it is")
            window.press("contact-6")
            assertEquals("Ben Hoffmann", model.openContact?.name)
            assertTrue(window.boundsOf("contact-search").right >= 340f, "as wide as a phone, so that no number is cut off")
            assertTrue(window.has("contact-7"), "the list is still there")
            assertFalse(window.has("contact-back"), "nothing to go back to")
            window.press("contact-7")
            assertEquals("Clara Fischer", model.openContact?.name)
            window.back()
            assertNull(model.openContact)
            assertEquals(PhoneTab.Contacts, model.tab)
            assertTrue(window.shows("Choose a contact."))
        }
        val model = PhoneModel(Allowing, settings = SettingsStore.inMemory(), contactsOnly = true)
        val window = open(phone[0], model::resume) { PhoneView(model) }
        window.press("contact-6")
        assertTrue(window.has("contact-back"))
        assertFalse(window.has("contact-7"))
    }

    private fun files(): FilesModel {
        val root = createTempDirectory("side").toFile().also { folder?.deleteRecursively(); folder = it }
        SampleFiles.create(root, SampleDates.DEC_6_2026_NOON)
        return FilesModel(DiskFiles(root, "Internal storage", io = Dispatchers.Unconfined))
    }

    @Test
    fun thePlacesStayBesideTheFiles() {
        for (size in tablet) {
            val model = files()
            val window = open(size, model::start) { FilesView(model) }
            // It starts with the recent files, and a search for all of them.
            assertTrue(window.has("row-Download/train-tickets.pdf"))
            window.press("file-search")
            window.window.textInput("garden")
            window.settle()
            assertTrue(window.has("row-Documents/Notes/garden.md"))
            assertFalse(window.has("row-Download/train-tickets.pdf"))

            window.press("category-Image")
            assertEquals("", model.query)
            window.press("downloads")
            assertEquals(FilesScreen.Folder("Download"), model.nav.top)
            assertFalse(FilesScreen.Category(FileKind.Image) in model.nav.stack, "it takes the place of the pictures")
            assertTrue(window.has("list-back"), "up, into the storage")
            window.press("open-trash")
            assertEquals(listOf(FilesScreen.Home, FilesScreen.Trash), model.nav.stack)
            assertFalse(window.has("trash-back"))
            window.press("place-recent")
            assertEquals(listOf<FilesScreen>(FilesScreen.Home), model.nav.stack)
        }
        for (size in phone) {
            val model = files()
            val window = open(size, model::start) { FilesView(model) }
            assertFalse(window.has("place-recent"))
        }
    }

    @Test
    fun filesOfTheStartCanBeSelectedAndMovedToAPlace() {
        val model = files()
        val window = open(tablet[0], model::start) { FilesView(model) }
        model.toggle("Download/train-tickets.pdf")
        window.settle()
        assertTrue(window.shows("1 selected"))
        model.takeSelection(move = true)
        window.press("storage")
        window.press("paste")
        assertTrue(File(folder, "train-tickets.pdf").exists())
        assertFalse(File(folder, "Download/train-tickets.pdf").exists())
    }

    private object Allowing : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A = when (request) {
            is PermissionRequest -> PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) as A
            else -> request.fallback
        }

        override suspend fun openSettings() {}
    }
}
