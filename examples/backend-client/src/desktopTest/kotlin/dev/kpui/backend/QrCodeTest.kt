package dev.kpui.backend

import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class QrCodeTest {
    private fun rows(code: QrCode) = (0 until code.size).map { y -> (0 until code.size).joinToString("") { x -> if (code[x, y]) "#" else "." } }

    /**
     * These were read with ZXing when they were made, one for every version, each filled to its
     * last byte. A change that alters one of them has to be read by such a program again.
     */
    @Test
    fun everyVersionIsAsItWasWhenAReaderReadIt() {
        val made = listOf(14, 26, 42, 62, 84, 106, 122, 152, 180, 213).map { length ->
            val code = assertNotNull(QrCode.of((0 until length).map { "otpauth:/kpui%3A"[it * 7 % 16] }.joinToString("")))
            val hash = MessageDigest.getInstance("SHA-256").digest(rows(code).joinToString("\n").encodeToByteArray())
            code.size to hash.take(4).joinToString("") { "%02x".format(it) }
        }
        assertEquals(HASHES, made)
    }

    @Test
    fun aTextThatIsTooLongHasNone() {
        assertEquals(57, QrCode.of("a".repeat(213))?.size)
        assertNull(QrCode.of("a".repeat(214)))
        assertNull(QrCode.of("ä".repeat(107)), "bytes count, not letters")
    }

    private companion object {
        val HASHES = listOf(
            21 to "a48e05ff",
            25 to "963b792a",
            29 to "0709bfc4",
            33 to "e66ca166",
            37 to "beb836ff",
            41 to "21c10ccb",
            45 to "a74d199c",
            49 to "f719a189",
            53 to "308e9e91",
            57 to "7dab6e66",
        )
    }
}
