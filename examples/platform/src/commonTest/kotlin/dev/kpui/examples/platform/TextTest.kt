package dev.kpui.examples.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun everyByteIsOneCharacter() {
        val all = ByteArray(256) { it.toByte() }
        val text = latin1(all)
        assertEquals(256, text.length)
        for (i in 0 until 256) assertEquals(i, text[i].code, "byte $i")
        // What is UTF-8 for one character stays the bytes it is: a place in the text is a place in the bytes.
        assertEquals("Ã¼", latin1("aüb".encodeToByteArray(), 1, 2))
        assertEquals("", latin1(all, 256))
    }

    @Test
    fun textIsReadInTheEncodingsTheWebNames() {
        assertEquals("Grüße", textIn(bytes(0x47, 0x72, 0xFC, 0xDF, 0x65), "ISO-8859-1"))
        assertEquals("5 €", textIn(bytes(0x35, 0x20, 0x80), "windows-1252"))
        assertEquals("東京", textIn(bytes(0x93, 0x8C, 0x8B, 0x9E), "Shift_JIS"))
        assertEquals("Grüße, 東京", textIn("Grüße, 東京".encodeToByteArray(), "utf-8"))
        assertEquals("", textIn(ByteArray(0), "UTF-8"))
        assertNull(textIn(bytes(0x41), "no-such-encoding"))
    }

    @Test
    fun whatIsNoTextBecomesTheReplacementCharacter() {
        // A byte that UTF-8 never has, and a character cut off at the end.
        val read = textIn(bytes(0x61, 0xFF, 0x62, 0xE6, 0x9D), "UTF-8")
        assertTrue(read != null && read.startsWith("a\uFFFDb\uFFFD"), "$read")
    }
}
