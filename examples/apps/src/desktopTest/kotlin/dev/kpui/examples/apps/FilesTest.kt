package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FileItem
import dev.kpui.examples.apps.files.FileKind
import dev.kpui.examples.apps.files.FileSort
import dev.kpui.examples.apps.files.FileSource
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesPlace
import dev.kpui.examples.apps.files.FilesPlatform
import dev.kpui.examples.apps.files.startsWhenOpened
import dev.kpui.examples.apps.files.FilesScreen
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.files.Space
import dev.kpui.examples.apps.files.filesThemes
import dev.kpui.examples.apps.files.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W4 of APPS-ROADMAP.md: the files. */
class FilesTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val root: File = Files.createTempDirectory("kpui-files").toFile()

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        root.deleteRecursively()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    @Test
    fun aMadeUpStorageOpensNothingInAnotherProgram() {
        // The desktop's demo storage: names and sizes, and a real opener that would be handed an
        // empty "apk" (which a desktop then tried to start as a Java program).
        SampleFiles.create(root, now)
        val opened = ArrayList<String>()
        val model = FilesModel(DiskFiles(root, io = Dispatchers.Unconfined, madeUp = true), SettingsStore.inMemory(), SampleDates(), object : FilesPlatform {
            override fun open(item: FileItem): Boolean { opened += item.path; return true }
        })
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { FilesView(model, filesThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.advance(0)
        window.renderFrame()
        model.goTo("Download")
        window.go()
        window.click("row-Download/kpui-gallery.apk")
        window.click("row-Download/train-tickets.pdf")
        window.renderFrame()
        assertEquals(emptyList<String>(), opened, "no program is asked")
        assertTrue(window.shows("A made-up file, with nothing in it to open"), "and the app says why")
        // Folders are the app's own and open as ever.
        model.goTo("Documents")
        window.go()
        window.click("row-Documents/Notes")
        window.go()
        assertTrue(window.shows("garden.md"))
    }

    @Test
    fun whatADesktopWouldStartIsNotHandedToIt() {
        root.mkdirs()
        fun file(name: String, program: Boolean = false) = File(root, name).also {
            it.writeText("x")
            it.setExecutable(program)
        }
        for (name in listOf("kpui-gallery.apk", "tool.jar", "install.sh", "Setup.EXE", "app.AppImage", "launcher.desktop")) {
            assertTrue(startsWhenOpened(file(name)), name)
        }
        for (name in listOf("photo.jpg", "report.pdf", "notes.md", "archive.zip", "song.mp3", "README")) {
            assertFalse(startsWhenOpened(file(name)), name)
        }
        if (!System.getProperty("os.name").startsWith("Windows")) {
            assertTrue(startsWhenOpened(file("backup", program = true)), "a program without an ending")
            // A photo on a disk that marks every file as a program is still a photo.
            assertFalse(startsWhenOpened(file("marked.jpg", program = true)))
        }
        assertFalse(startsWhenOpened(root), "a folder is opened, not started")
    }

    private val now = SampleDates.DEC_6_2026_NOON

    private fun open(
        platform: FilesPlatform = object : FilesPlatform {},
        settings: SettingsStore = SettingsStore.inMemory(),
    ): Pair<HeadlessWindow, FilesModel> {
        SampleFiles.create(root, now)
        val model = FilesModel(DiskFiles(root, io = Dispatchers.Unconfined), settings, SampleDates(), platform)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { FilesView(model, filesThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.advance(0)
        window.renderFrame()
        return window to model
    }

    /** What a browser gives a page: files to look at, and no word on the disk's room or a folder's time. */
    @Test
    fun filesToLookAtOnlyOfferNoChange() {
        SampleFiles.create(root, now)
        var opened = 0
        val disk = DiskFiles(root, "Papers", io = Dispatchers.Unconfined)
        val source = object : FileSource by disk {
            override val readOnly get() = true
            override val downloads: String? get() = null
            override suspend fun space(): Space? = null
            override suspend fun list(path: String) = disk.list(path).map { if (it.folder) it.copy(modified = 0) else it }
        }
        val model = FilesModel(source, SettingsStore.inMemory(), SampleDates(), object : FilesPlatform {
            override val places = listOf(FilesPlace("Another folder", "On this device") { opened++ }, FilesPlace("Locked", "On this device") { throw SaidException("It is locked") })
        })
        val window = HeadlessWindow(390, 1400, clock = VirtualClock()) { FilesView(model, filesThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.advance(0)
        window.renderFrame()
        assertTrue(window.shows("14 files · 240 MB · read only"))
        assertFalse(window.shows("Trash"))
        assertFalse(window.shows("Downloads"))
        window.click("place-Another folder")
        window.advance(0)
        assertEquals(1, opened)
        window.click("place-Locked")
        window.advance(0)
        window.renderFrame()
        assertTrue(window.shows("It is locked."))

        model.goTo("Download")
        window.go()
        window.click("more")
        window.go()
        assertTrue(window.shows("Select all"))
        assertFalse(window.shows("New folder"))
        window.clickText("Select all")
        window.go()
        assertTrue(window.shows("4 selected"))
        assertTrue(window.find { it.key == "delete" }.isEmpty())
        assertTrue(window.find { it.key == "selection-more" }.isEmpty(), "nothing is left for several")
        model.clearSelection()
        model.toggle("Download/holiday-photos.zip")
        window.go()
        window.click("selection-more")
        window.go()
        assertTrue(window.shows("Details"))
        for (change in listOf("Copy", "Move", "Compress", "Extract", "Rename")) assertFalse(window.shows(change), change)

        model.goTo("")
        window.go()
        assertTrue(window.shows("2 items"), "without a time in front")
        assertFalse(window.shows("1 Jan"))
    }

    @Test
    fun theRightMouseButtonPicksAsALongPressDoes() {
        val (window, model) = open()
        model.goTo("Download")
        window.go()
        val row = window.find { it.key == "row-Download/train-tickets.pdf" }.single()
        window.window.mouseDown(row.center.x, row.center.y, MouseButton.Right)
        window.window.mouseUp(row.center.x, row.center.y, MouseButton.Right)
        window.renderFrame()
        assertEquals(setOf("Download/train-tickets.pdf"), model.selected)
    }

    private fun HeadlessWindow.go() {
        advance(Nav.SLIDE_MILLIS.toLong())
        renderFrame()
    }

    @Test
    fun theFoldersComeBackAfterAndroidDroppedTheApp() {
        // Issue #28: each folder on the stack is read again.
        val (window, model) = open()
        model.goTo("Documents")
        window.go()
        val saver = model.stateSaver()
        val stack = model.nav.stack
        window.dispose()

        val (again, restored) = open()
        saver.saveInto(restored.stateSaver())
        again.go()
        assertEquals(stack, restored.nav.stack)
        assertTrue(again.shows("Lebenslauf.docx"))
        assertTrue(again.window.back())
        again.go()
        assertEquals(FilesScreen.Folder(""), restored.nav.top)
    }

    @Test
    fun picturesAndVideosHaveAPreviewAndOtherFilesTheirIcon() {
        SampleFiles.create(root, now)
        val asked = ArrayList<Pair<String, FileKind>>()
        val source = DiskFiles(root, io = Dispatchers.Unconfined, pictures = { file, kind ->
            asked.add(file.name to kind)
            object : ImageRequest() {
                override val key: Any = file.path
                override suspend fun load(width: Int, height: Int): Image? = null
            }
        })
        val model = FilesModel(source, SettingsStore.inMemory(), SampleDates(), object : FilesPlatform {})
        fun item(path: String) = FileItem(path, folder = false, size = 1, modified = now)
        assertTrue(model.preview(item("DCIM/Camera/20261206_101512.jpg")) != null)
        assertTrue(model.preview(item("DCIM/Camera/20261201_090210.mp4")) != null)
        assertEquals(null, model.preview(item("Download/train-tickets.pdf")))
        assertEquals(null, model.preview(FileItem("DCIM", folder = true, size = 3, modified = now)))
        assertEquals(listOf("20261206_101512.jpg" to FileKind.Image, "20261201_090210.mp4" to FileKind.Video), asked)
        // Without a host's decoder every file keeps its icon.
        assertEquals(null, FilesModel(DiskFiles(root, io = Dispatchers.Unconfined)).preview(item("DCIM/Camera/20261206_101512.jpg")))
    }

    @Test
    fun theStartShowsCategoriesRecentFilesAndTheStorage() {
        val (window, model) = open()
        assertTrue(window.shows("Recent files"))
        // The newest first: the photo of two hours ago, then the bill.
        assertEquals(listOf("20261206_101512.jpg", "Rechnung_2026-11.pdf"), model.recent(2).map { it.name })
        // Pictures from every folder, but not the hidden thumbnails.
        assertEquals(4, model.categoryOf(FileKind.Image)!!.first)
        assertEquals(1, model.categoryOf(FileKind.Apk)!!.first)
        assertTrue(window.shows("APK files"))
        window.click("category-Image")
        window.go()
        assertTrue(window.shows("Lake.jpg"))
        assertTrue(window.shows("Screenshot_20261204_221501.png"))
        assertFalse(window.shows("1.jpg"))
        window.click("list-back")
        window.go()
        // A search on the start looks through every file.
        window.click("file-search")
        window.window.textInput("rechnung")
        window.renderFrame()
        assertEquals(listOf("Download/Rechnung_2026-11.pdf"), model.itemsOf(FilesScreen.Home)!!.map { it.path })
    }

    @Test
    fun foldersOpenAndSort() {
        val (window, model) = open()
        window.click("storage")
        window.go()
        assertEquals(FilesScreen.Folder(""), model.nav.top)
        assertTrue(window.shows("Download"))
        assertTrue(window.shows("DCIM"))
        // The trash's folder is no folder of the user's.
        assertFalse(window.shows(DiskFiles.TRASH))
        window.click("row-Download")
        window.go()
        assertEquals(FilesScreen.Folder("Download"), model.nav.top)
        assertTrue(window.shows("Internal storage"))
        val names = { model.itemsOf(model.nav.top)!!.map { it.name } }
        assertEquals(listOf("holiday-photos.zip", "kpui-gallery.apk", "Rechnung_2026-11.pdf", "train-tickets.pdf"), names())
        model.sortBy(FileSort.Size)
        window.renderFrame()
        assertEquals("holiday-photos.zip", names().first())
        model.sortBy(FileSort.Date)
        assertEquals("Rechnung_2026-11.pdf", names().first())
        // The path bar goes back up.
        window.click("crumb-0")
        window.go()
        assertEquals(FilesScreen.Folder(""), model.nav.top)
        // Hidden files show only when asked for.
        assertFalse(model.itemsOf(FilesScreen.Folder(""))!!.any { it.hidden })
        window.click("row-Movies")
        window.go()
        assertTrue(window.shows("This folder is empty."))
        model.toggleHidden()
        window.renderFrame()
        assertTrue(window.shows(".thumbnails"))
    }

    @Test
    fun aFileIsRenamedAndAFolderMade() {
        val (window, model) = open()
        model.goTo("Documents")
        window.go()
        model.toggle("Documents/Lebenslauf.docx")
        window.renderFrame()
        assertTrue(window.shows("1 selected"))
        window.click("selection-more")
        window.renderFrame()
        window.clickText("Rename")
        window.renderFrame()
        window.click("name-field")
        window.window.keyDown("a", Modifiers(control = true))
        window.window.textInput("CV 2026.docx")
        window.renderFrame()
        window.click("confirm-name")
        window.renderFrame()
        assertTrue(File(root, "Documents/CV 2026.docx").isFile)
        assertFalse(File(root, "Documents/Lebenslauf.docx").exists())
        assertTrue(window.shows("CV 2026.docx"))
        window.click("more")
        window.renderFrame()
        window.clickText("New folder")
        window.renderFrame()
        window.click("name-field")
        window.window.textInput("Taxes")
        window.renderFrame()
        window.click("confirm-name")
        window.renderFrame()
        assertTrue(File(root, "Documents/Taxes").isDirectory)
        // A name that is taken is said, not overwritten.
        model.makeFolder("Documents", "Taxes")
        window.renderFrame()
        assertEquals("\"Taxes\" is there already.", model.message)
    }

    @Test
    fun deletedFilesGoToTheTrashAndComeBack() {
        val (window, model) = open()
        model.goTo("Download")
        window.go()
        model.toggle("Download/train-tickets.pdf")
        model.toggle("Download/kpui-gallery.apk")
        window.renderFrame()
        window.click("delete")
        window.renderFrame()
        assertTrue(window.shows("Move 2 items to the trash?"))
        window.click("confirm-action")
        window.renderFrame()
        assertFalse(File(root, "Download/train-tickets.pdf").exists())
        assertTrue(window.shows("2 items moved to trash"))
        assertEquals(2, model.trash.size)
        window.clickText("Undo")
        window.renderFrame()
        assertTrue(File(root, "Download/train-tickets.pdf").isFile)
        assertTrue(File(root, "Download/kpui-gallery.apk").isFile)
        assertEquals(0, model.trash.size)
        // Again, and back from the trash's screen this time.
        model.toggle("Download/train-tickets.pdf")
        model.deleteSelection()
        window.advance(FilesModel.MESSAGE_MILLIS)
        window.renderFrame()
        assertNull(model.message)
        model.openTrash()
        window.go()
        assertTrue(window.shows("train-tickets.pdf"))
        assertTrue(window.shows("From Download · ${formatSize(96_000)}"))
        assertTrue(window.shows("30 days left"))
        window.click("restore-${model.trash.single().id}")
        window.renderFrame()
        assertTrue(File(root, "Download/train-tickets.pdf").isFile)
        assertTrue(window.shows("The trash is empty."))
        // Emptying deletes for good, after a question.
        model.back()
        window.go()
        model.toggle("Download/train-tickets.pdf")
        model.deleteSelection()
        model.openTrash()
        window.go()
        window.click("empty-trash")
        window.renderFrame()
        window.click("confirm-action")
        window.renderFrame()
        assertTrue(model.trash.isEmpty())
        assertEquals(emptyList<String>(), File(root, DiskFiles.TRASH).list()!!.toList())
    }

    @Test
    fun filesAreCopiedAndMovedIntoAnotherFolder() {
        val (window, model) = open()
        model.goTo("Download")
        window.go()
        model.toggle("Download/train-tickets.pdf")
        model.takeSelection(move = false)
        window.renderFrame()
        // Pasting where it came from makes a second file with a number.
        assertTrue(window.shows("Copy 1 item here?"))
        window.click("paste")
        window.renderFrame()
        assertTrue(File(root, "Download/train-tickets (2).pdf").isFile)
        model.toggle("Download/train-tickets (2).pdf")
        model.takeSelection(move = true)
        model.goTo("Documents")
        window.go()
        window.click("paste")
        window.renderFrame()
        assertFalse(File(root, "Download/train-tickets (2).pdf").exists())
        assertTrue(File(root, "Documents/train-tickets (2).pdf").isFile)
        assertTrue(window.shows("1 item moved"))
        // A folder cannot go into itself.
        model.goTo("")
        window.go()
        model.toggle("Documents")
        model.takeSelection(move = true)
        model.goTo("Documents/Notes")
        window.go()
        window.click("paste")
        window.renderFrame()
        assertEquals("A folder cannot go into itself.", model.message)
        assertTrue(File(root, "Documents/Notes/garden.md").isFile)
    }

    @Test
    fun withoutAccessTheAppAsksForItAndFilesOpenInTheirApps() {
        var allowed = false
        var asked = 0
        val opened = ArrayList<String>()
        val shared = ArrayList<List<String>>()
        val (window, model) = open(object : FilesPlatform {
            override fun hasAccess() = allowed
            override fun askAccess() { asked++ }
            override fun open(item: FileItem): Boolean { opened += item.path; return item.kind != FileKind.Archive }
            override fun share(items: List<FileItem>) { shared += items.map { it.path } }
        })
        assertTrue(window.shows("See your files"))
        window.click("allow-access")
        assertEquals(1, asked)
        // The user allowed it in the settings and came back.
        allowed = true
        model.checkAccess()
        window.renderFrame()
        assertTrue(window.shows("Recent files"))
        model.goTo("Download")
        window.go()
        window.click("row-Download/train-tickets.pdf")
        window.click("row-Download/holiday-photos.zip")
        window.renderFrame()
        assertEquals(listOf("Download/train-tickets.pdf", "Download/holiday-photos.zip"), opened)
        assertTrue(window.shows("No app on this device can open"))
        model.toggle("Download/train-tickets.pdf")
        model.toggle("Download/kpui-gallery.apk")
        window.renderFrame()
        window.click("share")
        assertEquals(listOf(listOf("Download/train-tickets.pdf", "Download/kpui-gallery.apk")), shared)
        assertTrue(model.selected.isEmpty())
    }

    @Test
    fun sizesReadAsAFileManagerShowsThem() {
        assertEquals("999 B", formatSize(999))
        assertEquals("1.5 KB", formatSize(1_500))
        assertEquals("48.2 MB", formatSize(48_200_000))
        assertEquals("154 MB", formatSize(154_000_000))
        assertEquals("256 GB", formatSize(256_000_000_000))
        assertEquals(FileKind.Image, FileKind.of("IMG.JPG"))
        assertEquals(FileKind.Other, FileKind.of("Makefile"))
    }

    @Test
    fun aFileAndAFolderShowTheirDetails() {
        val (window, model) = open()
        window.click("storage")
        window.go()
        window.click("row-Download")
        window.go()
        val pdf = model.itemsOf(model.nav.top)!!.first { it.name == "train-tickets.pdf" }
        model.toggle(pdf.path)
        window.renderFrame()
        window.click("selection-more")
        window.advance(0)
        window.clickText("Details")
        window.advance(0)
        window.renderFrame()
        assertEquals(pdf, model.details)
        assertTrue(window.shows("Document (PDF)"))
        assertTrue(window.shows("Internal storage/Download"))
        assertTrue(window.shows(formatSize(pdf.size) + " ("))
        window.click("close-details")
        window.advance(0)
        assertNull(model.details)

        // A folder counts what is in it, all the way down.
        val dcim = File(root, "DCIM")
        val files = dcim.walkTopDown().filter { it.isFile }.toList()
        model.showDetails(FileItem("DCIM", folder = true, size = 0, modified = now))
        window.advance(0)
        window.renderFrame()
        assertEquals(files.size, model.detailsSize?.files)
        assertEquals(files.sumOf { it.length() }, model.detailsSize?.bytes)
        assertTrue(window.shows("${files.size} files, ${formatSize(files.sumOf { it.length() })}"))
    }

    @Test
    fun aGridShowsThePicturesAndStays() {
        val settings = SettingsStore.inMemory()
        val (window, model) = open(settings = settings)
        window.click("storage")
        window.go()
        window.click("row-Download")
        window.go()
        window.click("more")
        window.advance(0)
        window.clickText("Show as grid")
        window.advance(0)
        window.renderFrame()
        assertTrue(model.grid)
        assertTrue(window.find { it.key == "tile-Download/train-tickets.pdf" }.isNotEmpty())
        assertTrue(window.find { it.key == "row-Download/train-tickets.pdf" }.isEmpty())
        // A tap opens, a long press selects, as in the rows.
        model.toggle("Download/train-tickets.pdf")
        window.renderFrame()
        assertTrue(window.shows("1 selected"))
        model.clearSelection()

        host!!.dispose()
        val (_, again) = open(settings = settings)
        assertTrue(again.grid, "the grid stays")
    }

    @Test
    fun filesArePackedIntoAZipAndUnpackedAgain() {
        val (window, model) = open()
        File(root, "Documents/notes").mkdirs()
        File(root, "Documents/notes/a.txt").writeText("first")
        File(root, "Documents/notes/deeper").mkdirs()
        File(root, "Documents/notes/deeper/b.txt").writeText("second")
        model.goTo("Documents")
        window.go()

        model.toggle("Documents/notes")
        window.renderFrame()
        window.click("selection-more")
        window.advance(0)
        window.clickText("Compress")
        window.advance(0)
        assertTrue(File(root, "Documents/notes.zip").isFile)
        assertEquals("1 item packed into notes.zip", model.message)
        java.util.zip.ZipFile(File(root, "Documents/notes.zip")).use { zip ->
            assertEquals(
                setOf("notes/", "notes/a.txt", "notes/deeper/", "notes/deeper/b.txt"),
                zip.entries().toList().map { it.name }.toSet(),
            )
        }

        // Unpacked beside itself, in a folder of its own name; a taken name gets a number.
        val zip = model.itemsOf(FilesScreen.Folder("Documents"))!!.first { it.name == "notes.zip" }
        model.toggle(zip.path)
        window.renderFrame()
        window.click("selection-more")
        window.advance(0)
        window.clickText("Extract")
        window.advance(0)
        assertEquals("second", File(root, "Documents/notes (2)/notes/deeper/b.txt").readText())
        assertEquals("Unpacked into notes (2)", model.message)

        // A zip whose entries climb out of their folder is refused, and leaves nothing behind.
        java.util.zip.ZipOutputStream(File(root, "Documents/evil.zip").outputStream()).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("../../escaped.txt"))
            out.write("no".toByteArray())
            out.closeEntry()
        }
        model.extract(FileItem("Documents/evil.zip", folder = false, size = 0, modified = now))
        window.advance(0)
        assertFalse(File(root, "escaped.txt").exists())
        assertFalse(File(root.parentFile, "escaped.txt").exists())
        assertFalse(File(root, "Documents/evil").exists())
        assertTrue(model.message!!.contains("outside its folder"))

        // A file that only says zip is no zip.
        model.extract(FileItem("Download/holiday-photos.zip", folder = false, size = 0, modified = now))
        window.advance(0)
        assertTrue(model.message!!.contains("no zip file"))
        assertFalse(File(root, "Download/holiday-photos").exists())
    }

    @Test
    fun aFolderThatCannotBeReadSaysWhyInsteadOfEmpty() {
        val (window, model) = open()
        model.goTo("Documents")
        window.go()
        assertFalse(window.shows("This folder is no longer there."))
        assertTrue(File(root, "Documents").deleteRecursively())
        model.refresh()
        window.go()
        assertTrue(window.shows("This folder is no longer there."))
        assertFalse(window.shows("This folder is empty."))
        // Made anew it is empty, and says that.
        assertTrue(File(root, "Documents").mkdir())
        model.refresh()
        window.go()
        assertTrue(window.shows("This folder is empty."))
    }

    @Test
    fun aCopyThatFailsLeavesNoHalfBehind() {
        root.mkdirs()
        val from = File(root, "trip").apply { mkdir() }
        File(from, "a.txt").writeText("a")
        // A link to nothing cannot be copied, as a file cannot for which the room ran out.
        Files.createSymbolicLink(File(from, "b.txt").toPath(), File(root, "gone").toPath())
        File(root, "into").mkdir()
        val source = DiskFiles(root, io = Dispatchers.Unconfined)
        assertFails { runBlocking { source.transfer("trip", "into", move = false) } }
        assertEquals(emptyList(), File(root, "into").list()!!.toList())
        assertTrue(File(from, "a.txt").exists(), "what was to be copied stays")
    }
}
