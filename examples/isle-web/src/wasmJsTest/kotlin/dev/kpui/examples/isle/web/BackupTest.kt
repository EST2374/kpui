package dev.kpui.examples.isle.web

import dev.kpui.CalendarDate
import dev.kpui.Kpui
import dev.kpui.PickedFile
import dev.kpui.SettingsStore
import dev.kpui.clickText
import dev.kpui.dropFiles
import dev.kpui.shows
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.notes.Note
import dev.kpui.examples.apps.notes.SampleNotes
import dev.kpui.examples.apps.notes.Shelf
import dev.kpui.web.BrowserRenderer
import dev.kpui.web.BrowserStorage
import dev.kpui.web.BrowserWindow
import java.io.File
import java.io.IOException
import java.util.TimeZone
import java.util.zip.ZipInputStream
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the page keeps goes into a file and comes back from it. */
class BackupTest {
    private val home = File(KeptFiles.FOLDER)
    private var file: Pair<String, ByteArray>? = null

    private suspend fun empty() {
        KeptFiles.load()
        home.deleteRecursively()
        KeptFiles.putAway()
    }

    // What the browser has, not only the page's memory.
    private suspend fun loadAgain() {
        File.keeper = null
        home.deleteRecursively()
        KeptFiles.load()
    }

    private fun model() = BackupModel(SettingsStore.inMemory()) { name, bytes -> file = name to bytes }

    private fun picked(bytes: ByteArray, name: String = "a.zip") = PickedFile(name, bytes.size.toLong()) { bytes }

    @Test
    fun whatWasSavedComesBackInAnotherBrowser() = runTest {
        empty()
        BrowserStorage.install(APP)
        val settings = Kpui.settings("backuptest")
        keptNotes(settings)
        keptContacts()
        keptCalendars(20_811L)
        val notes = keptNotes(settings)
        notes.write(Note("Größe.md", "# 東京 😀", 1_700_000_000_000L))
        settings["over/there"] = "line\none \"two\""
        val model = model()
        val content = model.here.content
        assertTrue(content.startsWith("${SampleNotes.notes.size + 1} notes, ") && content.endsWith(", ${SampleContacts.defaults.size} contacts"), content)
        model.save()
        assertTrue(Regex("kpui-backup-20\\d\\d-\\d\\d-\\d\\d\\.zip").matches(file!!.first), file!!.first)
        assertNotNull(model.saved)

        // Another browser, with something in it already.
        empty()
        settings["over/there"] = null
        settings["pinned"] = "other"
        settings["mine"] = "1"
        File(home, "notes").mkdirs()
        File(home, "notes/other.md").writeText("other")
        File(home, "calendars/only-here").mkdirs()
        File(home, "calendars/only-here/displayname").writeText("Only here")
        val there = model()
        assertEquals("1 note", there.here.content)
        there.read(picked(file!!.second))
        assertNull(there.problem)
        assertEquals(content, there.picked!!.content)
        assertTrue(File(home, "notes/other.md").exists(), "nothing changes before the yes")
        there.replace(there.picked!!)
        loadAgain()
        assertEquals(content, Backup.ofPage(0).content)
        assertEquals(listOf(Note("Größe.md", "# 東京 😀", 1_700_000_000_000L)), keptNotes(settings).load(Shelf.Notes).filter { it.name.startsWith("G") })
        assertEquals(SampleNotes.trash.size, keptNotes(settings).load(Shelf.Trash).size)
        assertEquals("line\none \"two\"", settings["over/there"])
        assertEquals(SampleNotes.pinned, settings["pinned"])
        assertNull(settings["mine"])
        assertTrue(!File(home, "calendars/only-here").exists())

        // And back to what was there.
        there.undo()
        loadAgain()
        assertEquals("1 note", Backup.ofPage(0).content)
        assertEquals("Only here", File(home, "calendars/only-here/displayname").readText())
        assertEquals("other", settings["pinned"])
        assertEquals("1", settings["mine"])
        assertNull(settings["over/there"])
        for (key in listOf("pinned", "mine")) settings[key] = null
    }

    @Test
    fun thePageAsksBeforeItReplacesAndTakesItBack() = runTest {
        empty()
        File(home, "notes").mkdirs()
        File(home, "notes/a.md").writeText("here")
        val model = model()
        makeCanvas("backup-test")
        val host = BrowserWindow.open("backup-test", loadFonts("/kpui-page/"), renderer = BrowserRenderer.Cpu) { BackupView(model) }
        val window = host.window
        // A busy machine takes longer over a frame and over the page's store, so this waits for the thing itself,
        // ten seconds at most, and not for a time that is usually enough.
        suspend fun until(what: suspend () -> Boolean): Boolean {
            repeat(100) {
                if (what()) return true
                pause(100).await<JsAny?>()
            }
            return what()
        }
        suspend fun paths() = Backup.ofPage(0).files.map { it.path }
        suspend fun files(expected: List<String>): List<String> {
            pause(300).await<JsAny?>()
            until { paths() == expected }
            return paths()
        }
        suspend fun count(expected: Int): Int {
            pause(300).await<JsAny?>()
            until { paths().size == expected }
            return paths().size
        }
        suspend fun press(button: String) {
            assertTrue(until { window.shows("Replace what is here?") })
            // Until it has come in.
            pause(600).await<JsAny?>()
            window.clickText(button)
        }
        suspend fun pickAndPress(button: String) {
            model.read(picked(Backup(5L, listOf(Backup.Kept("notes/b.md", ByteArray(3), 5L), Backup.Kept("notes/c.md", ByteArray(3), 5L)), emptyMap()).zip()))
            press(button)
        }
        try {
            pickAndPress("Cancel")
            assertEquals(listOf("notes/a.md"), files(listOf("notes/a.md")))
            pickAndPress("Replace")
            assertEquals(listOf("notes/b.md", "notes/c.md"), files(listOf("notes/b.md", "notes/c.md")))
            assertTrue(until { window.shows("2 notes") })
            window.clickText("Undo")
            assertEquals(listOf("notes/a.md"), files(listOf("notes/a.md")))
            assertTrue(until { !window.shows("Undo") })

            // Not once something else was written since.
            pickAndPress("Replace")
            assertEquals(2, count(2))
            otherPageWrites("kpui-isle-files", File(home, "notes/d.md").path, "later")
            assertEquals(3, count(3))
            assertTrue(until { !window.shows("Undo") })

            // Dropped onto the page it asks as well.
            window.dropFiles("page", files = listOf(picked(Backup(5L, listOf(Backup.Kept("notes/e.md", ByteArray(3), 5L)), emptyMap()).zip())))
            press("Replace")
            assertEquals(listOf("notes/e.md"), files(listOf("notes/e.md")))
        } finally {
            host.close()
            removeCanvas("backup-test")
        }
    }

    @Test
    fun aBackupThatWasUnpackedAndPackedAgainIsRead() = runTest {
        val backup = Backup.read(Base64.decode(PACKED_AGAIN))
        assertEquals(1_700_000_000_000L, backup.made)
        // Not the readme beside it, and only settings that are texts with a store.
        assertEquals(setOf("notes/Größe.md", "notes/.trash/old.md", "calendars/home/displayname"), backup.files.map { it.path }.toSet())
        assertEquals(mapOf("notes/pinned" to "a"), backup.settings)
        val note = backup.files.first { it.path == "notes/Größe.md" }
        assertEquals("# Hello\n".repeat(40), note.bytes.decodeToString())
        assertEquals(1_600_000_000_000L, note.modified)
        assertEquals("1 note", backup.content)
    }

    @Test
    fun nothingLeavesTheFolders() = runTest {
        val files = Backup.read(Base64.decode(STRANGE_NAMES)).files
        assertEquals(listOf("notes/ok.md"), files.map { it.path })
        // The archive has the wall clock's time alone.
        val wall = CalendarDate(2026, 7, 1).epochDay * 86_400_000 + (12 * 3600 + 30 * 60 + 10) * 1000
        assertEquals(wall - TimeZone.getDefault().getOffset(wall), files.single().modified)
    }

    @Test
    fun saysWhyAFileIsNoBackup() = runTest {
        empty()
        assertEquals("nothing", Backup.ofPage(0).content)
        val good = Backup(5L, listOf(Backup.Kept("notes/a.md", ByteArray(50) { 'a'.code.toByte() }, 5_000L)), emptyMap()).zip()
        suspend fun reason(bytes: ByteArray) = assertFailsWith<IOException> { Backup.read(bytes) }.message
        assertEquals("It is no ZIP file.", reason("Hello, this is a letter and no archive".encodeToByteArray()))
        assertEquals("It is no ZIP file.", reason(ByteArray(0)))
        assertEquals("It is protected by a password.", reason(Base64.decode(WITH_PASSWORD)))
        for (end in good.indices) assertFailsWith<IOException>("cut at $end") { Backup.read(good.copyOf(end)) }
        val at = good.decodeToString().indexOf("aaaa")
        assertEquals("It is damaged.", reason(good.copyOf().also { it[at] = 0 }))
        val packed = Base64.decode(PACKED_AGAIN)
        // Whatever is wrong in it, an answer in words and no crash.
        for (i in packed.indices step 3) {
            try {
                Backup.read(packed.copyOf().also { it[i] = (it[i].toInt() xor 0x55).toByte() })
            } catch (e: IOException) {
                assertNotNull(e.message)
            }
        }

        val model = model()
        model.read(picked("Hello, this is a letter and no archive".encodeToByteArray(), "letter.txt"))
        assertEquals("letter.txt cannot be brought back. It is no ZIP file.", model.problem)
        assertNull(model.picked)
        model.read(PickedFile("film.mp4", 9_000_000_000L) { error("not read") })
        assertEquals("film.mp4 cannot be brought back. It is too large.", model.problem)
        model.read(picked(good))
        assertNull(model.problem)
        assertEquals("1 note", model.picked!!.content)
        model.leave()
        assertNull(model.picked)
        assertEquals(0, Backup.ofPage(0).files.size)
    }

    @Test
    fun theArchiveIsOneForOtherPrograms() = runTest {
        val made = 1_760_000_001_000L
        val zip = Backup(made, listOf(Backup.Kept("notes/a.md", "Hi".encodeToByteArray(), made)), mapOf("s/k" to "v")).zip()
        // By the stand-in for Java's class, which reads from the front, as [unzip] does from the end.
        ZipInputStream(java.io.ByteArrayInputStream(zip)).use {
            assertEquals("kpui-backup.json", it.nextEntry!!.name)
            val entry = it.nextEntry!!
            assertEquals("notes/a.md" to made, entry.name to entry.time)
        }
        val again = Backup.read(zip)
        assertEquals(made, again.made)
        assertEquals(mapOf("s/k" to "v"), again.settings)
        assertContentEquals("Hi".encodeToByteArray(), again.files.single().bytes)
    }

    @Test
    fun whatCannotBeKeptChangesNothing() = runTest {
        empty()
        File(home, "notes").mkdirs()
        File(home, "notes/a.md").writeText("here")
        KeptFiles.putAway()
        val model = model()
        model.read(picked(Backup(5L, listOf(Backup.Kept("notes/b.md", ByteArray(3), 5L)), emptyMap()).zip()))
        breakStorage(true)
        try {
            model.replace(model.picked!!)
        } finally {
            breakStorage(false)
        }
        assertEquals("The browser could not keep it, so nothing changed. full", model.problem)
        assertNull(model.before)
        assertEquals(listOf("notes/a.md"), Backup.ofPage(0).files.map { it.path })
        KeptFiles.putAway()
        loadAgain()
        assertEquals(listOf("notes/a.md"), Backup.ofPage(0).files.map { it.path })
    }
}

private fun makeCanvas(id: String) {
    js(
        """{
            const box = document.createElement('div');
            box.style.cssText = 'position: fixed; left: 0; top: 0; width: 440px; height: 700px;';
            const canvas = document.createElement('canvas');
            canvas.id = id;
            canvas.style.cssText = 'display: block; width: 100%; height: 100%;';
            box.appendChild(canvas);
            document.body.appendChild(box);
        }""",
    )
}

private fun removeCanvas(id: String) { js("document.getElementById(id).parentElement.remove()") }

/** Has the page's database refuse to write, as a full disk does. */
private fun breakStorage(broken: Boolean) {
    js(
        """{
            const base = globalThis.kpuiFiles.base;
            if (broken) base.transaction = () => { throw new Error('full'); }; else delete base.transaction;
        }""",
    )
}

// A backup that was unpacked, given a file more and packed by Info-ZIP's `zip -r`, compressed and in a folder.
private const val PACKED_AGAIN =
    "UEsDBAoAAAAAAFRjLVGT06hpBAAAAAQAAAASABwAbXkgY29weS9yZWFkbWUudHh0VVQJAAMAEF5f8KYta3V4CwABBAAAAAAEAAAAAG1pbmVQSwMEFAAAAAgAVGMtUenp2vVeAAAAegAAABgAHABteS" +
        "Bjb3B5L2twdWktYmFja3VwLmpzb25VVAkAAwAQXl/wpi1rdXgLAAEEAAAAAAQAAAAARcpBCoAwDATAr0jOQhUPgr+JbZCipmJqUUr/btSDe1pmN0OiXXxgGKq2rmBFR0/tmz/KQjF6nkSnDBwiidk8" +
        "MzkFQNDHiHY+NiOYPmwftLgQO9zNqdQpBPeOF5RyA1BLAwQKAAAAAABUYy1R5dRdPwMAAAADAAAAGwAcAG15IGNvcHkvbm90ZXMvLnRyYXNoL29sZC5tZFVUCQADABBeX/CmLWt1eAsAAQQAAAAABA" +
        "AAAABvbGRQSwMEFAAAAAgAVGMtUbBOiTgOAAAAQAEAABgAHABteSBjb3B5L25vdGVzL0dyw7bDn2UubWRVVAkAAwAQXl/wpi1rdXgLAAEEAAAAAAQAAAAAU1bwSM3JyedSHqXJogFQSwMECgAAAAAA" +
        "VGMtUU8ttHUFAAAABQAAACIAHABteSBjb3B5L2NhbGVuZGFycy9ob21lL2Rpc3BsYXluYW1lVVQJAAMAEF5f8KYta3V4CwABBAAAAAAEAAAAAEhvbWUKUEsBAh4DCgAAAAAAVGMtUZPTqGkEAAAABA" +
        "AAABIAGAAAAAAAAQAAAKSBAAAAAG15IGNvcHkvcmVhZG1lLnR4dFVUBQADABBeX3V4CwABBAAAAAAEAAAAAFBLAQIeAxQAAAAIAFRjLVHp6dr1XgAAAHoAAAAYABgAAAAAAAEAAACkgVAAAABteSBj" +
        "b3B5L2twdWktYmFja3VwLmpzb25VVAUAAwAQXl91eAsAAQQAAAAABAAAAABQSwECHgMKAAAAAABUYy1R5dRdPwMAAAADAAAAGwAYAAAAAAABAAAApIEAAQAAbXkgY29weS9ub3Rlcy8udHJhc2gvb2" +
        "xkLm1kVVQFAAMAEF5fdXgLAAEEAAAAAAQAAAAAUEsBAh4DFAAAAAgAVGMtUbBOiTgOAAAAQAEAABgAGAAAAAAAAQAAAKSBWAEAAG15IGNvcHkvbm90ZXMvR3LDtsOfZS5tZFVUBQADABBeX3V4CwAB" +
        "BAAAAAAEAAAAAFBLAQIeAwoAAAAAAFRjLVFPLbR1BQAAAAUAAAAiABgAAAAAAAEAAACkgbgBAABteSBjb3B5L2NhbGVuZGFycy9ob21lL2Rpc3BsYXluYW1lVVQFAAMAEF5fdXgLAAEEAAAAAAQAAA" +
        "AAUEsFBgAAAAAFAAUA3QEAABkCAAAAAA=="

// A text packed by `zip -P`.
private const val WITH_PASSWORD =
    "UEsDBAoACQAAAFRjLVGT06hpEAAAAAQAAAAKABwAcmVhZG1lLnR4dFVUCQADABBeX/CmLWt1eAsAAQQAAAAABAAAAADWcr9xU6Xbl1jJhR6JsI75UEsHCJPTqGkQAAAABAAAAFBLAQIeAwoACQAAAF" +
        "RjLVGT06hpEAAAAAQAAAAKABgAAAAAAAEAAACkgQAAAAByZWFkbWUudHh0VVQFAAMAEF5fdXgLAAEEAAAAAAQAAAAAUEsFBgAAAAABAAEAUAAAAGQAAAAAAA=="

// Made by Python, with names that lead out of the folder.
private const val STRANGE_NAMES =
    "UEsDBBQAAAAAAMVj4Vxr8+PWFgAAABYAAAAQAAAAa3B1aS1iYWNrdXAuanNvbnsidmVyc2lvbiI6MSwibWFkZSI6NX1QSwMEFAAAAAAAxWPhXIMW3IwBAAAAAQAAABAAAABub3Rlcy8uLi8uLi94Lm" +
        "1keFBLAwQUAAAAAADFY+FcgxbcjAEAAAABAAAADQAAAC9ub3Rlcy9hYnMubWR4UEsDBBQAAAAAAMVj4VyDFtyMAQAAAAEAAAALAAAAbm90ZXMvL2UubWR4UEsDBBQAAAAAAMVj4VyDFtyMAQAAAAEA" +
        "AAAKAAAAb3RoZXIveC5tZHhQSwMEFAAAAAAAxWPhXIMW3IwBAAAAAQAAAAsAAABub3Rlcy9vay5tZHhQSwMEFAAAAAAAxWPhXIMW3IwBAAAAAQAAAAwAAABub3Rlcy9hXGIubWR4UEsBAhQDFAAAAA" +
        "AAxWPhXGvz49YWAAAAFgAAABAAAAAAAAAAAAAAAIABAAAAAGtwdWktYmFja3VwLmpzb25QSwECFAMUAAAAAADFY+FcgxbcjAEAAAABAAAAEAAAAAAAAAAAAAAAgAFEAAAAbm90ZXMvLi4vLi4veC5t" +
        "ZFBLAQIUAxQAAAAAAMVj4VyDFtyMAQAAAAEAAAANAAAAAAAAAAAAAACAAXMAAAAvbm90ZXMvYWJzLm1kUEsBAhQDFAAAAAAAxWPhXIMW3IwBAAAAAQAAAAsAAAAAAAAAAAAAAIABnwAAAG5vdGVzLy" +
        "9lLm1kUEsBAhQDFAAAAAAAxWPhXIMW3IwBAAAAAQAAAAoAAAAAAAAAAAAAAIAByQAAAG90aGVyL3gubWRQSwECFAMUAAAAAADFY+FcgxbcjAEAAAABAAAACwAAAAAAAAAAAAAAgAHyAAAAbm90ZXMv" +
        "b2subWRQSwECFAMUAAAAAADFY+FcgxbcjAEAAAABAAAADAAAAAAAAAAAAAAAgAEcAQAAbm90ZXMvYVxiLm1kUEsFBgAAAAAHAAcAmwEAAEcBAAAAAA=="
