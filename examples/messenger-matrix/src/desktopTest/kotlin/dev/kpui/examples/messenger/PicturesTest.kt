package dev.kpui.examples.messenger

import dev.kpui.examples.apps.chat.ChatFile
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A picture [width] × [height], red on the left half and blue on the right one. */
internal fun redAndBlue(width: Int, height: Int, format: EncodedImageFormat = EncodedImageFormat.JPEG): ByteArray = Surface.makeRasterN32Premul(width, height).run {
    canvas.clear(Color.BLUE)
    canvas.drawRect(Rect.makeWH(width / 2f, height.toFloat()), Paint().apply { color = Color.RED })
    makeImageSnapshot().encodeToData(format, 95)!!.bytes
}

/** [jpeg] as a phone's camera would write it that was held upright: turned by a quarter, and with a [place] beside the picture. */
internal fun asFromACamera(jpeg: ByteArray, place: String): ByteArray {
    val said = place.encodeToByteArray() + 0
    val tiff = ByteBuffer.allocate(8 + 2 + 2 * 12 + 4 + said.size)
    tiff.put("MM".encodeToByteArray()).putShort(42).putInt(8).putShort(2)
    tiff.putShort(0x010E).putShort(2).putInt(said.size).putInt(8 + 2 + 24 + 4)
    tiff.putShort(0x0112).putShort(3).putInt(1).putShort(6).putShort(0)
    tiff.putInt(0).put(said)
    val exif = "Exif\u0000\u0000".encodeToByteArray() + tiff.array()
    val out = ByteArrayOutputStream()
    out.write(jpeg, 0, 2)
    out.write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), ((exif.size + 2) shr 8).toByte(), (exif.size + 2).toByte()))
    out.write(exif)
    out.write(jpeg, 2, jpeg.size - 2)
    return out.toByteArray()
}

class PicturesTest {
    private fun colorAt(bytes: ByteArray, x: Int, y: Int): Int = Bitmap.makeFromImage(Image.makeFromEncoded(bytes)).getColor(x, y)
    private fun isRed(color: Int) = Color.getR(color) > 200 && Color.getB(color) < 60

    @Test
    fun aPhotoIsTurnedMadeSmallerAndSaysNothingButItself() = runBlocking<Unit> {
        val photo = asFromACamera(redAndBlue(3000, 2000), "48.2082 N 16.3738 E")
        assertTrue("48.2082" in photo.toString(Charsets.ISO_8859_1))
        val read = assertNotNull(readPicture(photo, 1000, 1000))
        assertEquals(1000 to 1500, read.width to read.height)
        val written = writePicture(read, 600, exact = false)
        assertEquals(Triple("image/jpeg", 400, 600), Triple(written.type, written.width, written.height))
        val text = written.bytes.toString(Charsets.ISO_8859_1)
        assertFalse("48.2082" in text)
        assertFalse("Exif" in text)
        // What was on the left lies on top once it is turned by a quarter.
        assertTrue(isRed(colorAt(written.bytes, 200, 100)))
        assertFalse(isRed(colorAt(written.bytes, 200, 500)))
    }

    @Test
    fun aSmallPictureKeepsItsSizeAndASharpOneItsKind() = runBlocking<Unit> {
        val png = redAndBlue(40, 20, EncodedImageFormat.PNG)
        val read = assertNotNull(readPicture(png, 2048, 2048))
        assertEquals(40 to 20, read.width to read.height)
        assertEquals("image/png", writePicture(read, 2048, exact = true).type)
        // One can see through it, which no JPEG can.
        val clear = Surface.makeRasterN32Premul(10, 10).makeImageSnapshot().encodeToData()!!.bytes
        assertEquals("image/png", writePicture(readPicture(clear, 10, 10)!!, 10, exact = false).type)
    }

    @Test
    fun whatIsNoPictureOrFarTooLargeIsNotOpened() = runBlocking<Unit> {
        assertNull(readPicture("no picture".encodeToByteArray(), 10, 10))
        assertNull(readPicture(ByteArray(0), 10, 10))
        val png = redAndBlue(40, 20, EncodedImageFormat.PNG)
        // The head says 60,000 by 60,000, as nobody has to have drawn them.
        val huge = ByteBuffer.wrap(png.copyOf())
        huge.putInt(16, 60_000).putInt(20, 60_000)
        val crc = java.util.zip.CRC32().apply { update(huge.array(), 12, 17) }.value
        huge.putInt(29, crc.toInt())
        assertNull(readPicture(huge.array(), 10, 10))
    }

    @Test
    fun theKindOfAPictureIsReadFromIt() {
        assertEquals("image/jpeg", pictureType(redAndBlue(4, 4)))
        assertEquals("image/png", pictureType(redAndBlue(4, 4, EncodedImageFormat.PNG)))
        assertEquals("image/webp", pictureType(redAndBlue(4, 4, EncodedImageFormat.WEBP)))
        assertFalse(moves(redAndBlue(4, 4, EncodedImageFormat.WEBP)))
        assertTrue(moves("GIF89a".encodeToByteArray()))
        assertNull(pictureType("%PDF-1.7".encodeToByteArray()))
        assertNull(pictureType(ByteArray(2)))
    }

    @Test
    fun aNameFromSomebodyElseIsOnlyAName() {
        fun name(said: String) = MatrixFiles.nameOf(said, ChatFile.Kind.Other)
        assertEquals("passwd", name("../../etc/passwd"))
        assertEquals("a.txt", name("C:\\Users\\a.txt"))
        assertEquals("photognp.exe", name("photo\u202Egnp.exe"))
        assertEquals("File", name(".."))
        assertEquals("File", name("/"))
        val long = name("x".repeat(400) + ".pdf")
        assertTrue(long.length == 120 && long.endsWith(".pdf"))
    }
}
