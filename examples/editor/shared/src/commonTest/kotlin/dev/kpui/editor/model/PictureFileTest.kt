package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is said about a picture before it is decoded, from the bytes its file starts with. */
class PictureFileTest {
    // Bytes from hexadecimal numbers and, in quotes, from letters.
    private fun file(vararg parts: String): ByteArray = parts.flatMap { part ->
        if (part.startsWith('\'')) part.substring(1).map { it.code.toByte() }
        else part.split(' ').map { it.toInt(16).toByte() }
    }.toByteArray()

    private val png = arrayOf("89", "'PNG", "0D 0A 1A 0A", "00 00 00 0D", "'IHDR", "00 00 02 80", "00 00 01 E0", "08 06 00 00 00", "00 00 00 00")

    @Test
    fun theEndingSaysWhatIsLookedAtAsAPicture() {
        for (name in listOf("logo.png", "Photo.JPG", "a.jpeg", "b.webp", "c.d.gif")) assertTrue(PictureFile.isPicture(name), name)
        for (name in listOf("logo.svg", "png", "Main.kt", "png.txt", "")) assertFalse(PictureFile.isPicture(name), name)
    }

    @Test
    fun theSizeIsReadFromEachKind() {
        assertEquals(PictureHeader(640, 480), PictureFile.header(file(*png)))
        assertEquals(PictureHeader(300, 2, moves = true), PictureFile.header(file("'GIF89a", "2C 01 02 00", "00 00")))
        // A JPEG from a camera: what it wrote, a filled up gap, a table, and then the picture's frame.
        val camera = file("FF D8", "FF E1 00 06", "'Exif", "FF FF C4 00 03 00", "FF C2 00 11 08 04 38 07 80 03 00 00")
        assertEquals(PictureHeader(1920, 1080), PictureFile.header(camera))
        fun webp(kind: String, vararg rest: String) = PictureFile.header(file("'RIFF", "00 00 00 00", "'WEBP$kind", "00 00 00 00", *rest))
        assertEquals(PictureHeader(100, 50), webp("VP8X", "00 00 00 00", "63 00 00", "31 00 00"))
        assertEquals(PictureHeader(100, 50, moves = true), webp("VP8X", "02 00 00 00", "63 00 00", "31 00 00"))
        assertEquals(PictureHeader(100, 50), webp("VP8 ", "00 00 00", "9D 01 2A", "64 00 32 00"))
        // Fourteen bits for each side, one less than it is: 99 and 49.
        assertEquals(PictureHeader(100, 50), webp("VP8L", "2F", "63 40 0C 00", "00 00 00 00 00"))
    }

    @Test
    fun aPngSaysThatItMovesBeforeItsPicture() {
        fun frames(count: String) = file("00 00 00 08", "'acTL", "00 00 00 $count", "00 00 00 00", "00 00 00 00")
        val picture = file("00 00 00 00", "'IDAT", "00 00 00 00")
        assertEquals(true, PictureFile.header(file(*png) + frames("05") + picture)?.moves)
        assertEquals(false, PictureFile.header(file(*png) + frames("01") + picture)?.moves)
        assertEquals(false, PictureFile.header(file(*png) + picture + frames("05"))?.moves)
        // A chunk that says it is longer than the file.
        assertEquals(false, PictureFile.header(file(*png) + file("7F FF FF FF", "'tEXt", "00 00 00 00"))?.moves)
    }

    @Test
    fun whatIsNoPictureSaysNothing() {
        assertNull(PictureFile.header(ByteArray(0)))
        assertNull(PictureFile.header("version https://git-lfs.github.com/spec/v1\n".encodeToByteArray()))
        assertNull(PictureFile.header(file("FF D8 FF DA 00 02 00 00 00 00 00 00")))
        assertNull(PictureFile.header(file("'GIF89a", "00 00 02 00")))
        // Cut off anywhere it is none, and nothing goes wrong.
        val whole = file(*png)
        for (length in 0 until 24) assertNull(PictureFile.header(whole.copyOf(length)), "$length bytes")
        val jpeg = file("FF D8", "FF E1 00 06", "'Exif", "FF C0 00 11 08 04 38 07 80 03")
        for (length in 0 until 19) assertNull(PictureFile.header(jpeg.copyOf(length)), "$length bytes")
    }

    @Test
    fun whatIsTooLargeIsRefusedBeforeItIsDecoded() {
        assertNull(PictureFile.refused(PictureHeader(6000, 4000)))
        assertEquals(
            "The picture has 100000 × 100000 pixels. The editor shows up to 8192 a side and 26 million in all.",
            PictureFile.refused(PictureHeader(100_000, 100_000)),
        )
        assertTrue(PictureFile.refused(PictureHeader(8193, 1)) != null)
        assertTrue(PictureFile.refused(PictureHeader(8000, 8000)) != null)
    }

    @Test
    fun aFilesSizeForAPerson() {
        assertEquals(
            listOf("0 B", "999 B", "1 kB", "12 kB", "999 kB", "1 MB", "3.4 MB", "17 MB"),
            listOf(0L, 999, 1000, 12_345, 999_499, 999_500, 3_401_000, 16_990_000).map(::fileSize),
        )
    }
}
