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

/** What every system's [Folder] has to do, tried on a real disk; each system names a place that is not there yet. */
abstract class FolderTest(private val folder: Folder) {
    @AfterTest
    fun empty() {
        fun clear(path: String) {
            for (entry in folder.list(path).orEmpty()) {
                val below = if (path.isEmpty()) entry.name else "$path/${entry.name}"
                if (entry.isFolder) clear(below) else folder.delete(below)
            }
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
