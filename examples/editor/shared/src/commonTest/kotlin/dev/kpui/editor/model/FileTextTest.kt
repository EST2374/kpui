package dev.kpui.editor.model

import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileTextTest {
    private suspend fun read(bytes: ByteArray, size: Long = bytes.size.toLong()): FileText? = FileText.readInParts(size) { at, into, count ->
        val there = (bytes.size - at).coerceIn(0, count.toLong()).toInt()
        bytes.copyInto(into, 0, at.toInt().coerceAtMost(bytes.size), at.toInt().coerceAtMost(bytes.size) + there)
        there
    }

    @Test
    fun aLargeFileIsReadInPartsAsInOne() = runTest {
        val random = Random(3)
        val line = StringBuilder()
        // Characters of one to four bytes, so that some lie over each border whatever the shift.
        repeat(2_000) { line.append(listOf("a", "log ", "é", "日本", "😀", "\n", "\r\n").random(random)) }
        for (shift in 0..4) {
            val text = "x".repeat(shift) + line.toString().repeat(500)
            val bytes = text.encodeToByteArray()
            assertTrue(bytes.size > 2 shl 20)
            val made = read(bytes)!!
            assertEquals(text.length, made.rope.length)
            assertTrue(text == made.rope.toString(), "the text with $shift before it")
            assertEquals(text.count { it == '\n' } + 1, made.rope.lineCount)
            assertFalse(made.isDamaged)
            assertEquals(FileMark.of(text), FileMark.of(made.rope))
        }
    }

    @Test
    fun whatIsNoUtf8IsDamaged() = runTest {
        for (at in listOf(5, (1 shl 20) - 1, 1 shl 20, (1 shl 20) + 700)) {
            val bytes = ByteArray(1_100_000) { 'a'.code.toByte() }
            bytes[at] = 0xe4.toByte()
            val made = read(bytes)!!
            assertTrue(made.isDamaged, "at $at")
            assertEquals('\uFFFD', made.rope[at])
        }
        // A file that is nothing but the insides of characters.
        assertTrue(read(ByteArray(1_100_000) { 0x80.toByte() })!!.isDamaged)
    }

    @Test
    fun aFileThatBecameShorterIsNotTaken() = runTest {
        assertNull(read(ByteArray(2_000_000) { 'a'.code.toByte() }, size = 2_500_000))
        assertNull(read(ByteArray(0)))
    }
}
