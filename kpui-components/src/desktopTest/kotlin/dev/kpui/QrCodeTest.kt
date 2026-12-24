package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image as SkiaImage
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The view that the pictures below are taken of. */
private class Shown(private val code: QrCode, private val side: Px) : View() {
    override fun render() = surface { p(10.3.px); qrCode(code, "An invitation", side) }
}

class QrCodeTest {
    private fun rows(code: QrCode) = (0 until code.size).map { y -> (0 until code.size).joinToString("") { x -> if (code[x, y]) "#" else "." } }

    /**
     * These were read with ZXing when they were made, the first ten versions and some of the
     * larger ones, each filled to its last byte. A change that alters one of them has to be read by
     * such a program again.
     */
    @Test
    fun everyVersionIsAsItWasWhenAReaderReadIt() {
        val made = listOf(14, 26, 42, 62, 84, 106, 122, 152, 180, 213, 251, 362, 666, 997, 1452, 1538, 1809, 2331).map { length ->
            val code = assertNotNull(QrCode.of((0 until length).map { "otpauth:/kpui%3A"[it * 7 % 16] }.joinToString("")))
            val hash = MessageDigest.getInstance("SHA-256").digest(rows(code).joinToString("\n").encodeToByteArray())
            code.size to hash.take(4).joinToString("") { "%02x".format(it) }
        }
        assertEquals(HASHES, made)
    }

    @Test
    fun aTextThatIsTooLongHasNone() {
        assertEquals(177, QrCode.of("a".repeat(2331))?.size)
        assertNull(QrCode.of("a".repeat(2332)))
        assertNull(QrCode.of("ä".repeat(1166)), "bytes count, not letters")
    }

    /** At any scale of the screen a module is whole pixels: nothing grey between black and white. */
    @Test
    fun itsModulesAreWholePixels() {
        val code = assertNotNull(QrCode.of("https://example.org/join/7Q4X"))
        for (scale in listOf(1f, 1.25f, 2f, 2.8125f)) {
            val window = HeadlessWindow(220, 220, scale) { Shown(code, 200.px) }
            val picture = Bitmap.makeFromImage(SkiaImage.makeFromEncoded(window.renderPng()))
            val module = (200f * scale / (code.size + 8)).toInt()
            val first = (10.3f * scale).toInt() + ((200f * scale - module * code.size) / 2f).toInt()
            // Along the row through the middle of a corner's mark: seven modules, dark but for two.
            val y = first + module * 3 + module / 2
            val greys = (first until first + module * code.size).count { (picture.getColor(it, y) and 0xFF) in 4..251 }
            assertEquals(0, greys, "grey pixels at scale $scale")
            window.dispose()
        }
    }

    @Test
    fun aScreenReaderHearsWhatItIs() {
        val window = HeadlessWindow(220, 220) { Shown(assertNotNull(QrCode.of("hello")), 160.px) }
        val nodes = window.semantics().nodes.filter { it.role == Role.Image }
        assertEquals(listOf<String?>("An invitation"), nodes.map { it.label })
        window.dispose()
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
            61 to "f90ded76",
            73 to "7c034e25",
            97 to "624cb33f",
            117 to "cfa81f7b",
            141 to "c9f37810",
            145 to "496fd3cc",
            157 to "f3866e06",
            177 to "d6ed2593",
        )
    }
}
