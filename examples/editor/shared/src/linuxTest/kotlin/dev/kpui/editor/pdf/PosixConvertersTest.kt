package dev.kpui.editor.pdf

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The programs that draw PDF files for the native editor, with some that every Unix has in their place. */
class PosixConvertersTest {
    private fun run(program: String, vararg arguments: String, input: ByteArray = ByteArray(0), complaints: Boolean = false): Printed? =
        runBlocking { PosixConverters.run(program, arguments.toList(), input, complaints) }

    @Test
    fun whatItPrintsComesByteForByte() {
        val bytes = ByteArray(300_000) { (it * 31).toByte() }
        val printed = assertNotNull(run("cat", input = bytes))
        assertTrue(printed.isFine)
        assertContentEquals(bytes, printed.bytes)
    }

    @Test
    fun aProgramThatFailsOrIsNotThere() {
        val printed = assertNotNull(run("sh", "-c", "echo no; echo why >&2; exit 3", complaints = true))
        assertFalse(printed.isFine)
        assertContentEquals("no\nwhy\n".encodeToByteArray(), printed.bytes)
        assertNull(run("no-such-program-anywhere"))
    }
}
