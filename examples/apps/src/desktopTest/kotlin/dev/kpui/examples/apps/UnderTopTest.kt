package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.files.filesThemes
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.SampleNotes
import dev.kpui.examples.apps.notes.notesThemes
import kotlinx.coroutines.Dispatchers
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The apps' tops (docs/LOOK.md, "The top is the page's"): no bar of its own colour; what a page
 * shows runs on under its title and the phone's status bar, behind a shade of the page's colour.
 * Each app is opened on a phone with a status bar, scrolled, and drawn into
 * `build/under-top/`, light and dark.
 */
class UnderTopTest {
    private val windows = ArrayList<HeadlessWindow>()
    private val directory = File("build/under-top").apply { mkdirs() }

    @BeforeTest
    fun statusBar() {
        SystemAppearance.safeArea = Edges(STATUS_BAR, 0f, 0f, 0f)
    }

    @AfterTest
    fun reset() {
        windows.forEach { it.dispose() }
        SystemAppearance.safeArea = Edges.Zero
    }

    private fun open(view: () -> View): HeadlessWindow =
        HeadlessWindow(390, 800, scale = 2f, clock = VirtualClock()) { view() }.also { windows += it; it.advance(0); it.renderPng() }

    /**
     * Checks [window]'s top: [title] on the bar below the status bar, and [first], what the page
     * shows first, below the bar, [bar] high, at rest. Then scrolls the page by [by], so that
     * what it shows runs under the bar, draws it as [name], and checks that the status bar's strip
     * is still nearly the [page]'s colour, so that the clock and the signs can be read on it.
     */
    private fun checkTop(window: HeadlessWindow, name: String, title: String, page: Color, bar: Float, first: Any? = null, by: Float = 240f) {
        val heading = window.find { it.text == title && it.isVisible }.minByOrNull { it.bounds.y }
        assertTrue(heading != null && heading.bounds.y >= STATUS_BAR && heading.bounds.bottom <= STATUS_BAR + bar, "$name: \"$title\" is on the bar: ${heading?.bounds}")
        if (first != null) {
            val at = window.boundsOf(first)
            assertTrue(at.y >= STATUS_BAR + bar - 0.5f, "$name: $first lies below the bar at rest: ${at.y}")
        }
        window.window.scroll(195f, 600f, 0f, by)
        window.advance(400)
        val png = window.renderPng()
        File(directory, "$name.png").writeBytes(png)
        if (first != null) {
            val at = window.find { it.key == first }.firstOrNull()?.bounds
            assertTrue(at == null || at.y < STATUS_BAR + bar, "$name: $first went up under the bar: $at")
        }
        val image = ImageIO.read(ByteArrayInputStream(png))
        val scale = image.width / 390f
        for (x in listOf(30f, 195f, 360f)) {
            val argb = image.getRGB((x * scale).toInt(), (STATUS_BAR / 2 * scale).toInt())
            for (shift in listOf(16, 8, 0)) {
                val got = (argb shr shift) and 0xFF
                val want = (page.argb shr shift) and 0xFF
                assertTrue(abs(got - want) <= 24, "$name: the status bar's strip at x $x is the page's colour, ${argb.toUInt().toString(16)} for ${page.argb.toUInt().toString(16)}")
            }
        }
    }

    @Test
    fun theNotesRunUnderTheTitleAndTheSearch() {
        for (mode in ThemeMode.entries.filter { it != ThemeMode.System }) {
            val model = NotesModel(MemoryNoteStore(SampleNotes.notes, SampleNotes.trash), SettingsStore.inMemory(mapOf("pinned" to SampleNotes.pinned)), SampleDates(), object : dev.kpui.examples.apps.notes.NotesPlatform {}, Dispatchers.Unconfined)
            val window = open { NotesView(model, notesThemes(mode)) }
            model.start()
            window.advance(0)
            window.renderPng()
            val list = window.find { (it.key as? String)?.startsWith("note-") == true && it.key != "note-search" }.minBy { it.bounds.y }
            checkTop(window, "notes-${mode.name.lowercase()}", "Notes", notesThemes(mode).current.palette.window, 112f, first = list.key)
            // What is scrolled under the bar does not take its taps.
            window.click("open-trash")
            window.advance(400)
            assertTrue(window.shows("The trash is empty.") || window.shows("Empty"), "the bar's button still opens the trash")
        }
    }

    @Test
    fun theFilesRunUnderTheTitleAndTheSearch() {
        val now = SampleDates.DEC_6_2026_NOON
        for (mode in ThemeMode.entries.filter { it != ThemeMode.System }) {
            val root = kotlin.io.path.createTempDirectory("kpui-files").toFile()
            try {
                SampleFiles.create(root, now)
                val model = FilesModel(DiskFiles(root, io = Dispatchers.Unconfined)).also { it.start() }
                val window = open { FilesView(model, filesThemes(mode)) }
                window.settle()
                window.renderPng()
                checkTop(window, "files-${mode.name.lowercase()}", "Files", filesThemes(mode).current.palette.window, 112f, first = "recent-all")
            } finally {
                root.deleteRecursively()
            }
        }
    }

    private companion object {
        // The Galaxy S24's status bar, in logical pixels.
        const val STATUS_BAR = 36f
    }
}
