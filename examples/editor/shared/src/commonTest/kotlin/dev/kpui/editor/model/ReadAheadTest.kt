package dev.kpui.editor.model

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Files that a program begins to read before anybody asks for them. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadAheadTest {
    private val app = "/p/src/App.kt"
    private val notes = "/p/notes.txt"

    private fun disk() = TestDisk(
        "/p/.editorconfig" to "root = true\n[*.kt]\nindent_size = 2\n",
        app to "fun main() {}\n",
        notes to "milk\n",
        "/p/manual.pdf" to "%PDF-1.7",
        "/p/logo.png" to "PNG",
    )

    // Read on the test's own clock: what is begun is read before any of its time passes, and
    // the time after which a text is let go passes only when the test says so.
    private fun TestScope.ahead(disk: TestDisk, vararg paths: String): ReadAhead {
        val here = StandardTestDispatcher(testScheduler)
        val files = object : ProjectFs by disk {
            override val readsOn: CoroutineContext get() = here
        }
        return ReadAhead(files, paths.toList(), backgroundScope)
    }

    @Test
    fun whatWasReadIsThereWithoutWaitingAndGivenOutOnce() = runTest {
        val disk = disk()
        val ahead = ahead(disk, app, notes)
        ahead.join()
        assertTrue(ahead.isRead(app))
        assertTrue(ahead.isRead(app), "asking does not take it")
        val first = assertNotNull(ahead.take(app))
        assertEquals("App.kt", first.name)
        assertEquals("fun main() {}\n", first.text.rope.toString())
        assertEquals(2, first.style.indentSize, "what its .editorconfig asks for comes with it")
        assertFalse(ahead.isRead(app))
        assertNull(ahead.take(app), "the next one reads the file, which may have changed")
        assertEquals(null, assertNotNull(ahead.take(notes)).style.indentSize)
    }

    @Test
    fun theFirstReadGetsItAndTheNextReadsTheFile() = runTest {
        val disk = disk()
        val ahead = ahead(disk, app)
        ahead.join()
        disk.contents[app] = "fun main() = Unit\n"
        assertEquals("fun main() {}\n", ahead.readRope(app).rope.toString(), "what was read ahead")
        assertFalse(ahead.isRead(app))
        assertEquals("fun main() = Unit\n", ahead.readRope(app).rope.toString())
        assertEquals("milk\n", ahead.readRope(notes).rope.toString(), "a file that was not begun is read as ever")
    }

    @Test
    fun aFileThatCannotBeReadIsNotThereAndSaysWhyWhenItIsOpened() = runTest {
        val ahead = ahead(disk(), "/p/gone.kt", app)
        ahead.join()
        assertFalse(ahead.isRead("/p/gone.kt"))
        assertNull(ahead.take("/p/gone.kt"))
        assertTrue(ahead.isRead(app), "the others are")
        val failure = assertFailsWith<IllegalStateException> { ahead.readRope("/p/gone.kt") }
        assertTrue("it is not there" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun picturesAndPdfsAreNotReadAsText() = runTest {
        val ahead = ahead(disk(), "/p/manual.pdf", "/p/logo.png", app)
        ahead.join()
        assertFalse(ahead.isRead("/p/manual.pdf"))
        assertFalse(ahead.isRead("/p/logo.png"))
        assertTrue(ahead.isRead(app))
    }

    @Test
    fun aTextNobodyAskedForIsNotKept() = runTest {
        val disk = disk()
        val ahead = ahead(disk, app)
        ahead.join()
        advanceTimeBy(ReadAhead.KEPT_MILLIS - 1)
        runCurrent()
        assertTrue(ahead.isRead(app))
        advanceTimeBy(2)
        runCurrent()
        assertFalse(ahead.isRead(app))
        assertNull(ahead.take(app))
        disk.contents[app] = "later\n"
        assertEquals("later\n", ahead.readRope(app).rope.toString())
    }

    @Test
    fun noMoreThanSoManyFilesAreBegun() = runTest {
        val files = (0 until ReadAhead.MOST + 3).map { "/p/f$it.txt" }
        val ahead = ahead(TestDisk(*files.map { it to "text\n" }.toTypedArray()), *files.toTypedArray())
        ahead.join()
        assertEquals(ReadAhead.MOST, files.count(ahead::isRead))
        assertTrue(ahead.isRead(files.first()), "the first ones, which are the ones in front")
    }

    @Test
    fun whatIsWrappedAroundItStillHasIt() = runTest {
        val disk = disk()
        assertNull(disk.ahead)
        val ahead = ahead(disk, app)
        assertSame(ahead, ahead.ahead)
        val recorded = RecordedFs(ahead, LocalHistory(MemoryHistory { 0L }) { 0L })
        assertSame(ahead, recorded.ahead)
        // And everything else is the file system's own.
        assertEquals(disk.list("/p").map { it.name }, ahead.list("/p").map { it.name })
        ahead.write(notes, "eggs\n")
        assertEquals("eggs\n", disk.contents[notes])
    }
}
