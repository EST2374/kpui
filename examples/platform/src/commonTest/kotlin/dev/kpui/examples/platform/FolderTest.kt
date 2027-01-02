package dev.kpui.examples.platform

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What every system's [Folder] and [Disk] has to do, tried on a real disk; each system names a place that is not there yet. */
abstract class FolderTest(private val folder: Disk, /** Makes a link to [to] at [at], both paths from the folder. */ private val link: (to: String, at: String) -> Unit) {
    @AfterTest
    fun empty() {
        fun clear(path: String) {
            if (folder.delete(path)) return
            if (!folder.isLink(path)) for (name in folder.names(path).orEmpty()) clear(if (path.isEmpty()) name else "$path/$name")
            folder.delete(path)
        }
        clear("")
    }

    @Test
    fun nothingIsThereBeforeTheFirstWrite() {
        assertNull(folder.list())
        assertFalse(folder.exists("a.md"))
        assertFalse(folder.delete("a.md"))
        assertFalse(folder.move("a.md", "b.md"))
        assertFailsWith<IOException> { folder.read("a.md") }
    }

    @Test
    fun writesAndReads() {
        folder.write("a.md", "Grüße, 東京".encodeToByteArray(), modified = 1_765_022_400_250)
        assertEquals("Grüße, 東京", folder.readText("a.md"))
        assertEquals(listOf(FolderEntry("a.md", isFolder = false, modified = 1_765_022_400_250, size = "Grüße, 東京".encodeToByteArray().size.toLong())), folder.list())
        assertEquals(folder.list()?.single(), folder.entry("a.md"))
        // Shorter over longer, nothing at all, and more than is read at once.
        folder.write("a.md", "x".encodeToByteArray())
        assertEquals("x", folder.readText("a.md"))
        folder.write("a.md", ByteArray(0))
        assertEquals(0, folder.read("a.md").size)
        val large = ByteArray(200_001) { (it * 7).toByte() }
        folder.write("a.md", large)
        assertContentEquals(large, folder.read("a.md"))
        assertEquals(listOf("a.md"), folder.list()?.map { it.name }, "nothing is left beside it")
    }

    @Test
    fun foldersComeWithTheFilesInThem() {
        folder.write("web/holidays/one.ics", "1".encodeToByteArray())
        assertEquals(listOf("web" to true), folder.list()?.map { it.name to it.isFolder })
        assertEquals(listOf("one.ics" to false), folder.list("web/holidays")?.map { it.name to it.isFolder })
        assertTrue(folder.exists("web/holidays"))
        assertFalse(folder.delete("web"), "not while something is in it")
        assertFailsWith<IOException> { folder.write("web", "x".encodeToByteArray()) }
        assertEquals(listOf("web"), folder.list()?.map { it.name })
    }

    @Test
    fun movesOverWhatIsThere() {
        folder.write("a.md", "new".encodeToByteArray())
        folder.write(".trash/a.md", "old".encodeToByteArray())
        assertTrue(folder.move("a.md", ".trash/a.md", modified = 1_000_000))
        assertFalse(folder.exists("a.md"))
        assertEquals("new", folder.readText(".trash/a.md"))
        assertEquals(1_000_000, assertNotNull(folder.list(".trash")).single().modified)
        assertTrue(folder.move(".trash/a.md", "back/a.md"), "into a folder that was not there")
        assertEquals("new", folder.readText("back/a.md"))
    }

    @Test
    fun marksWithoutWriting() {
        assertFalse(folder.mark("web/a.md", 1_000_000))
        assertNull(folder.entry("web/a.md"))
        folder.write("web/a.md", "x".encodeToByteArray())
        assertTrue(folder.mark("web/a.md", 1_000_000))
        assertEquals(FolderEntry("a.md", isFolder = false, modified = 1_000_000, size = 1), folder.entry("web/a.md"))
        assertEquals("x", folder.readText("web/a.md"))
        assertEquals(true, folder.entry("web")?.isFolder)
    }

    @Test
    fun anOpenFileIsReadInPiecesAndSeenToGrow() {
        assertFailsWith<IOException> { folder.open("day.log") }
        val text = "line one\nline two\n"
        folder.write("day.log", text.encodeToByteArray())
        val file = folder.open("day.log")
        try {
            assertEquals(text.length.toLong(), file.size)
            val piece = ByteArray(8)
            assertEquals(3, file.read(5, piece, 3))
            assertEquals("one", piece.decodeToString(0, 3))
            // Less where the file ends before, nothing at its end and after it.
            assertEquals(4, file.read(text.length - 4L, piece))
            assertEquals("two\n", piece.decodeToString(0, 4))
            assertEquals(0, file.read(text.length.toLong(), piece))
            assertEquals(0, file.read(text.length + 100L, piece))
        } finally {
            file.close()
        }
    }

    @Test
    fun linksAreToldFromWhatTheyLeadTo() {
        folder.write("web/a.md", "x".encodeToByteArray())
        link("web", "to-web")
        link("web/a.md", "to-a")
        link("nowhere", "to-nothing")
        assertEquals(setOf("web", "to-web", "to-a", "to-nothing"), folder.names()?.toSet())
        assertEquals(setOf("web", "to-web", "to-a"), folder.list()?.map { it.name }?.toSet())
        assertEquals(listOf(true, true, true, false, false), listOf("to-web", "to-a", "to-nothing", "web", "gone").map(folder::isLink))
        val real = assertNotNull(folder.real(""))
        assertEquals("$real/web/a.md", folder.real("web/a.md"))
        assertEquals("$real/web/a.md", folder.real("to-web/a.md"))
        assertEquals("$real/web/a.md", folder.real("to-a"))
        assertNull(folder.real("to-nothing"))
        assertNull(folder.real("gone"))
        // The link goes, or gets another name, and what it leads to stays as it is.
        assertTrue(folder.rename("to-web", "web-too"))
        assertTrue(folder.isLink("web-too"))
        for (name in listOf("web-too", "to-a", "to-nothing")) assertTrue(folder.delete(name), name)
        assertEquals("x", folder.readText("web/a.md"))
    }

    @Test
    fun foldersAreMadeAndMovedWithWhatTheyHold() {
        folder.write("a.md", "a".encodeToByteArray())
        assertTrue(folder.makeFolder("one"))
        assertFalse(folder.makeFolder("one"), "there already")
        assertFalse(folder.makeFolder("a.md"))
        assertFalse(folder.makeFolder("two/three"), "only in one that is there")
        assertTrue(folder.rename("a.md", "one/a.md"))
        assertTrue(folder.rename("one", "two"))
        assertEquals("a", folder.readText("two/a.md"))
        assertFalse(folder.rename("one", "three"))
        assertNull(folder.names("one"))
        assertNull(folder.names("two/a.md"))
        assertEquals(listOf("two"), folder.names())
    }

    @Test
    fun aNewFileIsWrittenAtAnyPlace() {
        folder.write("first.md", ByteArray(1))
        val file = folder.create("made.bin")
        file.write(3, "def".encodeToByteArray())
        file.write(0, "abcxxx".encodeToByteArray(), 3)
        file.close()
        assertEquals("abcdef", folder.readText("made.bin"))
        assertFailsWith<IOException> { folder.create("made.bin") }
        assertEquals("abcdef", folder.readText("made.bin"), "one that is there is not touched")
        folder.create("hole.bin").run {
            write(0, "abc".encodeToByteArray())
            resize(5_000_000_000)
            close()
        }
        assertEquals(5_000_000_000, folder.entry("hole.bin")?.size)
        val piece = ByteArray(5)
        folder.open("hole.bin").run {
            assertEquals(5, read(0, piece))
            assertEquals("abc\u0000\u0000", piece.decodeToString())
            assertEquals(2, read(4_999_999_998, piece))
            close()
        }
        // What a link that leads nowhere points to is not made through it.
        link("elsewhere", "dangling")
        assertFailsWith<IOException> { folder.create("dangling") }
        assertFalse(folder.exists("elsewhere"))
    }

    @Test
    fun aFileIsCopiedInPiecesAndNotOverAnother() {
        val large = ByteArray(3_000_001) { (it * 7).toByte() }
        folder.write("a.bin", large)
        var steps = 0
        folder.copy("a.bin", "b.bin") { steps++ }
        assertContentEquals(large, folder.read("b.bin"))
        assertTrue(steps > 2, "$steps")
        folder.write("c.bin", ByteArray(1))
        assertFailsWith<IOException> { folder.copy("a.bin", "c.bin") }
        assertEquals(1, folder.read("c.bin").size)
        assertFailsWith<IOException> { folder.copy("gone.bin", "d.bin") }
        assertFalse(folder.exists("d.bin"))
        // Whoever has enough of it throws, and has what was copied until then.
        assertFailsWith<IllegalStateException> { folder.copy("a.bin", "e.bin") { error("enough") } }
    }

    @Test
    fun theDiskSaysItsRoom() {
        folder.write("first.md", ByteArray(1))
        val total = assertNotNull(folder.total)
        assertTrue(total > 0 && assertNotNull(folder.free()) in 0..total)
    }

    @Test
    fun aQueueKeepsTheOrder() {
        val queue = WorkQueue("test")
        for (n in 1..50) queue.execute { folder.write("n", "$n".encodeToByteArray()) }
        queue.flush()
        assertEquals("50", folder.readText("n"))
        // A full disk, say: the program goes on, and so does the queue.
        queue.execute { throw IOException("on purpose") }
        queue.execute { folder.write("n", "after".encodeToByteArray()) }
        queue.flush()
        assertEquals("after", folder.readText("n"))
    }
}
