package dev.kpui.examples.apps.native

import dev.kpui.SettingsStore
import dev.kpui.ThemeMode
import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.files.FileItem
import dev.kpui.examples.apps.files.FileKind
import dev.kpui.examples.apps.files.FileSort
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesScreen
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.TRASH_FOLDER
import dev.kpui.examples.apps.files.TrashedFile
import dev.kpui.examples.apps.files.filesThemes
import dev.kpui.kpuiTest
import dev.kpui.native.HeadlessWindow
import dev.kpui.native.installNativeImageDecoder
import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import platform.posix.chmod
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fputs
import platform.posix.mkdir
import platform.posix.mkfifo
import platform.posix.remove
import platform.posix.symlink

/**
 * The files app as a program for Linux has it: its views drawn without Skia, and a folder of the
 * disk read, changed and kept in the trash without Java, laid out as the JVM's app has it.
 */
class FilesTest {
    private val place = "/tmp/kpui-files-test-${Random.nextLong().toULong()}"
    private val disk = FileSystem.SYSTEM
    private val now = SampleDates.DEC_6_2026_NOON
    private var host: HeadlessWindow? = null

    @AfterTest
    fun clean() {
        host?.dispose()
        // Okio by itself would not find the files of aNameThatReadsAsAPathElsewhereIsAName.
        LinuxNames(disk).deleteRecursively(place.toPath())
        disk.deleteRecursively("$place-outside".toPath())
    }

    private fun at(path: String): Path = "$place/$path".toPath()

    private fun isFile(path: String) = disk.metadataOrNull(at(path))?.isRegularFile == true

    private fun write(path: String, text: String) {
        at(path).parent?.let { disk.createDirectories(it) }
        disk.write(at(path)) { writeUtf8(text) }
    }

    private fun writeBytes(path: String, hex: String) {
        disk.createDirectories(place.toPath())
        disk.write(at(path)) { write(ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }) }
    }

    // The made-up storage, read and written on this thread, so that a test sees what it did at once.
    private fun storage(samples: Boolean = true) =
        LinuxFiles(place, "Internal storage", io = Dispatchers.Unconfined, madeUp = samples, pictures = Dispatchers.Unconfined).also {
            disk.createDirectories(place.toPath())
            if (samples) it.writeSamples(now)
        }

    private fun open(mode: ThemeMode = ThemeMode.Light, scale: Float = 1f, storage: LinuxFiles = storage()): Pair<HeadlessWindow, FilesModel> {
        val model = FilesModel(storage, SettingsStore.inMemory(), SampleDates())
        val window = HeadlessWindow(390, 800, scale = scale) { FilesView(model, filesThemes(mode)) }
        host = window
        model.start()
        window.settle()
        return window to model
    }

    @Test
    fun theMadeUpStorageIsDrawn() = kpuiTest {
        for ((name, mode) in listOf("files" to ThemeMode.Light, "files-dark" to ThemeMode.Dark)) {
            val (window, model) = open(mode, scale = 2f)
            assertTrue(window.shows("Recent files"))
            // The newest first: the photo of two hours ago, then the bill.
            assertEquals(listOf("20261206_101512.jpg", "Rechnung_2026-11.pdf"), model.recent(2).map { it.name })
            // Pictures from every folder, but not the hidden thumbnails.
            assertEquals(4, model.categoryOf(FileKind.Image)!!.first)
            assertEquals(1, model.categoryOf(FileKind.Apk)!!.first)
            picture(window, name)
            if (mode == ThemeMode.Light) {
                window.click("storage")
                window.settle()
                window.click("row-Download")
                window.settle()
                assertTrue(window.shows("train-tickets.pdf"))
                picture(window, "files-folder")
            }
            model.release()
            window.dispose()
            host = null
            disk.deleteRecursively(place.toPath())
        }
    }

    private fun writePictures() {
        disk.createDirectories(at("Pictures"))
        for ((name, base64) in PICTURES) disk.write(at("Pictures/$name")) { write(Base64.decode(base64)) }
    }

    @Test
    fun aPictureIsShownInItsRow() = kpuiTest {
        val files = storage(samples = false)
        writePictures()
        val (window, model) = open(scale = 2f, storage = files)
        picture(window, "files-pictures")
        window.click("storage")
        window.settle()
        window.click("row-Pictures")
        window.settle()
        // The sky of the photo, in the corner of its row's tile that an icon would leave free.
        val row = window.boundsOf("row-Pictures/upright.jpg")
        val shown = window.render()
        val sky = (0 until 60).any { x ->
            val argb = shown.argb[((row.y + row.height / 2 - 12) * 2).toInt() * shown.width + ((row.x + x) * 2).toInt()]
            abs((argb shr 16 and 0xFF) - 120) < 12 && abs((argb shr 8 and 0xFF) - 190) < 12 && abs((argb and 0xFF) - 240) < 12
        }
        assertTrue(sky, "the photo is drawn in its row")
        picture(window, "files-pictures-folder")
        model.release()
    }

    @Test
    fun whatIsNoPictureHasNone() = runBlocking {
        // As a window does when it opens.
        installNativeImageDecoder()
        val files = storage(samples = false)
        writePictures()
        suspend fun size(path: String, width: Int = 20, height: Int = 20): Pair<Int, Int>? {
            val item = files.list(path.substringBeforeLast('/', "")).first { it.path == path }
            return files.preview(item)?.load(width, height)?.let { it.width to it.height }
        }
        // Scaled to cover the place, and the photo upright as it was taken.
        assertEquals(20 to 30, size("Pictures/upright.jpg"))
        assertEquals(30 to 20, size("Pictures/wide.webp"))
        assertEquals(20 to 20, size("Pictures/drawing.png"))
        assertEquals(20 to 20, size("Pictures/moving.gif"))
        assertEquals(64 to 96, size("Pictures/upright.jpg", 500, 500), "no larger than it is")
        // A name alone makes no picture, nor does one that was cut off after its first bytes.
        write("Pictures/letter.jpg", "Dear Anna, this is a letter")
        write("Pictures/empty.png", "")
        disk.write(at("Pictures/cut.png")) { write(Base64.decode(PICTURES.getValue("drawing.png")), 0, 30) }
        for (name in listOf("letter.jpg", "empty.png", "cut.png")) assertNull(size("Pictures/$name"), name)
        // Nothing is asked of what kpui does not read, so that its row keeps the icon of its kind.
        write("film.mp4", "x")
        write("drawing.svg", "x")
        for (item in files.list("")) assertNull(files.preview(item), item.path)
        // Nor is a picture shown that lies outside the storage.
        val outside = "$place-outside".toPath()
        disk.createDirectories(outside)
        disk.write(outside / "theirs.jpg") { write(Base64.decode(PICTURES.getValue("upright.jpg"))) }
        assertEquals(0, symlink("$outside/theirs.jpg", "$place/Pictures/theirs.jpg"))
        assertNull(size("Pictures/theirs.jpg"))
        // A file that was changed is another picture.
        val item = files.list("Pictures").first { it.name == "wide.webp" }
        assertEquals(files.preview(item)!!.key, files.preview(item.copy())!!.key)
        assertNotEquals(files.preview(item)!!.key, files.preview(item.copy(modified = item.modified + 1000))!!.key)
    }

    @Test
    fun foldersOpenAndSort() = kpuiTest {
        val (window, model) = open()
        window.click("storage")
        window.settle()
        assertEquals(FilesScreen.Folder(""), model.nav.top)
        assertTrue(window.shows("Download"))
        // The trash's folder is no folder of the user's.
        assertFalse(window.shows(TRASH_FOLDER))
        window.click("row-Download")
        window.settle()
        assertEquals(FilesScreen.Folder("Download"), model.nav.top)
        val names = { model.itemsOf(model.nav.top)!!.map { it.name } }
        assertEquals(listOf("holiday-photos.zip", "kpui-gallery.apk", "Rechnung_2026-11.pdf", "train-tickets.pdf"), names())
        // The sizes are those of the files, of which nothing was written, and the dates those they were given.
        model.sortBy(FileSort.Size)
        window.settle()
        assertEquals("holiday-photos.zip", names().first())
        assertEquals(154_000_000L, model.itemsOf(model.nav.top)!!.first().size)
        model.sortBy(FileSort.Date)
        assertEquals("Rechnung_2026-11.pdf", names().first())
        assertEquals(now - 3 * 3_600_000L, model.itemsOf(model.nav.top)!!.first().modified)
        // Hidden files show only when asked for.
        model.goTo("Movies")
        window.settle()
        assertTrue(window.shows("This folder is empty."))
        model.toggleHidden()
        window.settle()
        assertTrue(window.shows(".thumbnails"))
        model.release()
    }

    @Test
    fun aFileIsRenamedAndAFolderMade() = kpuiTest {
        val (window, model) = open()
        model.goTo("Documents")
        window.settle()
        model.rename(model.itemsOf(model.nav.top)!!.single { it.name == "Lebenslauf.docx" }, "CV 2026.docx")
        window.settle()
        assertTrue(isFile("Documents/CV 2026.docx"))
        assertFalse(disk.exists(at("Documents/Lebenslauf.docx")))
        assertTrue(window.shows("CV 2026.docx"))
        model.makeFolder("Documents", "Taxes")
        window.settle()
        assertTrue(disk.metadataOrNull(at("Documents/Taxes"))?.isDirectory == true)
        // A name that is taken is said, not overwritten; one that would lead elsewhere is refused.
        model.makeFolder("Documents", "Taxes")
        window.settle()
        assertEquals("“Taxes” is there already.", model.message)
        model.makeFolder("Documents", "../Elsewhere")
        window.settle()
        assertEquals("A name cannot contain “/”.", model.message)
        assertFalse(disk.exists(at("Elsewhere")))
        model.release()
    }

    @Test
    fun deletedFilesGoToTheTrashAndComeBack() = kpuiTest {
        val (window, model) = open()
        model.goTo("Download")
        window.settle()
        model.toggle("Download/train-tickets.pdf")
        model.toggle("Download/kpui-gallery.apk")
        window.settle()
        // At once: the trash keeps them, and the line at the foot puts them back.
        window.click("delete")
        window.settle()
        assertFalse(disk.exists(at("Download/train-tickets.pdf")))
        assertEquals(2, model.trash.size)
        // Kept as the JVM's app keeps it, which can have the same folder open: the content under an
        // id, and beside it when it went, whether it is a folder, its size and where it was.
        val kept = model.trash.single { it.name == "train-tickets.pdf" }
        assertEquals(96_000L, disk.metadataOrNull(at("$TRASH_FOLDER/${kept.id}"))?.size)
        assertEquals("${kept.trashed}\nfalse\n96000\nDownload/train-tickets.pdf\n", disk.read(at("$TRASH_FOLDER/${kept.id}.info")) { readUtf8() })
        window.clickText("Undo")
        window.settle()
        assertTrue(isFile("Download/train-tickets.pdf"))
        assertTrue(isFile("Download/kpui-gallery.apk"))
        assertEquals(0, model.trash.size)
        // A folder goes with all it holds, and comes back from the trash's screen.
        model.goTo("")
        window.settle()
        model.toggle("Documents")
        model.deleteSelection()
        window.settle()
        assertFalse(disk.exists(at("Documents")))
        model.openTrash()
        window.settle()
        assertTrue(window.shows("Documents"))
        window.click("restore-${model.trash.single().id}")
        window.settle()
        assertTrue(isFile("Documents/Notes/garden.md"))
        assertTrue(window.shows("The trash is empty."))
        // Emptying deletes for good, after a question.
        model.back()
        window.settle()
        model.toggle("Music")
        model.deleteSelection()
        model.openTrash()
        window.settle()
        window.click("empty-trash")
        window.settle()
        window.click("confirm-action")
        window.settle()
        assertTrue(model.trash.isEmpty())
        assertEquals(emptyList<Path>(), disk.list(at(TRASH_FOLDER)))
        assertFalse(disk.exists(at("Music")))
        model.release()
    }

    @Test
    fun filesAreCopiedAndMovedIntoAnotherFolder() = kpuiTest {
        val (window, model) = open()
        model.goTo("Download")
        window.settle()
        model.toggle("Download/train-tickets.pdf")
        model.takeSelection(move = false)
        window.settle()
        // Pasting where it came from makes a second file with a number, of the first one's date.
        window.click("paste")
        window.settle()
        assertTrue(isFile("Download/train-tickets (2).pdf"))
        assertEquals(disk.metadataOrNull(at("Download/train-tickets.pdf"))?.lastModifiedAtMillis, disk.metadataOrNull(at("Download/train-tickets (2).pdf"))?.lastModifiedAtMillis)
        model.toggle("Download/train-tickets (2).pdf")
        model.takeSelection(move = true)
        model.goTo("Documents")
        window.settle()
        window.click("paste")
        window.settle()
        assertFalse(disk.exists(at("Download/train-tickets (2).pdf")))
        assertTrue(isFile("Documents/train-tickets (2).pdf"))
        assertTrue(window.shows("1 item moved"))
        // A folder is copied with what it holds.
        model.goTo("")
        window.settle()
        model.toggle("Documents")
        model.takeSelection(move = false)
        model.goTo("Music")
        window.settle()
        window.click("paste")
        window.settle()
        assertTrue(isFile("Music/Documents/Notes/garden.md"))
        assertTrue(isFile("Documents/Notes/garden.md"))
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
        assertTrue(isFile("Documents/Notes/garden.md"))
        model.release()
    }

    @Test
    fun aZipIsUnpackedBesideItAndOneThatLeadsOutIsRefused() = runBlocking {
        val files = storage(samples = false)
        writeBytes("letters.zip", LETTERS_ZIP)
        assertEquals("letters", files.extract("letters.zip"))
        assertEquals("Grüße aus Wien\n".repeat(40), disk.read(at("letters/letters/one.txt")) { readUtf8() })
        assertEquals("two\n", disk.read(at("letters/two.txt")) { readUtf8() })
        // Again beside the first, under a name that is free.
        assertEquals("letters (2)", files.extract("letters.zip"))
        // "Zip slip": a file named ../evil.txt is not written beside the folder, and nothing else of its zip is.
        writeBytes("evil.zip", EVIL_ZIP)
        assertEquals("“evil.zip” holds a file outside its folder, so it was not unpacked", assertFailsWith<SaidException> { files.extract("evil.zip") }.message)
        assertEquals(listOf("evil.zip", "letters", "letters (2)", "letters.zip"), disk.list(place.toPath()).map { it.name })
        // What is no zip says so and leaves no folder.
        write("notes.zip", "no zip at all")
        assertEquals("“notes.zip” is no zip file this app can open", assertFailsWith<SaidException> { files.extract("notes.zip") }.message)
        assertFalse(disk.exists(at("notes")))
        // One that would hold too much is stopped, and what was unpacked of it goes.
        val few = LinuxFiles(place, io = Dispatchers.Unconfined, mostEntries = 2)
        assertEquals("“letters.zip” holds more than 2 files, too many to unpack", assertFailsWith<SaidException> { few.extract("letters.zip") }.message)
        assertFalse(disk.exists(at("letters (3)")))
        // So is one that would leave the disk too full: here all but nothing is free once it has begun.
        var asked = 0
        val full = LinuxFiles(place, io = Dispatchers.Unconfined, room = { if (asked++ == 0) 10_000_000L else 0L })
        assertEquals("“letters.zip” is too large: unpacked, it would leave too little free space", assertFailsWith<SaidException> { full.extract("letters.zip") }.message)
        assertFalse(disk.exists(at("letters (3)")))
    }

    // What is below [folder], with what the files hold.
    private fun held(folder: String): Map<String, String?> = disk.listRecursively(at(folder)).associate { found ->
        found.toString().removePrefix("$place/$folder/") to if (disk.metadata(found).isDirectory) null else disk.read(found) { readUtf8() }
    }

    @Test
    fun aSelectionIsPackedAndUnpacksAsItWas() = runBlocking {
        val files = storage(samples = false)
        write("Trips/Wien/Grüße.md", "Grüße aus Wien\n".repeat(200))
        write("Trips/Wien/empty.txt", "")
        write("Trips/packing list.txt", "socks")
        disk.createDirectory(at("Trips/Rom"))
        write("letter.txt", "Dear Anna")
        val times = at("letter.txt").let { disk.metadata(it).lastModifiedAtMillis!! / 1000 }
        // Into a folder that is packed itself: all of it is in the zip but the zip.
        assertEquals("Trips/all.zip", files.compress(listOf("Trips", "letter.txt"), "Trips", "all.zip"))
        assertTrue(disk.metadata(at("Trips/all.zip")).size!! < 1000, "the text was made smaller")
        assertEquals("Trips/all", files.extract("Trips/all.zip"))
        assertEquals(
            mapOf(
                "Trips" to null, "Trips/Rom" to null, "Trips/Wien" to null, "Trips/Wien/Grüße.md" to "Grüße aus Wien\n".repeat(200),
                "Trips/Wien/empty.txt" to "", "Trips/packing list.txt" to "socks", "letter.txt" to "Dear Anna",
            ),
            held("Trips/all"),
        )
        assertEquals(times, disk.metadata(at("Trips/all/letter.txt")).lastModifiedAtMillis!! / 1000)
        // A name that is taken gets a number, and the first zip is packed like any other file.
        assertEquals("Trips/all (2).zip", files.compress(listOf("Trips/all.zip"), "Trips", "all.zip"))
        assertEquals("Trips/all (2)", files.extract("Trips/all (2).zip"))
        assertTrue(isFile("Trips/all (2)/all.zip"))
    }

    @Test
    fun aZipHoldsNothingFromOutsideTheFolder() = runBlocking {
        val files = storage(samples = false)
        val outside = "$place-outside".toPath()
        disk.createDirectories(outside)
        disk.write(outside / "secret.txt") { writeUtf8("theirs") }
        write("mine/note.md", "mine")
        write("other/plan.md", "a plan")
        // Links out of the storage, to nothing, to a folder and a file of it, and two in which the way goes round.
        for ((to, link) in listOf(
            "$outside" to "mine/out", "$outside/secret.txt" to "mine/secret.txt", "$place/gone" to "mine/gone",
            "$place/other" to "mine/other", "$place/other/plan.md" to "mine/plan.md", "$place/mine" to "mine/round", "$place/mine" to "other/back",
        )) assertEquals(0, symlink(to, "$place/$link"))
        files.compress(listOf("mine"), "", "mine.zip")
        files.extract("mine.zip")
        assertEquals(
            mapOf("mine" to null, "mine/note.md" to "mine", "mine/other" to null, "mine/other/plan.md" to "a plan", "mine/plan.md" to "a plan"),
            held("mine (2)"),
        )
        // A link to the storage itself brings all of it, but not what was deleted.
        write("other/old.md", "deleted")
        files.trash("other/old.md", now)
        assertEquals(0, symlink(place, "$place/other/all"))
        files.compress(listOf("other"), "", "other.zip")
        files.extract("other.zip")
        assertEquals("mine", held("other (2)")["other/all/mine/note.md"])
        assertTrue(held("other (2)").keys.none { TRASH_FOLDER in it || "old.md" in it })
        for (made in listOf("other.zip", "other (2)", "other/all", TRASH_FOLDER)) disk.deleteRecursively(at(made))
        assertFailsWith<SaidException> { files.compress(listOf("mine/out"), "", "out.zip") }
        assertFailsWith<SaidException> { files.compress(listOf("mine"), "mine/out", "mine.zip") }
        assertEquals(listOf(outside / "secret.txt"), disk.list(outside))
        // A link that leads nowhere and a file that is gone are said to be; what programs talk through is nothing to wait for.
        for (gone in listOf("mine/gone", "lost.txt")) {
            assertTrue("no longer there" in assertFailsWith<SaidException> { files.compress(listOf(gone), "", "gone.zip") }.message!!)
        }
        assertEquals(0, mkfifo("$place/pipe", 0x1A4u))
        assertEquals("There is nothing in it that can be packed", assertFailsWith<SaidException> { files.compress(listOf("pipe"), "", "pipe.zip") }.message)
        assertEquals(listOf("mine", "mine (2)", "mine.zip", "other", "pipe"), disk.list(place.toPath()).map { it.name }, "no half of a zip is left")
    }

    @Test
    fun halfAZipIsNotLeft() = runBlocking {
        write("trip/a.txt", "a")
        write("trip/b.txt", "b")
        write("trip/c/d.txt", "d")
        // A file that may not be read, and a folder: a zip without them would look as if it held all.
        val file = refusing { function, path -> function == "source" && path.name == "b.txt" }
        assertFails { file.compress(listOf("trip"), "", "trip.zip") }
        val folder = refusing { function, path -> function.startsWith("list") && path.name == "c" }
        assertFails { folder.compress(listOf("trip"), "", "trip.zip") }
        assertEquals(listOf("trip"), disk.list(place.toPath()).map { it.name })
    }

    @Test
    fun aZipThatCannotBeUnpackedSaysWhatIsWrongWithIt() = runBlocking {
        val files = storage(samples = false)
        val noise = Random(7)
        for (n in 0 until 3) disk.write(at("$n.bin")) { write(noise.nextBytes(20_000)) }
        files.compress(listOf("0.bin", "1.bin", "2.bin"), "", "good.zip")
        val good = disk.read(at("good.zip")) { readByteArray() }
        suspend fun said(name: String, bytes: ByteArray): String {
            disk.write(at("$name.zip")) { write(bytes) }
            val failure = assertFailsWith<SaidException>(name) { files.extract("$name.zip") }
            assertFalse(disk.exists(at(name)), "$name leaves nothing behind")
            return failure.message!!
        }
        fun damaged(name: String) = "“$name.zip” is damaged and cannot be unpacked. If you can, download or copy it again"
        fun cut(name: String) = "“$name.zip” ends too early, a part of it is missing. If you can, download or copy it again"

        // The same zips, in the same words, as in the test of the JVM's.
        assertEquals(damaged("hole"), said("hole", good.copyOfRange(0, 30_000) + good.copyOfRange(33_000, good.size)))
        assertEquals(damaged("gone"), said("gone", good.copyOfRange(0, good.size / 3) + good.copyOfRange(good.size / 3 + 500, good.size)))
        assertEquals(damaged("changed"), said("changed", good.copyOf().also { for (i in 30_000 until 30_100) it[i] = 0 }))
        assertEquals(cut("half"), said("half", good.copyOf(good.size / 2)))
        fun names(name: String) = good.indices.filter { at -> name.indices.all { at + it < good.size && good[at + it] == name[it].code.toByte() } }
        val third = names("2.bin").first() - 30
        assertEquals(cut("two"), said("two", good.copyOf(third)))
        val list = names("0.bin").last() - 46
        assertEquals(damaged("less"), said("less", good.copyOf(third) + good.copyOfRange(list, good.size)))
        // A password and bzip2, by what the list says of the first file.
        assertEquals("“secret.zip” is locked with a password, and this app cannot unlock it", said("secret", good.copyOf().also { it[list + 8] = 1 }))
        assertEquals("“other.zip” is packed in a way this app does not know", said("other", good.copyOf().also { it[list + 10] = 12 }))

        assertEquals("good", files.extract("good.zip"))
        for (n in 0 until 3) assertEquals(disk.read(at("$n.bin")) { readByteString() }, disk.read(at("good/$n.bin")) { readByteString() })
    }

    @Test
    fun aNameThatReadsAsAPathElsewhereIsAName() = runBlocking {
        val files = storage(samples = false)
        // On Windows this would be a drive, and Okio takes it for one.
        assertEquals("B: bills", files.makeFolder("", "B: bills"))
        assertTrue(disk.metadata(at("B: bills")).isDirectory)
        write("letter.txt", "Dear Anna")
        assertEquals("a:b.txt", files.rename("letter.txt", "a:b.txt"))
        assertEquals("B: bills/a:b.txt", files.transfer("a:b.txt", "B: bills", move = false))
        assertEquals(listOf("B: bills", "a:b.txt"), files.list("").map { it.path })
        assertEquals(listOf("B: bills/a:b.txt"), files.list("B: bills").map { it.path })
        assertEquals(9, files.measure("B: bills").bytes)
        files.compress(listOf("B: bills", "a:b.txt"), "", "C: all.zip")
        assertEquals("C: all", files.extract("C: all.zip"))
        assertEquals(listOf("C: all/B: bills", "C: all/a:b.txt"), files.list("C: all").map { it.path })
        files.deleteForever(files.trash("C: all", now))
        assertEquals(listOf("B: bills", "C: all.zip", "a:b.txt"), files.list("").map { it.path })
    }

    @Test
    fun aFileThatHasNoPathInOkioIsNotTakenForAnother() = runBlocking {
        val files = storage(samples = false)
        write("sub/not/a/folder.txt", "another")
        val odd = fopen("$place/sub/not\\a\\folder.txt", "w")
        fputs("odd", odd)
        fclose(odd)
        assertEquals(listOf("sub/not"), files.list("sub").map { it.path })
        val said = assertFailsWith<SaidException> { files.trash("sub/not\\a\\folder.txt", now) }.message
        assertEquals("This app cannot open what has “\\” in its name", said)
        // Nor is it left out of a zip or a copy without a word.
        for (failure in listOf(
            assertFailsWith<SaidException> { files.compress(listOf("sub"), "", "sub.zip") },
            assertFailsWith<SaidException> { files.transfer("sub", "", move = false) },
        )) assertEquals("“sub” holds a file with “\\” in its name, which this app cannot read", failure.message)
        assertEquals(listOf("sub"), disk.list(place.toPath()).map { it.name })
        assertEquals("another", disk.read(at("sub/not/a/folder.txt")) { readUtf8() })
        assertEquals(0, remove("$place/sub/not\\a\\folder.txt"))
    }

    @Test
    fun aLinkThatLeadsOutOfTheFolderIsNotFollowed() = runBlocking {
        val files = storage(samples = false)
        // Beside the folder, under a name that begins like its own.
        val outside = "$place-outside".toPath()
        disk.createDirectories(outside)
        disk.write(outside / "secret.txt") { writeUtf8("theirs") }
        write("inside/note.md", "mine")
        assertEquals(0, symlink(outside.toString(), "$place/out"))
        assertEquals(0, symlink("$place/inside", "$place/in"))
        assertEquals("This place is outside the storage the app shows", assertFailsWith<SaidException> { files.list("out") }.message)
        assertFailsWith<SaidException> { files.list("../..") }
        assertFailsWith<SaidException> { files.list("../${outside.name}") }
        assertFailsWith<SaidException> { files.trash("out/secret.txt", now) }
        assertFailsWith<SaidException> { files.makeFolder("out", "new") }
        assertFailsWith<SaidException> { files.transfer("inside/note.md", "out", move = false) }
        // Nor is a file put back through it, into a folder that would first be made there.
        val trashed = files.trash("inside/note.md", now)
        assertFailsWith<SaidException> { files.restore(trashed.copy(from = "out/deep/note.md")) }
        assertEquals(listOf(outside / "secret.txt"), disk.list(outside))
        assertEquals("inside/note.md", files.restore(trashed))
        // A link that stays inside is the folder it leads to.
        assertEquals(listOf("in/note.md"), files.list("in").map { it.path })
        // A folder that is not there is said to be gone, not to be outside.
        val gone = assertFailsWith<SaidException> { LinuxFiles("$place/nowhere", io = Dispatchers.Unconfined).list("") }
        assertTrue("no longer there" in gone.message!!, gone.message)
        // The walk for the search and for a folder's size goes through no link, so it cannot go round.
        assertEquals(0, symlink(place, "$place/inside/round"))
        assertEquals(listOf("inside/note.md"), files.all().map { it.path })
        assertEquals(1, files.measure("").files)
    }

    @Test
    fun aFolderThatIsGoneSaysSoInsteadOfEmpty() = kpuiTest {
        val (window, model) = open()
        model.goTo("Documents")
        window.settle()
        assertFalse(window.shows("This folder is no longer there."))
        disk.deleteRecursively(at("Documents"))
        model.refresh()
        window.settle()
        assertTrue(window.shows("This folder is no longer there."))
        assertFalse(window.shows("This folder is empty."))
        // Made anew it is empty, and says that.
        disk.createDirectory(at("Documents"))
        model.refresh()
        window.settle()
        assertTrue(window.shows("This folder is empty."))
        model.release()
    }

    @Test
    fun aCopyThatFailsLeavesNoHalfBehind() = runBlocking {
        val files = storage(samples = false)
        write("trip/a.txt", "a")
        // A link to nothing cannot be copied, as a file cannot for which the room ran out.
        assertEquals(0, symlink("$place/gone", "$place/trip/b.txt"))
        disk.createDirectory(at("into"))
        assertFails { files.transfer("trip", "into", move = false) }
        assertEquals(emptyList<Path>(), disk.list(at("into")))
        assertTrue(isFile("trip/a.txt"), "what was to be copied stays")
    }

    // -----------------------------------------------------------------------------------------
    // A trash that cannot take a file
    // -----------------------------------------------------------------------------------------

    // The disk, but one that fails where [refuse] says so by the name of Okio's function and the
    // path it is given: a full storage, a file that may not be read, a trash on another storage.
    private class Refusing(private val refuse: (function: String, path: Path) -> Boolean) : ForwardingFileSystem(FileSystem.SYSTEM) {
        override fun onPathParameter(path: Path, functionName: String, parameterName: String): Path {
            if (refuse(functionName, path)) throw IOException("$functionName is refused for $path")
            return path
        }
    }

    private fun inTrash(path: Path) = "/$TRASH_FOLDER" in path.toString()

    private fun refusing(refuse: (function: String, path: Path) -> Boolean) =
        LinuxFiles(place, io = Dispatchers.Unconfined, files = Refusing(refuse))

    // A folder for a trash on another storage, into which nothing can be renamed: it is copied
    // there, and then deleted from its place as far as that goes.
    private fun trip() {
        write("Trip/Photos/beach.jpg", "beach")
        write("Trip/plan.txt", "plan")
    }

    @Test
    fun aFileTheTrashCannotRecordStaysWhereItIs() = runBlocking {
        write("letter.txt", "Dear Anna")
        // The record is refused, as on a full storage, where a rename still works.
        val files = refusing { function, path -> function == "sink" && path.name.endsWith(".info") }
        val e = assertFailsWith<SaidException> { files.trash("letter.txt", now) }
        assertTrue("was not deleted" in e.message!!, e.message)
        assertEquals("Dear Anna", disk.read(at("letter.txt")) { readUtf8() })
        assertEquals(emptyList<TrashedFile>(), files.trashed())
        assertEquals(emptyList<Path>(), disk.list(at(TRASH_FOLDER)))
    }

    @Test
    fun aFolderDeletedOnlyInPartIsWholeInTheTrash() = runBlocking {
        trip()
        val files = refusing { function, path -> function == "atomicMove" || function == "delete" && path.name == "plan.txt" && !inTrash(path) }
        val e = assertFailsWith<SaidException> { files.trash("Trip", now) }
        assertTrue("is in the trash" in e.message!!, e.message)
        assertFalse(disk.exists(at("Trip/Photos")), "this one could be deleted")
        assertTrue(isFile("Trip/plan.txt"))
        val trashed = files.trashed().single()
        assertEquals("Trip", trashed.from)
        assertEquals("beach", disk.read(at("$TRASH_FOLDER/${trashed.id}/Photos/beach.jpg")) { readUtf8() })
        assertEquals("plan", disk.read(at("$TRASH_FOLDER/${trashed.id}/plan.txt")) { readUtf8() })
    }

    @Test
    fun aFolderThatCannotBeDeletedIsNotInTheTrashToo() = runBlocking {
        trip()
        val files = refusing { function, path -> function == "atomicMove" || function == "delete" && !inTrash(path) }
        assertEquals("Could not delete “Trip”", assertFailsWith<SaidException> { files.trash("Trip", now) }.message)
        assertEquals("beach", disk.read(at("Trip/Photos/beach.jpg")) { readUtf8() })
        assertEquals("plan", disk.read(at("Trip/plan.txt")) { readUtf8() })
        assertEquals(emptyList<Path>(), disk.list(at(TRASH_FOLDER)), "no copy and no record is left")
    }

    @Test
    fun halfACopyIsNotLeftInTheTrash() = runBlocking {
        trip()
        val files = refusing { function, path -> function == "atomicMove" || function == "source" && path.name == "beach.jpg" }
        assertFails { files.trash("Trip", now) }
        assertEquals("beach", disk.read(at("Trip/Photos/beach.jpg")) { readUtf8() })
        assertEquals("plan", disk.read(at("Trip/plan.txt")) { readUtf8() })
        assertEquals(emptyList<Path>(), disk.list(at(TRASH_FOLDER)))
    }

    @Test
    fun theDiskSaysItsRoom() = runBlocking {
        val space = storage(samples = false).space()!!
        assertTrue(space.total > 0 && space.free in 0..space.total, "$space")
    }

    @Test
    fun whatADesktopWouldStartIsNotHandedToIt() {
        val shown = ArrayList<String>()
        val opens = OpensFiles(place) { shown += it; true }
        fun file(name: String, program: Boolean = false): FileItem {
            write(name, "x")
            chmod("$place/$name", if (program) 0x1EDu else 0x1A4u)
            return FileItem(name, folder = false, size = 1, modified = now)
        }
        for (name in listOf("kpui-gallery.apk", "tool.jar", "install.sh", "Setup.EXE", "app.AppImage", "launcher.desktop")) {
            assertFalse(opens.open(file(name)), name)
        }
        assertFalse(opens.open(file("backup", program = true)), "a program without an ending")
        assertEquals(emptyList<String>(), shown)
        for (name in listOf("photo.jpg", "report.pdf", "notes.md", "README")) assertTrue(opens.open(file(name)), name)
        // A photo on a disk that marks every file as a program is still a photo.
        assertTrue(opens.open(file("marked.jpg", program = true)))
        assertEquals(listOf("photo.jpg", "report.pdf", "notes.md", "README", "marked.jpg").map { "$place/$it" }, shown)
    }

    // For looking at, in examples/apps-native/build/apps/.
    private fun picture(host: HeadlessWindow, name: String) {
        mkdir("build", 0x1FFu)
        mkdir("build/apps", 0x1FFu)
        assertTrue(host.screenshot("build/apps/$name.png"))
    }

    private companion object {
        // A photo taken upright, which the file holds lying on its side, and three drawings, as Python's Pillow wrote them.
        val PICTURES = mapOf(
            "upright.jpg" to "/9j/4AAQSkZJRgABAQAAAQABAAD/4QAiRXhpZgAATU0AKgAAAAgAAQESAAMAAAABAAYAAAAAAAD/2wBDAAoHBwgHBgoICAgLCgoLDhgQDg0NDh0VFhEYIx8lJCIfIiEmKzcvJik0KSEiMEExNDk7Pj4+JS5ESUM8SDc9Pjv/2wBDAQoLCw4NDhwQEBw7KCIoOzs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozv/wAARCABAAGADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDpqKKkt7eS5k2Rj6k9BXtznGEXKTskeDGLk7R3I6K1E0hAPnlYn/ZGKVtIiI+WVwffBrzHnGEvbm/Bnb/Z+Ite34mVRU91ZyWpG7DKejCoK9KnVhVipwd0zjnCUJcslZhUF1eQWUJluJAi9vU+wHemajPcW1m8ttB50i/w56D1x3+lcNc3c95MZriQu59eg9h6VhiMR7LRLUSVzR1TxBPfZihzDAeCAfmb6n+lZNFFeROcpu8maWCiiipA9IqxZ3ZtJCdu5W6iq9Fe/VpQqwcJq6ZMJypyUo7o201G1cf6zafRhilbULVR/rQfoM1h0V47yLD3vzP8P8j0P7TrW2Rcvr77SAiKQgOeepqnRRXrUKFOhBU6asjgqVZVZc0twrA1rw+LjddWSgS9XjHR/ce/8636ztS1q200FWPmTdolPP4+lOtGm4e/sQr9DiCCpIIIIOCD2oqe9u5L66e4lVFZuyDAqCvCdr6GgUUUUgPSKKKK+kMgooooAKZJIkMbSSuqIoyWY4AolZ0iZo4/McDKrnGT6Zrh9Tv7y8uGW7ymw8RYwE/D+tc9euqS21Glc09U8TNJmGwyi9DKRyfoO31rnySxJJJJ5JPeiivHqVZVHeTNErBRRRWYBRRRQB6RRRRX0hkFFFFABWfqekW+px/N8kwHyyAc/Q+orQoqZRUlaQHn97Y3FhOYrhMH+Fh0YeoNV69CurSC9gMNxGHQ/mD6g9q4/VdFn01i4zJbk8SAdPY+leRXwrp+9HVGidzNooorkGFFFFAH/9k=",
            "wide.webp" to "UklGRnIBAABXRUJQVlA4IGYBAAAwCgCdASpgAEAAPrVSnUqnJSKhrrXacOAWiUAZv0AoAcdOxhhf4tkCmCjsWpLu/KZ9KeBckqPJ/kzRT2DQHHcOERGt0oLq4K1gzM5vZSYkbAI8RUUTYBf/JPAA/u89b4r5VayCrxQ3f7G7gvQUDF6uSh1Zednnuz2UNVDkWaiUo/eS0LYNud6mZrY9Yod+pl2wm32K15TLKYje08tYP2u4iZTDvBB1H6BrLrOTWrMHMlPvAmUcj8HdFQN4xc+W0uSk/ZsHmFsHCVeXCANgknSvuG/hZef/hvkjFus5IsivIu7H81mjGpAGmgyXEgAup6MM0ViS8V4MQMObZ74VTpSBryq/FOiXmX6pUCq3aqbZukWuzaxKkneDbV8vCRVFkV6Fh+QSQHLM/E/JNOLcdU5HAaIwqK0iN6jHIB7CiHw1UgnC6gKQW5TGqr2jlCw6QqMvzxP16qKLHCQrGwBlu8VbNCfAAAAA",
            "drawing.png" to "iVBORw0KGgoAAAANSUhEUgAAADAAAAAwBAMAAAClLOS0AAAAMFBMVEXs9P7n8P7o7vzm6/rm6/nm6vnm6fjk6fnj5fbSss76eXm/irO1cKBcXMlaWshRUcWaKyOmAAABkklEQVR4nM2TMWvbQBiGn7soRYO5imzG2DUu7lgKHoIHuyZzS0xwshhKunkq/SMttGCT9j8YQigUQ4aQKUtSkqEeexZup2As0kI8VNdBUhzL0lDIkJuO77n33vc7vhMVkpdMqf8PkClg5W8pGeQeHD4DsOKCkw/+mzwgYnGfVh2GF3rpKvnVgcejZQ8hgNUEYASAWDbPbwPCJMW9cYt56BTg7kdGcYUBTIKHnwdm9TmQpTBuTsPxLY/caSPY/Hw/vTzQRG9lXXzbzASkcCQbOmpQVjvltncEwLjFGZHi+aer0SyShMsCrN5wqpxIEgWvQC3/1sOLSSRYe1sjUOV2GEw2AiCzPeWAcHe+BKD2sQhIaoNdD+YSq/fOBcT65PMjByB0kbmXr+ymRlY79aAeSmqD1+O+C8IemhDgzTYz1vnwoVF2U8tuIaqjyu2NbLeAGPddhK9vAN71i19/tINRdlNO53XUk9b3qQNi3HfF5Ha7nl/0AIyyF4FZ+xFGP18E8xMqZa7E77SB89OAuItfe6/BPyVRddvVP9CVAAAAAElFTkSuQmCC",
            "moving.gif" to "R0lGODdhMAAwAIMAAPb24erq12dhgEg9cEY8bkY8bUU8bTw1YSEgPx8ePR4ePR4ePB4eOx0eOxwdOhUVNSwAAAAAMAAwAEAI/wAXCBxIsKDBgwgTKly4EMGDAwEARJzIYEEChhgVJnCAYGKAiQ8QMNyIwMAAAwRSqjR5YKOCjBYTqpxJs6ZNlgkSHBhgc+WAAw4E9hxKtChRmEgFinSQQGTSpwJJTgRAFaTTjAo4DvjpMiOCrwguJtyo86RRny0dvCSYoIGDnSd/Bi14tq5dmjzv6q0Lta9fqA4FfAxwIORfmAkeTK0KQIDhww0VS6Q62fFVmFkdNIDp8IBgAQ4vLyS7E21XyAQVuIVbgChOtRo5Hth8sKTZva/XcjSJEu1coXt7mrxdlKWD4MiTK1/O3C7q59ALio3u9cECh4+pIwxMWWJh0dqvP4UQMJmx5fADpZafHCB7ePURGbcHT517/MkF3KPvfD8AAqZPZYXAAf+txRB2DzzAUVJtvcVTbuhFJRtxBEBInYAEUDiThRq51eECO7VmFIcG7SbXQSb2ZheHJJWWknEFbaUiblxt5qCGFZ4IHHMs7TTjTSc2hxxLQiYnYpFIJqnkkkw2iWRAADs=",
        )

        // letters/, letters/one.txt (forty lines, packed) and two.txt, as Python's zipfile wrote them.
        const val LETTERS_ZIP = "504b0304140000000000c04b815d000000000000000000000000080000006c6574746572732f504b0304140000000800c04b815d613b60141b000000a80200000f0000006c6574746572732f6f6e652e747874732f3abce7f0fc5485c4d26285f0ccd43c2ef751815181c1270000504b0304140000000800c04b815d7408179606000000040000000700000074776f2e7478742b29cfe70200504b01021403140000000000c04b815d000000000000000000000000080000000000000000000000ed41000000006c6574746572732f504b01021403140000000800c04b815d613b60141b000000a80200000f0000000000000000000000a481260000006c6574746572732f6f6e652e747874504b01021403140000000800c04b815d740817960600000004000000070000000000000000000000a4816e00000074776f2e747874504b05060000000003000300a8000000990000000000"

        // One file, named ../evil.txt.
        const val EVIL_ZIP = "504b0304140000000800c04b815d1ec7bdbb06000000040000000b0000002e2e2f6576696c2e747874cb2f2de10200504b01021403140000000800c04b815d1ec7bdbb06000000040000000b0000000000000000000000a481000000002e2e2f6576696c2e747874504b05060000000001000100390000002f0000000000"
    }
}
