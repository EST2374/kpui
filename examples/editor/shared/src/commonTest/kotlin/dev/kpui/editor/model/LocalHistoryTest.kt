package dev.kpui.editor.model

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Keeps the texts in memory, with the time they were written at. */
internal class MemoryHistory(private val now: () -> Long) : HistoryStore {
    val texts = LinkedHashMap<String, Pair<String, Long>>()
    var isFull = false

    override suspend fun read(name: String): String? = texts[name]?.first

    override suspend fun write(name: String, text: String) {
        check(!isFull) { "No space left" }
        texts[name] = text to now()
    }

    override suspend fun delete(name: String) {
        texts.remove(name)
    }

    override suspend fun entries(): List<HistoryStore.Entry> = texts.map { HistoryStore.Entry(it.key, it.value.first.length.toLong(), it.value.second) }
}

/** What files had before each change. */
class LocalHistoryTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private var time = 1_800_000_000_000L
    private val store = MemoryHistory { time }
    private val history = LocalHistory(store) { time }
    private val disk = TestDisk("/p/App.kt" to "one\n", "/p/src/A.kt" to "a\n", "/p/src/deep/B.kt" to "b\n")
    private val files = RecordedFs(disk, history)

    private fun FileHistory.texts() = (0 until size).map { text(it) }

    @Test
    fun aFileKeepsWhatItHadBeforeEachChange() = runTest {
        files.write("/p/App.kt", "one\ntwo\n")
        // Within a minute nothing more is kept: somebody types.
        time += 5_000
        files.write("/p/App.kt", "one\ntwo\nth\n")
        assertEquals(listOf("one\n"), history.of("/p/App.kt").texts())
        time += minute
        files.write("/p/App.kt", "zero\none\ntwo\nthree\n")
        val now = history.of("/p/App.kt")
        assertEquals(listOf("one\ntwo\nth\n", "one\n"), now.texts())
        assertEquals(listOf(time, time - minute - 5_000), listOf(now.until(0), now.until(1)))
        assertEquals("zero\none\ntwo\nthree\n", disk.contents["/p/App.kt"])
        // The same text again is no change, and an empty file nothing to go back to.
        time += minute
        files.write("/p/App.kt", "zero\none\ntwo\nthree\n")
        disk.contents["/p/New.kt"] = ""
        files.write("/p/New.kt", "new\n")
        assertEquals(2 to 0, history.of("/p/App.kt").size to history.of("/p/New.kt").size)
    }

    @Test
    fun whatAnotherProgramWritesOverIsKeptAtOnce() = runTest {
        files.write("/p/App.kt", "two\n")
        history.keep("/p/App.kt", StateEnd.Replaced) { "two\n" }
        val now = history.of("/p/App.kt")
        assertEquals(listOf("two\n", "one\n"), now.texts())
        assertEquals(listOf(StateEnd.Replaced, StateEnd.Changed), listOf(now.end(0), now.end(1)))
    }

    @Test
    fun deletedFilesAreListedAndMovedOnesTakeTheirTextsAlong() = runTest {
        files.write("/p/src/deep/B.kt", "b2\n")
        files.rename("/p/src/deep", "/p/src/flat")
        assertEquals(listOf("b\n"), history.of("/p/src/flat/B.kt").texts())
        assertEquals(0, history.of("/p/src/deep/B.kt").size)
        time += 1000
        files.delete("/p/src")
        assertEquals(setOf("/p/src/A.kt", "/p/src/flat/B.kt"), history.deletedBelow("/p").map { it.path }.toSet())
        assertEquals(emptyList(), history.deletedBelow("/other"))
        val gone = history.of("/p/src/flat/B.kt")
        assertEquals(listOf("b2\n", "b\n"), gone.texts())
        assertEquals(StateEnd.Deleted, gone.end(0))
    }

    @Test
    fun olderTextsAreThinnedOut() {
        var now = FileHistory("/p/App.kt")
        // One a minute for three hours, and then one a day later.
        val start = time
        repeat(180) { now = now.plus("text $it\n", start + it * minute, if (it == 7) StateEnd.Replaced else StateEnd.Changed) }
        assertEquals(60, (0 until now.size).count { start + 179 * minute - now.until(it) < hour })
        assertTrue(now.size in 70..90, "${now.size}")
        now = now.plus("later\n", start + 2 * day, StateEnd.Changed)
        val left = (0 until now.size).map { (now.until(it) - start) / minute }
        assertEquals(listOf(2 * day / minute, 120L, 60L, 7L, 0L), left)
        assertEquals(listOf("later\n", "text 120\n", "text 60\n", "text 7\n", "text 0\n"), now.texts())
        // Decoding gives the same, and as far as it goes for half of it.
        val encoded = now.encode()
        assertEquals(now.texts(), FileHistory.decode(encoded)!!.texts())
        assertEquals(now.texts().take(2), FileHistory.decode(encoded.substring(0, encoded.indexOf("Changed", encoded.indexOf("120\n")) + 9))!!.texts())
        assertNull(FileHistory.decode("something else\n"))
        now = now.plus("much later\n", start + 40 * day, StateEnd.Changed)
        assertEquals(listOf("much later\n"), now.texts())
    }

    @Test
    fun aSmallChangeIsKeptAsWhatDiffers() {
        val body = (1..2000).joinToString("") { "line $it\n" }
        var now = FileHistory("/p/Long.kt")
        repeat(50) { now = now.plus(body.replace("line ${it + 7}\n", "changed $it\n"), time + it * minute, StateEnd.Changed) }
        assertEquals(50, now.size)
        assertTrue(now.encode().length < body.length + 10_000)
        assertEquals(body.replace("line 7\n", "changed 0\n"), now.text(49))
    }

    @Test
    fun aFileIsSavedAlsoWhereItsHistoryCannotBe() = runTest {
        store.isFull = true
        files.write("/p/App.kt", "two\n")
        assertEquals("two\n", disk.contents["/p/App.kt"])
        assertEquals(0, history.of("/p/App.kt").size)
        // What nobody touched for long goes, and what is not ours to read is none.
        store.isFull = false
        store.texts["0000000000000001"] = "old" to time - 31 * day
        files.delete("/p/App.kt")
        assertTrue("0000000000000001" !in store.texts && store.texts.size == 2)
    }

    @Test
    fun saysHowLongAgoItWas() {
        assertEquals(listOf("just now", "1 minute ago", "59 minutes ago", "1 hour ago", "23 hours ago", "1 day ago", "12 days ago"), listOf(59_000L, minute, hour - 1, hour, day - 1, day, 12 * day + hour).map { ago(it) })
    }
}
