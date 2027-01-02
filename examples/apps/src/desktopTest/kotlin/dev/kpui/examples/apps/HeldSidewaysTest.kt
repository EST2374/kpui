package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockTab
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.RecordedClockPlatform
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.phone.CallModel
import dev.kpui.examples.apps.phone.CallParty
import dev.kpui.examples.apps.phone.CallPhase
import dev.kpui.examples.apps.phone.CallView
import dev.kpui.examples.apps.phone.PhoneContract
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.SampleCallControl
import kotlinx.coroutines.Dispatchers
import java.nio.file.Files
import java.util.TimeZone
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The apps on a phone held sideways, 780 by 360 logical pixels as the S24's screen: the status
 * bar is above, the camera at the left and the system's three buttons at the right, and a
 * keyboard takes more than half of the rest. What an app is used with has to be on the page.
 */
class HeldSidewaysTest {
    private var host: HeadlessWindow? = null
    private val page = Rect(32f, 28f, 780f - 32f - 48f, 360f - 28f)

    private object Granting : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A =
            if (request is PermissionRequest) PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) as A else request.fallback

        override suspend fun openSettings() {}
    }

    private fun open(view: () -> View): HeadlessWindow {
        keyboard(0f)
        return HeadlessWindow(780, 360, clock = VirtualClock(), root = view).also {
            host = it
            it.settle()
        }
    }

    private fun keyboard(height: Float) {
        SystemAppearance.safeArea = Edges(28f, 48f, height, 32f)
        SystemAppearance.keyboardHeight = height
    }

    private fun HeadlessWindow.settle() {
        advance(400)
        renderPng()
    }

    private fun HeadlessWindow.press(key: String) {
        click(key)
        settle()
    }

    /** That all of what has the id [key] can be seen and pressed, and answers where it is. */
    private fun HeadlessWindow.whole(key: String, bottom: Float = page.bottom): Rect {
        val found = find { it.key == key }.firstOrNull { it.isVisible } ?: error("$key is not shown")
        val b = found.bounds
        assertEquals(b.width * b.height, found.visibleBounds.width * found.visibleBounds.height, 1f, "$key is cut off")
        assertTrue(b.left >= page.left - 0.5f && b.right <= page.right + 0.5f && b.top >= page.top - 0.5f && b.bottom <= bottom + 0.5f, "$key at $b is on the page")
        return b
    }

    private fun apart(rects: List<Rect>) {
        for (i in rects.indices) for (j in 0 until i) {
            val a = rects[i]
            val b = rects[j]
            val over = a.left < b.right - 0.5f && b.left < a.right - 0.5f && a.top < b.bottom - 0.5f && b.top < a.bottom - 0.5f
            assertFalse(over, "$a and $b lie on each other")
        }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        SystemAppearance.safeArea = Edges.Zero
        SystemAppearance.keyboardHeight = 0f
    }

    @Test
    fun theDialPadHasItsKeysAndItsCallButtonOnThePage() {
        val model = PhoneModel(Granting, SampleContacts())
        val window = open { PhoneView(model) }
        model.resume()
        window.settle()
        for (key in "30") window.press("dial.key.$key")
        val keys = PhoneContract.keys.map { window.whole(it.slot.id) }
        apart(keys + window.whole("dial.call") + window.whole("dial.backspace") + window.whole("tab-keypad"))
        assertTrue(keys.all { it.height >= 40f })
        assertTrue(window.shows("30"))
    }

    @Test
    fun theLettersBesideTheContactsStayOffTheTitle() {
        val model = PhoneModel(Granting, SampleContacts()).also { it.tab = PhoneTab.Contacts }
        val window = open { PhoneView(model) }
        model.resume()
        window.settle()
        window.press("contact-search")
        keyboard(216f)
        window.settle()
        assertTrue(window.find { it.key == "letter-bar" && it.isVisible }.isEmpty())
        window.window.textInput("Anna")
        window.settle()
        window.whole("contact-1", bottom = page.bottom - 216f)
    }

    @Test
    fun theLineOfANoteThatIsWrittenShowsAboveTheKeyboard() {
        val model = NotesModel(MemoryNoteStore(), dates = SampleDates())
        val window = open { NotesView(model) }
        model.start()
        model.create()
        window.settle()
        keyboard(216f)
        window.settle()
        window.window.textInput("Milk\nBread and butter")
        window.settle()
        window.press("note.checklist")
        val draft = model.draft!!
        val item = window.find { it.key == "remove-${draft.focused}" && it.isVisible }.single()
        val bar = window.boundsOf("note.checklist")
        assertTrue(item.bounds.top >= page.top && item.bounds.bottom <= bar.top + 0.5f, "the item at ${item.bounds} between the status bar and $bar")
        assertTrue(window.find { it.key == "note.back" && it.isVisible }.isEmpty(), "the bar over it makes room")
        keyboard(0f)
        window.settle()
        window.whole("note.back")
        model.release()
    }

    @Test
    fun aCallIsAnsweredAndEnded() {
        val model = CallModel(SampleDates())
        val control = SampleCallControl()
        val window = open { CallView(model) }
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Ringing)
        window.settle()
        apart(listOf(window.whole("call.accept"), window.whole("call.decline")))
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Active, canAdd = true)
        window.settle()
        apart(listOf("call.mute", "call.keypad", "call.audio", "call.add", "call.hold", "call.end").map { window.whole(it) })
        // A second call on hold: its row, and what swaps and joins the two.
        val other = CallParty(SampleCallControl(), "0660 7654321", "Ben Huber", CallPhase.Holding)
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Active, others = listOf(other), canMerge = true)
        window.settle()
        apart(listOf("call.mute", "call.keypad", "call.audio", "call.merge", "call.swap", "call.end", "call-other-0").map { window.whole(it) })
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Active, canAdd = true)
        window.settle()
        window.press("call.keypad")
        apart(PhoneContract.tones.map { window.whole(it.slot.id) } + window.whole("call.keypad-close") + window.whole("call.end"))
        window.press("call.keypad-close")
        window.whole("call.mute")
    }

    @Test
    fun theClocksPagesAreSwitchedAtTheSide() {
        val time = SetClockTime(SampleDates.DEC_6_2026_NOON, TimeZone.getTimeZone("UTC"))
        val model = ClockModel(SettingsStore.inMemory(), time, RecordedClockPlatform(), RecordedNotifications())
        val window = open { ClockView(model) }
        val tabs = listOf("tab-alarms", "tab-world", "tab-stopwatch", "tab-timer").map { window.whole(it) }
        apart(tabs)
        // In a rail beside the page, 80 pixels wide from where the camera ends.
        assertTrue(tabs.all { it.left >= page.left && it.right <= page.left + 80f }, "$tabs")
        assertTrue(window.find { it.key == "navigation-menu" }.isEmpty(), "there is no height for a menu button")
        window.press("tab-stopwatch")
        assertTrue(model.tab == ClockTab.Stopwatch)
        model.release()
    }

    @Test
    fun theTimerIsTypedStartedAndStopped() {
        val time = SetClockTime(SampleDates.DEC_6_2026_NOON, TimeZone.getTimeZone("UTC"))
        val model = ClockModel(SettingsStore.inMemory(), time, RecordedClockPlatform(), RecordedNotifications()).also { it.tab = ClockTab.Timer }
        val window = open { ClockView(model) }
        val keys = (listOf("00", "⌫") + (0..9)).map { window.whole("timer-key-$it") }
        assertTrue(keys.all { it.height >= 36f }, "$keys")
        apart(keys + window.whole("timer-start") + window.whole("tab-timer"))
        window.press("timer-key-9")
        window.press("timer-start")
        assertTrue(window.shows("0:09"))
        apart(listOf("timer-cancel", "timer-toggle", "tab-timer").map { window.whole(it) })
        time.millis += 10_000L
        model.fire()
        window.settle()
        assertTrue(window.shows("Time's up"))
        apart(listOf(window.whole("ring-more"), window.whole("ring-dismiss")))
        window.press("ring-dismiss")

        model.requestAlarm(12, 5, label = "Bus", skipUi = true)
        time.millis = SampleDates.DEC_6_2026_NOON + 5 * 60_000L
        model.fire()
        window.settle()
        assertTrue(window.find { it.text == "12:05" }.single().visibleBounds.top >= page.top)
        apart(listOf(window.whole("ring-snooze"), window.whole("ring-dismiss")))
        window.press("ring-dismiss")
        model.release()
    }

    @Test
    fun theConverterAndTheBasesAreBesideTheCalculatorsKeys() {
        val window = open { CalculatorView(CalculatorModel(), symbols = NumberSymbols.English) }
        window.press("tools.converter")
        window.press("keypad.digit.7")
        val keys = listOf("keypad.digit.7", "keypad.clear", "keypad.equals")
        apart((keys + listOf("cat-Length", "cat-Data", "convert.from", "convert.swap", "convert.to", "tools.backspace")).map { window.whole(it) })
        window.press("tools.programmer")
        window.press("keypad.digit.7")
        apart((keys + listOf("programmer.hex", "programmer.dec", "programmer.oct", "programmer.bin", "keypad.hex.f")).map { window.whole(it) })
    }

    @Test
    fun noPhotoLiesUnderTheButtons() {
        val model = GalleryModel(Granting, SampleMedia(), SampleDates(), EmptyCoroutineContext)
        val window = open { GalleryView(model) }
        model.resume()
        window.settle()
        val cells = window.find { it.key.toString().startsWith("media-") && it.isVisible }
        assertTrue(cells.size > 6)
        for (cell in cells) assertTrue(cell.bounds.right <= page.right + 0.5f, "$cell")
        window.press("tab-albums")
        for (album in window.find { it.key.toString().startsWith("album-") && it.isVisible }) assertTrue(album.bounds.right <= page.right + 0.5f, "$album")
    }

    @Test
    fun theDrawersNextPageDoesNotShowBehindTheButtons() {
        val window = open { LauncherView(LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Friday, 18 December" })) }
        window.press("home.apps")
        assertTrue(window.shows("Browser"))
        val beside = window.find { it.text != null && it.isVisible && it.visibleBounds.right > page.right + 1f }
        assertEquals(emptyList(), beside)
    }

    @Test
    fun aSearchShowsWhatItFindsAboveTheKeyboard() {
        val root = Files.createTempDirectory("kpui-sideways").toFile()
        try {
            SampleFiles.create(root, SampleDates.DEC_6_2026_NOON)
            val model = FilesModel(DiskFiles(root, io = Dispatchers.Unconfined), SettingsStore.inMemory(), SampleDates())
            val window = open { FilesView(model) }
            model.start()
            window.settle()
            assertTrue(window.shows("Files"))
            window.press("file-search")
            keyboard(216f)
            window.settle()
            window.window.textInput("rechnung")
            window.settle()
            val hit = window.find { it.text == "Rechnung_2026-11.pdf" }.single()
            assertTrue(hit.isVisible && hit.visibleBounds.bottom <= page.bottom - 216f, "$hit")
            // The title comes back with the room.
            keyboard(0f)
            window.settle()
            assertTrue(window.find { it.text == "Files" }.single().isVisible)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun theFeedbackFormStaysOpenAndShowsWhatIsWritten() {
        val root = Files.createTempDirectory("kpui-sideways").toFile()
        try {
            val model = FilesModel(DiskFiles(root, io = Dispatchers.Unconfined), SettingsStore.inMemory(), SampleDates())
            val window = open { FilesView(model) }
            model.start()
            window.settle()
            window.press("feedback")
            window.press("feedback-text")
            keyboard(216f)
            window.settle()
            window.window.textInput("The list jumps")
            window.settle()
            assertTrue(window.find { it.text == "The list jumps" }.single().isVisible)
        } finally {
            root.deleteRecursively()
        }
    }
}
