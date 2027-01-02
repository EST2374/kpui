package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FileItem
import dev.kpui.examples.apps.files.FileKind
import dev.kpui.examples.apps.files.FileSort
import dev.kpui.examples.apps.files.FileSource
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesPlatform
import dev.kpui.examples.apps.files.startsWhenOpened
import dev.kpui.examples.apps.files.FilesScreen
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.files.Space
import dev.kpui.examples.apps.files.filesThemes
import dev.kpui.examples.apps.files.zipTrouble
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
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
    fun aMadeUpStorageOpensNothingInAnotherProgram() = kpuiTest {
        // The desktop's demo storage: names and sizes, and a real opener that would be handed an
        // empty "apk" (which a desktop then tried to start as a Java program).
        SampleFiles.create(root, now)
        val opened = ArrayList<String>()
        val model = FilesModel(DiskFiles(root, madeUp = true), SettingsStore.inMemory(), SampleDates(), object : FilesPlatform {
            override fun open(item: FileItem): Boolean { opened += item.path; return true }
        })
        val window = HeadlessWindow(390, 800) { FilesView(model, filesThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.settle()
        model.goTo("Download")
        window.settle()
        window.click("row-Download/kpui-gallery.apk")
        window.click("row-Download/train-tickets.pdf")
        window.settle()
        assertEquals(emptyList<String>(), opened, "no program is asked")
        assertTrue(window.shows("A made-up file, with nothing in it to open"), "and the app says why")
        // Folders are the app's own and open as ever.
        model.goTo("Documents")
        window.settle()
        window.click("row-Documents/Notes")
        window.settle()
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
        val model = FilesModel(DiskFiles(root), settings, SampleDates(), platform)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { FilesView(model, filesThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.settle()
        return window to model
    }

    /** What a browser gives a page: files to look at, and no word on the disk's room or a folder's time. */
    @Test
    fun filesToLookAtOnlyOfferNoChange() {
        SampleFiles.create(root, now)
        var opened = 0
        val disk = DiskFiles(root, "Papers")
        val source = object : FileSource by disk {
            override val readOnly get() = true
            override val downloads: String? get() = null
            override suspend fun space(): Space? = null
            override suspend fun list(path: String) = disk.list(path).map { if (it.folder) it.copy(modified = 0) else it }
        }
        val model = FilesModel(source, SettingsStore.inMemory(), SampleDates(), object : FilesPlatform {
            override val places = listOf(OpenPlace("Another folder", "On this device") { opened++ }, OpenPlace("Locked", "On this device") { throw SaidException("It is locked") })
        })
        val window = HeadlessWindow(390, 1400, clock = VirtualClock()) { FilesView(model, filesThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.settle()
        assertTrue(window.shows("14 files · 240 MB · read only"))
        assertFalse(window.shows("Trash"))
        assertFalse(window.shows("Downloads"))
        window.click("place-Another folder")
        window.settle()
        assertEquals(1, opened)
        window.click("place-Locked")
        window.settle()
        assertTrue(window.shows("It is locked."))

        model.goTo("Download")
        window.settle()
        window.click("more")
        window.settle()
        assertTrue(window.shows("Select all"))
        assertFalse(window.shows("New folder"))
        window.clickText("Select all")
        window.settle()
        assertTrue(window.shows("4 selected"))
        assertTrue(window.find { it.key == "delete" }.isEmpty())
        assertTrue(window.find { it.key == "selection-more" }.isEmpty(), "nothing is left for several")
        model.clearSelection()
        model.toggle("Download/holiday-photos.zip")
        window.settle()
        window.click("selection-more")
        window.settle()
        assertTrue(window.shows("Details"))
        for (change in listOf("Copy", "Move", "Compress", "Extract", "Rename")) assertFalse(window.shows(change), change)

        model.goTo("")
        window.settle()
        assertTrue(window.shows("2 items"), "without a time in front")
        assertFalse(window.shows("1 Jan"))
    }

    @Test
    fun theRightMouseButtonPicksAsALongPressDoes() {
        val (window, model) = open()
        model.goTo("Download")
        window.settle()
        val row = window.find { it.key == "row-Download/train-tickets.pdf" }.single()
        window.window.mouseDown(row.center.x, row.center.y, MouseButton.Right)
        window.window.mouseUp(row.center.x, row.center.y, MouseButton.Right)
        window.settle()
        assertEquals(setOf("Download/train-tickets.pdf"), model.selected)
    }

    @Test
    fun theRecentFilesHaveTheirPlaceBeforeTheStorageIsRead() {
        SampleFiles.create(root, now)
        val disk = DiskFiles(root, io = Dispatchers.Unconfined)
        val read = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slow = object : dev.kpui.examples.apps.files.FileSource by disk {
            override suspend fun all(): List<FileItem> {
                read.await()
                return disk.all()
            }
        }
        val model = FilesModel(slow, SettingsStore.inMemory(), SampleDates())
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { FilesView(model, filesThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.advance(0)
        window.renderFrame()
        kotlin.test.assertNull(model.index)
        kotlin.test.assertNotNull(window.window.semantics().find("Looking through the storage"), "the placeholder")
        val before = window.find { it.text == "Categories" }.single().bounds.y
        window.advance(LOADING_FADE_MILLIS.toLong())
        File("build/files").mkdirs()
        window.screenshot(File("build/files/recent-loading.png"))
        read.complete(Unit)
        window.advance(0)
        window.renderFrame()
        kotlin.test.assertNotNull(model.index)
        assertTrue(window.find { (it.key as? String)?.startsWith("recent-") == true && it.key != "recent-all" }.isNotEmpty())
        val after = window.find { it.text == "Categories" }.single().bounds.y
        assertEquals(before, after, 0.5f, "the categories stay where they were")
    }

    @Test
    fun theFoldersComeBackAfterAndroidDroppedTheApp() {
        // Issue #28: each folder on the stack is read again.
        val (window, model) = open()
        model.goTo("Documents")
        window.settle()
        val saver = model.stateSaver()
        val stack = model.nav.stack
        window.dispose()

        val (again, restored) = open()
        saver.saveInto(restored.stateSaver())
        again.settle()
        assertEquals(stack, restored.nav.stack)
        assertTrue(again.shows("Lebenslauf.docx"))
        assertTrue(again.window.back())
        again.settle()
        assertEquals(FilesScreen.Folder(""), restored.nav.top)
    }

    @Test
    fun picturesAndVideosHaveAPreviewAndOtherFilesTheirIcon() {
        SampleFiles.create(root, now)
        val asked = ArrayList<Pair<String, FileKind>>()
        val source = DiskFiles(root, pictures = { file, kind ->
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
        assertEquals(null, FilesModel(DiskFiles(root)).preview(item("DCIM/Camera/20261206_101512.jpg")))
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
        window.settle()
        assertTrue(window.shows("Lake.jpg"))
        assertTrue(window.shows("Screenshot_20261204_221501.png"))
        assertFalse(window.shows("1.jpg"))
        window.click("list-back")
        window.settle()
        // A search on the start looks through every file.
        window.click("file-search")
        window.window.textInput("rechnung")
        window.settle()
        assertEquals(listOf("Download/Rechnung_2026-11.pdf"), model.itemsOf(FilesScreen.Home)!!.map { it.path })
    }

    @Test
    fun theStartIsTidy() {
        val (window, _) = open()
        File("build/files").mkdirs()
        window.screenshot(File("build/files/start.png"))
        // A name is one line, and where it is cut, in its middle, its end and its ending stay.
        val name = window.find { it.text == "20261206…512.jpg" }.single().bounds
        val word = window.find { it.text == "10:00" }.first().bounds
        assertTrue(name.height < 1.6f * word.height * 13f / 11f, "one line: $name")
        val card = window.boundsOf("recent-DCIM/Camera/20261206_101512.jpg")
        assertTrue(name.right <= card.right - 12f + 0.5f, "the name ($name) stays on its card ($card)")
        assertEquals("Rechnung…-11.pdf", dev.kpui.examples.apps.files.shortName("Rechnung_2026-11.pdf", 16))
        assertEquals("Lake.jpg", dev.kpui.examples.apps.files.shortName("Lake.jpg", 16))
        assertEquals("A folder wit…ame", dev.kpui.examples.apps.files.shortName("A folder with a long name", 16))
        assertEquals("archive.…ion", dev.kpui.examples.apps.files.shortName("archive.verylongextension", 12))
        // A screen reader hears the whole name once.
        kotlin.test.assertNotNull(window.window.semantics().find("20261206_101512.jpg, 10:00"), window.window.semantics().dump())
        // Seven categories: the last one fills its row instead of leaving a hole beside it.
        val images = window.boundsOf("category-Image")
        val videos = window.boundsOf("category-Video")
        val archives = window.boundsOf("category-Archive")
        assertEquals(images.x, archives.x, 0.5f)
        assertEquals(videos.right, archives.right, 0.5f, "the last of an odd number is as wide as two")
        // The search says what it is with a glass, and what is typed can be cleared.
        window.click("file-search")
        window.window.textInput("rechnung")
        window.settle()
        window.click("clear")
        window.settle()
        assertTrue(window.shows("Categories"), "the start is back")
        // The storage's bar is the last thing on its card and keeps away from its edge.
        window.window.scroll(195f, 400f, 0f, 400f)
        val scene = window.renderFrame()
        val storage = window.boundsOf("storage")
        // The bar: 6 px high, from one padding of the card to the other.
        val bar = scene.ops.filterIsInstance<DrawOp.Quad>().map { it.bounds }
            .single { it.height == 6f && it.y > storage.y && it.bottom < storage.bottom && it.width == storage.width - 32f }
        assertTrue(storage.bottom - bar.bottom >= 20f, "the bar ($bar) in its card ($storage)")
    }

    @Test
    fun foldersOpenAndSort() {
        val (window, model) = open()
        window.click("storage")
        window.settle()
        assertEquals(FilesScreen.Folder(""), model.nav.top)
        assertTrue(window.shows("Download"))
        assertTrue(window.shows("DCIM"))
        // The trash's folder is no folder of the user's.
        assertFalse(window.shows(DiskFiles.TRASH))
        window.click("row-Download")
        window.settle()
        assertEquals(FilesScreen.Folder("Download"), model.nav.top)
        assertTrue(window.shows("Internal storage"))
        val names = { model.itemsOf(model.nav.top)!!.map { it.name } }
        assertEquals(listOf("holiday-photos.zip", "kpui-gallery.apk", "Rechnung_2026-11.pdf", "train-tickets.pdf"), names())
        model.sortBy(FileSort.Size)
        window.settle()
        assertEquals("holiday-photos.zip", names().first())
        model.sortBy(FileSort.Date)
        assertEquals("Rechnung_2026-11.pdf", names().first())
        // The path bar goes back up.
        window.click("crumb-0")
        window.settle()
        assertEquals(FilesScreen.Folder(""), model.nav.top)
        // Hidden files show only when asked for.
        assertFalse(model.itemsOf(FilesScreen.Folder(""))!!.any { it.hidden })
        window.click("row-Movies")
        window.settle()
        assertTrue(window.shows("This folder is empty."))
        model.toggleHidden()
        window.settle()
        assertTrue(window.shows(".thumbnails"))
    }

    @Test
    fun aFileIsRenamedAndAFolderMade() {
        val (window, model) = open()
        model.goTo("Documents")
        window.settle()
        model.toggle("Documents/Lebenslauf.docx")
        window.settle()
        assertTrue(window.shows("1 selected"))
        window.click("selection-more")
        window.settle()
        window.clickText("Rename")
        window.settle()
        window.click("name-field")
        window.window.keyDown("a", Modifiers(control = true))
        window.window.textInput("CV 2026.docx")
        window.settle()
        window.click("confirm-name")
        window.settle()
        assertTrue(File(root, "Documents/CV 2026.docx").isFile)
        assertFalse(File(root, "Documents/Lebenslauf.docx").exists())
        assertTrue(window.shows("CV 2026.docx"))
        window.click("more")
        window.settle()
        window.clickText("New folder")
        window.settle()
        window.click("name-field")
        window.window.textInput("Taxes")
        window.settle()
        window.click("confirm-name")
        window.settle()
        assertTrue(File(root, "Documents/Taxes").isDirectory)
        // A name that is taken is said, not overwritten.
        model.makeFolder("Documents", "Taxes")
        window.settle()
        assertEquals("“Taxes” is there already.", model.message)
    }

    @Test
    fun deletedFilesGoToTheTrashAndComeBack() {
        val (window, model) = open()
        model.goTo("Download")
        window.settle()
        model.toggle("Download/train-tickets.pdf")
        model.toggle("Download/kpui-gallery.apk")
        window.settle()
        window.click("delete")
        window.settle()
        // At once: the trash keeps them, and the line at the foot puts them back.
        assertFalse(File(root, "Download/train-tickets.pdf").exists())
        assertTrue(window.shows("2 items moved to trash"))
        assertEquals(2, model.trash.size)
        window.clickText("Undo")
        window.settle()
        assertTrue(File(root, "Download/train-tickets.pdf").isFile)
        assertTrue(File(root, "Download/kpui-gallery.apk").isFile)
        assertEquals(0, model.trash.size)
        // Again, and back from the trash's screen this time.
        model.toggle("Download/train-tickets.pdf")
        model.deleteSelection()
        window.settle()
        window.advance(FilesModel.MESSAGE_MILLIS)
        window.settle()
        assertNull(model.message)
        model.openTrash()
        window.settle()
        assertTrue(window.shows("train-tickets.pdf"))
        assertTrue(window.shows("From Download · ${formatSize(96_000)}"))
        assertTrue(window.shows("30 days left"))
        window.click("restore-${model.trash.single().id}")
        window.settle()
        assertTrue(File(root, "Download/train-tickets.pdf").isFile)
        assertTrue(window.shows("The trash is empty."))
        // Emptying deletes for good, after a question.
        model.back()
        window.settle()
        model.toggle("Download/train-tickets.pdf")
        model.deleteSelection()
        model.openTrash()
        window.settle()
        window.click("empty-trash")
        window.settle()
        window.click("confirm-action")
        window.settle()
        assertTrue(model.trash.isEmpty())
        assertEquals(emptyList<String>(), File(root, DiskFiles.TRASH).list()!!.toList())
    }

    @Test
    fun filesAreCopiedAndMovedIntoAnotherFolder() {
        val (window, model) = open()
        model.goTo("Download")
        window.settle()
        model.toggle("Download/train-tickets.pdf")
        model.takeSelection(move = false)
        window.settle()
        // Pasting where it came from makes a second file with a number.
        assertTrue(window.shows("Copy 1 item here?"))
        window.click("paste")
        window.settle()
        assertTrue(File(root, "Download/train-tickets (2).pdf").isFile)
        model.toggle("Download/train-tickets (2).pdf")
        model.takeSelection(move = true)
        model.goTo("Documents")
        window.settle()
        window.click("paste")
        window.settle()
        assertFalse(File(root, "Download/train-tickets (2).pdf").exists())
        assertTrue(File(root, "Documents/train-tickets (2).pdf").isFile)
        assertTrue(window.shows("1 item moved"))
        // A folder cannot go into itself.
        model.goTo("")
        window.settle()
        model.toggle("Documents")
        model.takeSelection(move = true)
        model.goTo("Documents/Notes")
        window.settle()
        window.click("paste")
        window.settle()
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
            override fun open(item: FileItem): Boolean { opened += item.path; return item.kind == FileKind.Document }
            override val canShare get() = true
            override fun share(items: List<FileItem>) { shared += items.map { it.path } }
        })
        assertTrue(window.shows("See your files"))
        window.click("allow-access")
        assertEquals(1, asked)
        // The user allowed it in the settings and came back.
        allowed = true
        model.checkAccess()
        window.settle()
        assertTrue(window.shows("Recent files"))
        model.goTo("Download")
        window.settle()
        window.click("row-Download/train-tickets.pdf")
        File(root, "Download/plan.xyz").writeText("?")
        model.refresh()
        window.settle()
        window.click("row-Download/plan.xyz")
        window.settle()
        assertEquals(listOf("Download/train-tickets.pdf", "Download/plan.xyz"), opened)
        assertTrue(window.shows("No app on this device can open"))
        model.toggle("Download/train-tickets.pdf")
        model.toggle("Download/kpui-gallery.apk")
        window.settle()
        window.click("share")
        assertEquals(listOf(listOf("Download/train-tickets.pdf", "Download/kpui-gallery.apk")), shared)
        assertTrue(model.selected.isEmpty())
    }

    @Test
    fun whereNothingTakesFilesNothingOffersToShareThem() {
        // A computer's window: the files lie on its disk already, and no share sheet opens.
        val (window, model) = open()
        model.goTo("Download")
        window.settle()
        model.toggle("Download/train-tickets.pdf")
        window.settle()
        assertTrue(window.window.find { it.key == "delete" }.isNotEmpty())
        assertTrue(window.window.find { it.key == "share" }.isEmpty())
    }

    @Test
    fun whatTheSearchFindsFromTheStartIsSelectedAsInAnyList() {
        val (window, model) = open()
        window.click("file-search")
        window.window.textInput("train")
        window.settle()
        val row = window.window.find { it.key.toString().startsWith("row-") }.first().key.toString()
        val at = window.boundsOf(row).center
        window.window.mouseDown(at.x, at.y, MouseButton.Right)
        window.window.mouseUp(at.x, at.y, MouseButton.Right)
        window.settle()
        assertEquals(1, model.selected.size)
        assertTrue(window.shows("1 selected"))
        assertTrue(window.window.find { it.key == "delete" }.isNotEmpty())
        // Back ends the selection and stays, with what was found; the cross does the same.
        assertTrue(window.window.back())
        window.settle()
        assertTrue(model.selected.isEmpty())
        assertEquals("train", model.query)
        assertTrue(window.shows("train-tickets.pdf"))
        model.toggle(row.removePrefix("row-"))
        window.settle()
        // What is selected has the top row to itself: the field makes way and is back with its words.
        assertTrue(window.window.find { it.key == "file-search" }.isEmpty())
        window.click("end-selection")
        window.settle()
        assertTrue(model.selected.isEmpty())
        assertFalse(window.shows("1 selected"))
        assertTrue(window.shows("train-tickets.pdf"))
        // Without words the start is back.
        window.click("file-search")
        repeat(5) { window.window.keyDown(Keys.Backspace) }
        window.settle()
        assertEquals("", model.query)
        assertTrue(window.shows("Recent files"))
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
        window.settle()
        window.click("row-Download")
        window.settle()
        val pdf = model.itemsOf(model.nav.top)!!.first { it.name == "train-tickets.pdf" }
        model.toggle(pdf.path)
        window.settle()
        window.click("selection-more")
        window.settle()
        window.clickText("Details")
        window.settle()
        assertEquals(pdf, model.details)
        assertTrue(window.shows("Document (PDF)"))
        assertTrue(window.shows("Internal storage/Download"))
        assertTrue(window.shows(formatSize(pdf.size) + " ("))
        window.click("close-details")
        window.settle()
        assertNull(model.details)

        // A folder counts what is in it, all the way down.
        val dcim = File(root, "DCIM")
        val files = dcim.walkTopDown().filter { it.isFile }.toList()
        model.showDetails(FileItem("DCIM", folder = true, size = 0, modified = now))
        window.settle()
        assertEquals(files.size, model.detailsSize?.files)
        assertEquals(files.sumOf { it.length() }, model.detailsSize?.bytes)
        assertTrue(window.shows("${files.size} files, ${formatSize(files.sumOf { it.length() })}"))
    }

    @Test
    fun aGridShowsThePicturesAndStays() {
        val settings = SettingsStore.inMemory()
        val (window, model) = open(settings = settings)
        window.click("storage")
        window.settle()
        window.click("row-Download")
        window.settle()
        window.click("more")
        window.settle()
        window.clickText("Show as grid")
        window.settle()
        assertTrue(model.grid)
        assertTrue(window.find { it.key == "tile-Download/train-tickets.pdf" }.isNotEmpty())
        assertTrue(window.find { it.key == "row-Download/train-tickets.pdf" }.isEmpty())
        // A tap opens, a long press selects, as in the rows.
        model.toggle("Download/train-tickets.pdf")
        window.settle()
        assertTrue(window.shows("1 selected"))
        model.clearSelection()

        host!!.dispose()
        val (_, again) = open(settings = settings)
        assertTrue(again.grid, "the grid stays")
    }

    @Test
    fun filesArePackedIntoAZipAndUnpackedAgain() {
        val (window, model) = open()
        // No "notes": beside the samples' "Notes" that is the same folder on Windows' and macOS' disks.
        File(root, "Documents/trip").mkdirs()
        File(root, "Documents/trip/a.txt").writeText("first")
        File(root, "Documents/trip/deeper").mkdirs()
        File(root, "Documents/trip/deeper/b.txt").writeText("second")
        model.goTo("Documents")
        window.settle()

        model.toggle("Documents/trip")
        window.settle()
        window.click("selection-more")
        window.settle()
        window.clickText("Compress")
        window.settle()
        assertTrue(File(root, "Documents/trip.zip").isFile)
        assertEquals("1 item packed into trip.zip", model.message)
        java.util.zip.ZipFile(File(root, "Documents/trip.zip")).use { zip ->
            assertEquals(
                setOf("trip/", "trip/a.txt", "trip/deeper/", "trip/deeper/b.txt"),
                zip.entries().toList().map { it.name }.toSet(),
            )
        }

        // Unpacked beside itself, in a folder of its own name; a taken name gets a number.
        val zip = model.itemsOf(FilesScreen.Folder("Documents"))!!.first { it.name == "trip.zip" }
        model.toggle(zip.path)
        window.settle()
        window.click("selection-more")
        window.settle()
        window.clickText("Extract")
        window.settle()
        assertEquals("second", File(root, "Documents/trip (2)/trip/deeper/b.txt").readText())
        assertEquals("Unpacked into trip (2)", model.message)

        // A zip whose entries climb out of their folder is refused, and leaves nothing behind.
        java.util.zip.ZipOutputStream(File(root, "Documents/evil.zip").outputStream()).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("../../escaped.txt"))
            out.write("no".toByteArray())
            out.closeEntry()
        }
        model.extract(FileItem("Documents/evil.zip", folder = false, size = 0, modified = now))
        window.settle()
        assertFalse(File(root, "escaped.txt").exists())
        assertFalse(File(root.parentFile, "escaped.txt").exists())
        assertFalse(File(root, "Documents/evil").exists())
        assertTrue(model.message!!.contains("outside its folder"))

        // A file that only says zip is no zip.
        model.extract(FileItem("Download/holiday-photos.zip", folder = false, size = 0, modified = now))
        window.settle()
        assertTrue(model.message!!.contains("no zip file"))
        assertFalse(File(root, "Download/holiday-photos").exists())
    }

    @Test
    fun aTapOnAZipOffersToUnpackIt() {
        zip("Download/plan.zip", "plan.txt" to "Meet at noon".toByteArray())
        val (window, model) = open()
        model.goTo("Download")
        window.settle()
        window.click("row-Download/plan.zip")
        window.settle()
        assertTrue(window.shows("Unpack “plan.zip”?"))
        assertNull(model.message, "not a word of other apps")
        window.click("confirm-cancel")
        window.settle()
        assertFalse(File(root, "Download/plan").exists())
        assertFalse(window.shows("Unpack “plan.zip”?"))

        window.click("row-Download/plan.zip")
        window.settle()
        window.click("confirm-action")
        window.settle()
        assertEquals("Meet at noon", File(root, "Download/plan/plan.txt").readText())
        assertEquals("Unpacked into plan", model.message)
        assertTrue(File(root, "Download/plan.zip").isFile)
    }

    /** Packs [files] into a zip at [path] and returns its bytes. */
    private fun zip(path: String, vararg files: Pair<String, ByteArray>): ByteArray {
        val zip = File(root, path)
        zip.parentFile.mkdirs()
        java.util.zip.ZipOutputStream(zip.outputStream()).use { out ->
            for ((name, bytes) in files) {
                out.putNextEntry(java.util.zip.ZipEntry(name))
                out.write(bytes)
            }
        }
        return zip.readBytes()
    }

    @Test
    fun aZipThatCannotBeUnpackedSaysWhatIsWrongWithIt() = runBlocking {
        val noise = kotlin.random.Random(7)
        val files = List(3) { "$it.bin" to noise.nextBytes(20_000) }
        val good = zip("Documents/good.zip", *files.toTypedArray())
        val disk = DiskFiles(root, io = Dispatchers.Unconfined)
        suspend fun said(name: String, bytes: ByteArray): String {
            File(root, "Documents/$name.zip").writeBytes(bytes)
            val failure = assertFailsWith<SaidException>(name) { disk.extract("Documents/$name.zip") }
            assertFalse(File(root, "Documents/$name").exists(), "$name leaves nothing behind")
            return reasonOf(failure)
        }
        fun damaged(name: String) = "“$name.zip” is damaged and cannot be unpacked. If you can, download or copy it again."
        fun cut(name: String) = "“$name.zip” ends too early, a part of it is missing. If you can, download or copy it again."

        // A piece out of the middle of a file, and a whole file's start, after which nothing is found any more.
        assertEquals(damaged("hole"), said("hole", good.copyOfRange(0, 30_000) + good.copyOfRange(33_000, good.size)))
        assertEquals(damaged("gone"), said("gone", good.copyOfRange(0, good.size / 3) + good.copyOfRange(good.size / 3 + 500, good.size)))
        assertEquals(damaged("changed"), said("changed", good.copyOf().also { for (i in 30_000 until 30_100) it[i] = 0 }))
        // Cut within a file, and exactly behind the second of three: what is there reads well.
        assertEquals(cut("half"), said("half", good.copyOf(good.size / 2)))
        val third = good.indexOf("2.bin") - 30
        assertEquals(cut("two"), said("two", good.copyOf(third)))
        // Without the third, but with the end that counts it.
        val end = good.lastIndexOf("0.bin") - 46
        assertEquals(damaged("less"), said("less", good.copyOf(third) + good.copyOfRange(end, good.size)))

        assertEquals("Documents/good", disk.extract("Documents/good.zip"))
        for ((name, bytes) in files) assertTrue(bytes.contentEquals(File(root, "Documents/good/$name").readBytes()))
    }

    private fun ByteArray.indexOf(text: String): Int = decodeToLatin().indexOf(text)
    private fun ByteArray.lastIndexOf(text: String): Int = decodeToLatin().lastIndexOf(text)
    private fun ByteArray.decodeToLatin() = String(this, Charsets.ISO_8859_1)

    @Test
    fun theSystemsWordsOnAZipAreTranslated() {
        fun said(failure: Exception) = zipTrouble("a.zip", failure) { true }?.let(::reasonOf)
        // Android's own refusal of a name that leaves the folder, which Java does not have.
        assertEquals("“a.zip” holds a file outside its folder, so it was not unpacked.", said(java.util.zip.ZipException("Invalid zip entry path: ../../a.txt")))
        assertEquals("“a.zip” is locked with a password, and this app cannot unlock it.", said(java.util.zip.ZipException("encrypted ZIP entry not supported")))
        assertEquals("“a.zip” is packed in a way this app does not know.", said(java.util.zip.ZipException("unsupported compression method")))
        // A full storage is no fault of the zip's: its own words stay.
        assertNull(said(java.io.IOException("write failed: ENOSPC (No space left on device)")))
        assertNull(said(SaidException("“a.zip” is too large")))
    }

    @Test
    fun aZipThatWouldFillTheStorageIsNotUnpacked() = runBlocking {
        val mb = 1024L * 1024
        val folder = File(root, "Documents/zeros")
        File(root, "Documents").mkdirs()
        // 200 MB of zeros pack into some 200 KB. The storage has 100 MB left, less what is unpacked.
        java.util.zip.ZipOutputStream(File(root, "Documents/zeros.zip").outputStream()).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("small.txt"))
            out.write("first".toByteArray())
            out.putNextEntry(java.util.zip.ZipEntry("zeros.bin"))
            val zeros = ByteArray(mb.toInt())
            repeat(200) { out.write(zeros) }
            out.closeEntry()
        }
        assertTrue(File(root, "Documents/zeros.zip").length() < mb)
        var least = Long.MAX_VALUE
        fun left(free: Long): Long = (free - folder.walkTopDown().filter { it.isFile }.sumOf { it.length() }).also { least = minOf(least, it) }

        val full = DiskFiles(root, io = Dispatchers.Unconfined, room = { left(100 * mb) })
        val said = assertFailsWith<SaidException> { full.extract("Documents/zeros.zip") }
        assertEquals("“zeros.zip” is too large: unpacked, it would leave too little free space.", reasonOf(said))
        assertTrue(least > 40 * mb, "stopped with ${least / mb} MB left")
        assertFalse(folder.exists(), "what was unpacked until then is gone")
        assertTrue(File(root, "Documents/zeros.zip").isFile, "the zip itself stays")

        // The same zip where there is room for it.
        val roomy = DiskFiles(root, io = Dispatchers.Unconfined, room = { left(1000 * mb) })
        assertEquals("Documents/zeros", roomy.extract("Documents/zeros.zip"))
        assertEquals(200 * mb, File(folder, "zeros.bin").length())
        assertEquals("first", File(folder, "small.txt").readText())
        assertTrue(folder.deleteRecursively())
    }

    @Test
    fun aZipOfTooManyFilesIsNotUnpacked() = runBlocking {
        File(root, "Documents").mkdirs()
        java.util.zip.ZipOutputStream(File(root, "Documents/many.zip").outputStream()).use { out ->
            repeat(12) { out.putNextEntry(java.util.zip.ZipEntry("$it.txt")) }
        }
        val said = assertFailsWith<SaidException> { DiskFiles(root, io = Dispatchers.Unconfined, mostEntries = 11).extract("Documents/many.zip") }
        assertEquals("“many.zip” holds more than 11 files, too many to unpack.", reasonOf(said))
        assertFalse(File(root, "Documents/many").exists())
        assertEquals("Documents/many", DiskFiles(root, io = Dispatchers.Unconfined, mostEntries = 12).extract("Documents/many.zip"))
        assertEquals(12, File(root, "Documents/many").list()!!.size)
    }

    @Test
    fun aFolderThatCannotBeReadSaysWhyInsteadOfEmpty() {
        val (window, model) = open()
        model.goTo("Documents")
        window.settle()
        assertFalse(window.shows("This folder is no longer there."))
        assertTrue(File(root, "Documents").deleteRecursively())
        model.refresh()
        window.settle()
        assertTrue(window.shows("This folder is no longer there."))
        assertFalse(window.shows("This folder is empty."))
        // Made anew it is empty, and says that.
        assertTrue(File(root, "Documents").mkdir())
        model.refresh()
        window.settle()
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
        val source = DiskFiles(root)
        assertFails { runBlocking { source.transfer("trip", "into", move = false) } }
        assertEquals(emptyList(), File(root, "into").list()!!.toList())
        assertTrue(File(from, "a.txt").exists(), "what was to be copied stays")
    }

    // -----------------------------------------------------------------------------------------
    // A trash that cannot take a file
    // -----------------------------------------------------------------------------------------

    private val trashDir get() = File(root, ".kpui-trash")

    @Test
    fun aFileTheTrashCannotRecordStaysWhereItIs() = runBlocking {
        val file = File(root, "letter.txt").apply { writeText("Dear Anna") }
        // Every record it could write is refused, as on a full storage, where a rename still works.
        for (n in 0..9999) File(trashDir, "$now-${"letter.txt".hashCode().toUInt()}-$n.info/x").mkdirs()
        val source = DiskFiles(root)
        val e = assertFailsWith<SaidException> { source.trash("letter.txt", now) }
        assertTrue("was not deleted" in e.message!!, e.message)
        assertEquals("Dear Anna", file.readText())
        assertEquals(emptyList(), source.trashed())
        assertEquals(emptyList(), trashDir.list()!!.filter { !it.endsWith(".info") })
    }

    // A folder that may not be written into cannot be moved to another one, which stands in for a
    // trash on another storage: it is copied, and then deleted as far as that goes.
    private fun lockedFolder(): File? {
        if (System.getProperty("os.name") != "Linux" || System.getProperty("user.name") == "root") return null
        return File(root, "Trip").apply {
            File(this, "Photos").mkdirs()
            File(this, "Photos/beach.jpg").writeText("beach")
            File(this, "plan.txt").writeText("plan")
        }
    }

    @Test
    fun aFolderDeletedOnlyInPartIsWholeInTheTrash() = runBlocking {
        val folder = lockedFolder() ?: return@runBlocking
        folder.setWritable(false)
        val source = DiskFiles(root)
        try {
            val e = assertFailsWith<SaidException> { source.trash("Trip", now) }
            assertTrue("is in the trash" in e.message!!, e.message)
            assertFalse(File(folder, "Photos/beach.jpg").exists(), "this one could be deleted")
            val trashed = source.trashed().single()
            assertEquals("Trip", trashed.from)
            assertEquals("beach", File(trashDir, "${trashed.id}/Photos/beach.jpg").readText())
            assertEquals("plan", File(trashDir, "${trashed.id}/plan.txt").readText())
        } finally {
            folder.setWritable(true)
        }
    }

    @Test
    fun aFolderThatCannotBeDeletedIsNotInTheTrashToo() = runBlocking {
        val folder = lockedFolder() ?: return@runBlocking
        File(folder, "Photos").setWritable(false)
        folder.setWritable(false)
        val source = DiskFiles(root)
        try {
            assertFailsWith<SaidException> { source.trash("Trip", now) }
            assertEquals("beach", File(folder, "Photos/beach.jpg").readText())
            assertEquals("plan", File(folder, "plan.txt").readText())
            assertEquals(emptyList(), trashDir.list()!!.toList(), "no copy and no record is left")
        } finally {
            folder.setWritable(true)
            File(folder, "Photos").setWritable(true)
        }
    }

    @Test
    fun halfACopyIsNotLeftInTheTrash() = runBlocking {
        val folder = lockedFolder() ?: return@runBlocking
        File(folder, "Photos/beach.jpg").setReadable(false)
        folder.setWritable(false)
        val source = DiskFiles(root)
        try {
            assertFails { source.trash("Trip", now) }
            assertTrue(File(folder, "Photos/beach.jpg").exists())
            assertEquals("plan", File(folder, "plan.txt").readText())
            assertEquals(emptyList(), trashDir.list()!!.toList())
        } finally {
            folder.setWritable(true)
        }
    }
}
