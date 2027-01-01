package dev.kpui.editor.pdf

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** The programs that draw PDF files, with some that every Unix has in their place. */
class ProcessConvertersTest {
    private fun run(program: String, vararg arguments: String, input: ByteArray = ByteArray(0), complaints: Boolean = false): Printed? = runBlocking {
        ProcessConverters.run(program, arguments.toList(), input, complaints)
    }

    @Test
    fun whatItPrintsIsReadWhileItIsGivenTheFile() {
        // More than a pipe holds, both ways.
        val bytes = ByteArray(3_000_000) { (it * 31).toByte() }
        val printed = assertNotNull(run("cat", input = bytes))
        assertTrue(printed.isFine)
        assertContentEquals(bytes, printed.bytes)
    }

    @Test
    fun aProgramMayEndBeforeItReadEverything() {
        val printed = assertNotNull(run("sh", "-c", "echo no; echo why >&2; exit 3", input = ByteArray(3_000_000), complaints = true))
        assertFalse(printed.isFine)
        assertContentEquals("no\nwhy\n".toByteArray(), printed.bytes)
        assertContentEquals("no\n".toByteArray(), run("sh", "-c", "echo no; echo why >&2")!!.bytes)
        assertNull(run("no-such-program-anywhere"))
    }

    @Test
    fun aPageNobodyLooksAtAnyMoreStopsIts() {
        val took = measureTime {
            runBlocking { assertNull(withTimeoutOrNull(200.milliseconds) { ProcessConverters.run("sleep", listOf("20"), ByteArray(0), false) }) }
        }
        assertTrue(took.inWholeSeconds < 10, "$took")
    }
}
