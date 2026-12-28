package dev.kpui.editor.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Reading many files of a project, several at a time. */
class AtOnceTest {
    private val files = (0 until 40).map { FileIndex.File("/p/$it", "$it") }

    @Test
    fun theAnswersComeInTheOrderOfTheFiles() = runTest {
        var now = 0
        var most = 0
        val read = files.readAtOnce { file ->
            now++
            most = maxOf(most, now)
            // The first ones take longest.
            delay(100L - file.name.toInt())
            now--
            when (file.name) {
                "3" -> null
                "5" -> error("gone")
                else -> file.name.toInt()
            }
        }
        assertEquals((0 until 40).map { if (it == 3 || it == 5) null else it }, read)
        assertEquals(FILES_AT_ONCE, most)
        assertTrue(currentTime < 600, "$currentTime ms for what takes 3,220 one by one")
        assertEquals(emptyList<Int?>(), emptyList<FileIndex.File>().readAtOnce { 1 })
    }

    @Test
    fun cancellingEndsIt() = runTest {
        var begun = 0
        val job = launch {
            files.readAtOnce { begun++; delay(100) }
        }
        delay(150)
        job.cancel()
        job.join()
        assertEquals(2 * FILES_AT_ONCE, begun)
        // One that says so itself ends it, too: it is no file that cannot be read.
        val stopped = launch { files.readAtOnce { throw CancellationException("stop") } }
        stopped.join()
        assertTrue(stopped.isCancelled)
    }
}
