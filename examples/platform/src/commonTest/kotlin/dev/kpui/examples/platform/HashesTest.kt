package dev.kpui.examples.platform

import kotlin.test.Test
import kotlin.test.assertEquals

class HashesTest {
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    // The standard's own examples (FIPS 180), so that every system gives the same as Java does.
    @Test
    fun sha1IsTheStandards() {
        assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709", hex(sha1(ByteArray(0))))
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", hex(sha1("abc".encodeToByteArray())))
        assertEquals("84983e441c3bd26ebaae4aa1f95129e5e54670f1", hex(sha1("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray())))
    }
}
